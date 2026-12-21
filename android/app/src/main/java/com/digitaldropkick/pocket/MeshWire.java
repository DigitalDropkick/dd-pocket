package com.digitaldropkick.pocket;

import org.json.*;

import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Receive-only subset of the Meshtastic device API, tested against SDK 2.7.11. */
final class MeshWire {
    interface Sink {
        void frame(byte[] body) throws Exception;
    }

    static final class Framer {
        private final byte[] data = new byte[516];
        private int used;
        int oversized;

        void accept(byte[] input, int count, Sink sink) throws Exception {
            for (int i = 0; i < count; i++) {
                data[used++] = input[i];
                while (used > 0
                        && (data[0] != (byte) 0x94 || (used >= 2 && data[1] != (byte) 0xc3)))
                    discard();
                if (used < 4) continue;
                int size = (data[2] & 255) * 256 + (data[3] & 255);
                if (size > 512) {
                    oversized++;
                    discard();
                    while (used > 0
                            && (data[0] != (byte) 0x94 || (used >= 2 && data[1] != (byte) 0xc3)))
                        discard();
                    continue;
                }
                if (used == size + 4) {
                    byte[] frame = Arrays.copyOfRange(data, 4, used);
                    used = 0;
                    sink.frame(frame);
                }
            }
        }

        private void discard() {
            System.arraycopy(data, 1, data, 0, --used);
        }
    }

    static byte[] control(int field, int value) {
        if (field != 3 && field != 4 && field != 7)
            throw new IllegalArgumentException("Unsupported USB control");
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        payload.write((field << 3) | (field == 7 ? 2 : 0));
        while ((value & ~127) != 0) {
            payload.write((value & 127) | 128);
            value >>>= 7;
        }
        payload.write(value);
        byte[] body = payload.toByteArray(), framed = new byte[4 + body.length];
        framed[0] = (byte) 0x94;
        framed[1] = (byte) 0xc3;
        framed[3] = (byte) body.length;
        System.arraycopy(body, 0, framed, 4, body.length);
        return framed;
    }

    private static long varint(ByteBuffer b) throws IOException {
        long value = 0;
        for (int shift = 0; shift < 64; shift += 7) {
            if (!b.hasRemaining()) break;
            int v = b.get() & 255;
            if (shift == 63 && (v & 254) != 0) break;
            value |= (long) (v & 127) << shift;
            if ((v & 128) == 0) return value;
        }
        throw new IOException("Invalid protobuf varint");
    }

    /**
     * Reads the declared wire types only. Unused submessages and packet contents are never decoded.
     */
    static final class Field {
        final int number, wire;
        long value;
        ByteBuffer bytes;

        Field(ByteBuffer b) throws IOException {
            long tag = varint(b);
            if (tag <= 0 || tag > 0xffffffffL || (tag >>> 3) == 0)
                throw new IOException("Invalid tag");
            number = (int) (tag >>> 3);
            wire = (int) (tag & 7);
            switch (wire) {
                case 0:
                    value = varint(b);
                    break;
                case 1:
                    if (b.remaining() < 8) throw new IOException("Short fixed64");
                    value = b.getLong();
                    break;
                case 2:
                    long n = varint(b);
                    if (n < 0 || n > b.remaining()) throw new IOException("Invalid field size");
                    bytes = b.slice().order(ByteOrder.LITTLE_ENDIAN);
                    bytes.limit((int) n);
                    b.position(b.position() + (int) n);
                    break;
                case 5:
                    if (b.remaining() < 4) throw new IOException("Short fixed32");
                    value = Integer.toUnsignedLong(b.getInt());
                    break;
                default:
                    throw new IOException("Unsupported wire type");
            }
        }
    }

    static final class Frame {
        int kind;
        long node, nonce;
        boolean queueStatus;
        String firmware = "";
        JSONObject packet, cachedNode;
    }

    static Frame parse(byte[] payload) throws Exception {
        Frame result = new Frame();
        ByteBuffer b = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN);
        while (b.hasRemaining()) {
            Field f = new Field(b);
            if (f.number < 2 || f.number > 18) continue;
            result.kind = f.number;
            if (f.number == 7 && f.wire == 0) result.nonce = f.value;
            if (f.wire != 2) continue;
            if (f.number == 11) {
                // A normal client heartbeat returns FromRadio.queueStatus on DDM1.
                while (f.bytes.hasRemaining()) new Field(f.bytes);
                result.queueStatus = true;
            } else if (f.number == 2) result.packet = packet(f.bytes);
            else if (f.number == 4) {
                JSONObject node = new JSONObject();
                while (f.bytes.hasRemaining()) {
                    Field v = new Field(f.bytes);
                    if (v.number == 1 && v.wire == 0 && v.value > 0 && v.value <= 0xffffffffL)
                        node.put("node", String.format(Locale.ROOT, "!%08x", v.value));
                    if (v.number == 2 && v.wire == 2)
                        while (v.bytes.hasRemaining()) {
                            Field u = new Field(v.bytes);
                            if ((u.number == 2 || u.number == 3)
                                    && u.wire == 2
                                    && u.bytes.remaining() <= 128)
                                node.put(
                                        u.number == 2 ? "long_name" : "short_name",
                                        RfEvidence.bounded(
                                                StandardCharsets.UTF_8.decode(u.bytes).toString()));
                        }
                }
                if (node.has("node")) result.cachedNode = node;
            } else if (f.number == 3 || f.number == 13)
                while (f.bytes.hasRemaining()) {
                    Field v = new Field(f.bytes);
                    if (v.number != 1) continue;
                    if (f.number == 3 && v.wire == 0) result.node = v.value;
                    if (f.number == 13 && v.wire == 2 && v.bytes.remaining() <= 80)
                        result.firmware =
                                RfEvidence.bounded(
                                        StandardCharsets.UTF_8.decode(v.bytes).toString());
                }
        }
        return result;
    }

    private static JSONObject packet(ByteBuffer b) throws Exception {
        JSONObject row = new JSONObject().put("transport", 0).put("via_mqtt", false);
        JSONArray fields = new JSONArray();
        row.put("wire_fields", fields).put("wire_scope", "MeshPacket reception metadata only");
        while (b.hasRemaining()) {
            int start = b.position();
            Field f = new Field(b);
            // Keep exact encoded reception fields, including repeats and noncanonical varints.
            // Never copy application data, keys, configuration or unknown submessages.
            boolean fixed = f.number == 1 || f.number == 2 || f.number == 6
                    || f.number == 7 || f.number == 8;
            boolean scalar = f.number == 9 || f.number == 12 || f.number == 14
                    || f.number == 15 || f.number == 18 || f.number == 19 || f.number == 21;
            if (fixed && f.wire == 5 || scalar && f.wire == 0) {
                byte[] original = new byte[b.position() - start];
                ByteBuffer encoded = b.duplicate();
                encoded.position(start);
                encoded.get(original);
                fields.put(new JSONObject().put("id", f.number).put("offset", start)
                        .put("bytes", original.length).put("hex", SurveyExports.hex(original)));
            } else row.put("excluded_fields", row.optInt("excluded_fields")+1);
            switch (f.number) {
                case 1:
                    if (f.wire == 5 && f.value != 0)
                        row.put("source", String.format(Locale.ROOT, "!%08x", f.value));
                    break;
                case 2:
                    if (f.wire == 5)
                        row.put("destination", String.format(Locale.ROOT, "!%08x", f.value));
                    break;
                case 18:
                case 19:
                    if (f.wire == 0 && f.value >= 0 && f.value <= 255)
                        row.put(f.number == 19 ? "relay_node" : "next_hop", f.value);
                    break;
                case 6:
                    if (f.wire == 5) row.put("packet_id", f.value);
                    break;
                case 7:
                    if (f.wire == 5 && f.value > 0) row.put("rx_time", f.value);
                    break;
                case 8:
                    if (f.wire == 5) {
                        float snr = Float.intBitsToFloat((int) f.value);
                        if (Float.isFinite(snr)) row.put("snr", snr);
                    }
                    break;
                case 9:
                    if (f.wire == 0) row.put("hop_limit", f.value);
                    break;
                case 12:
                    if (f.wire == 0 && RfEvidence.signal((int) f.value))
                        row.put("rssi", (int) f.value);
                    break;
                case 14:
                    if (f.wire == 0) row.put("via_mqtt", f.value != 0);
                    break;
                case 15:
                    if (f.wire == 0) row.put("hop_start", f.value);
                    break;
                case 21:
                    if (f.wire == 0) row.put("transport", f.value);
                    break;
                default:
                    break;
            }
        }
        return row;
    }

    static void classify(
            JSONObject p, String node, double received, double start, boolean gps, JSONObject fix)
            throws JSONException {
        int transport = p.optInt("transport");
        double rx = p.optDouble("rx_time", 0), age = received - rx;
        String status;
        if (p.optBoolean("via_mqtt") || transport == 5) status = "mqtt";
        else if (node.equals(p.optString("source"))) status = "local";
        else if (!p.has("rssi") || transport < 1 || transport > 4) status = "unverified";
        else if (rx <= 0) status = "undated";
        else if (age < -2) status = "clock_uncertain";
        else status = age <= 10 && rx >= start - 1 ? "fresh" : "historical";
        int initial = p.optInt("hop_start", -1), left = p.optInt("hop_limit", -1);
        String route =
                initial >= left && initial <= 7 && left >= 0
                        ? (initial == left ? "no_hop_decrement" : "relayed")
                        : "unknown";
        boolean paired =
                gps
                        && status.equals("fresh")
                        && RfEvidence.validFix(fix)
                        && received >= fix.optDouble("time")
                        && received - fix.optDouble("time") <= 15
                        && Math.abs(rx - fix.optDouble("time")) <= 15;
        p.put("time", received)
                .put("class", status)
                .put("path", route)
                .put("observer_gps", paired ? fix : JSONObject.NULL)
                .put(
                        "gps_reason",
                        !gps
                                ? "gps_off"
                                : !status.equals("fresh")
                                        ? "ineligible_" + status
                                        : paired
                                                ? "paired"
                                                : fix == null
                                                        ? "awaiting_fix"
                                                        : "fix_outside_window");
    }
}
