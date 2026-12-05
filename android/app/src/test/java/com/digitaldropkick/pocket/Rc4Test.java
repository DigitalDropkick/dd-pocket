package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import org.json.*;
import org.junit.Test;

import java.io.*;
import java.util.*;

public class Rc4Test {
    static byte[] bytes(String hex) {
        byte[] b = new byte[hex.length() / 2];
        for (int i = 0; i < b.length; i++)
            b[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        return b;
    }

    JSONObject sdk() throws Exception {
        return new JSONObject(
                new String(
                        getClass().getResourceAsStream("/mesh-wire.json").readAllBytes(),
                        java.nio.charset.StandardCharsets.UTF_8));
    }

    @Test
    public void actualSdkMatchesNativeHandshake() throws Exception {
        JSONObject v = sdk();
        assertArrayEquals(bytes(v.getString("want_config_id")), MeshWire.control(3, 901));
        assertArrayEquals(bytes(v.getString("disconnect")), MeshWire.control(4, 1));
        assertArrayEquals(bytes(v.getString("heartbeat")), MeshWire.control(7, 0));
        assertEquals(42, MeshWire.parse(bytes(v.getString("info"))).node);
        assertEquals(901, MeshWire.parse(bytes(v.getString("ack"))).nonce);
        assertEquals("synthetic-fw", MeshWire.parse(bytes(v.getString("metadata"))).firmware);
        JSONObject packet = MeshWire.parse(bytes(v.getString("packet"))).packet;
        assertEquals(-83, packet.getInt("rssi"));
        assertEquals(-3.75, packet.getDouble("snr"), 0.0001);
    }

    @Test
    public void segmentedFramesRecoverFromNoise() throws Exception {
        byte[] payload = bytes(sdk().getString("packet"));
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        wire.write(bytes("e594c3ffff009494c300"));
        wire.write(payload.length);
        wire.write(payload);
        wire.write(bytes("94c30000"));
        for (int batch = 1; batch < wire.size(); batch++) {
            MeshWire.Framer framer = new MeshWire.Framer();
            List<byte[]> frames = new ArrayList<>();
            byte[] all = wire.toByteArray();
            for (int n = 0; n < all.length; n += batch) {
                byte[] part = Arrays.copyOfRange(all, n, Math.min(all.length, n + batch));
                framer.accept(part, part.length, frames::add);
            }
            assertEquals(1, framer.oversized);
            assertEquals(2, frames.size());
            assertArrayEquals(payload, frames.get(0));
        }
        assertThrows(IOException.class, () -> MeshWire.parse(bytes("1212ff")));
        assertThrows(IOException.class, () -> MeshWire.parse(bytes("ff")));
    }

    @Test
    public void receiverPositionOnlyForEligibleFreshMeasurements() throws Exception {
        JSONObject p = MeshWire.parse(bytes(sdk().getString("packet"))).packet;
        JSONObject fix =
                new JSONObject().put("lat", 0).put("lon", 0).put("time", 1000).put("accuracy_m", 4);
        MeshWire.classify(p, "!00000063", 1002, 998, true, fix);
        assertEquals("ineligible_local", p.getString("gps_reason"));
        assertTrue(p.isNull("observer_gps"));
        MeshWire.classify(p, "!0000002a", 1002, 998, true, fix);
        assertEquals("fresh", p.getString("class"));
        assertEquals("relayed", p.getString("path"));
        assertEquals("paired", p.getString("gps_reason"));
        MeshWire.classify(p, "!0000002a", 1040, 998, true, fix);
        assertEquals("historical", p.getString("class"));
        assertTrue(p.isNull("observer_gps"));
        p.put("via_mqtt", true);
        MeshWire.classify(p, "!0000002a", 1002, 998, true, fix);
        assertEquals("mqtt", p.getString("class"));
        p.put("via_mqtt", false).put("transport", 0);
        MeshWire.classify(p, "!0000002a", 1002, 998, true, fix);
        assertEquals("unverified", p.getString("class"));
    }

    // Adapted from N0RMA DetectTest.bleServiceData / malformedNeverThrows and FindAid (MIT, Ryan
    // Davis).
    @Test
    public void validatesRemoteIdEnvelopeWithoutExtractingIdentities() {
        byte[] payload = new byte[27];
        payload[0] = 13;
        assertTrue(Advertisement.remoteEnvelope(payload));
        payload[2] = (byte) 0xf2;
        assertFalse(Advertisement.remoteEnvelope(payload));
        byte[] packed = new byte[55];
        packed[0] = 13;
        packed[2] = (byte) 0xf1;
        packed[3] = 25;
        packed[4] = 2;
        assertTrue(Advertisement.remoteEnvelope(packed));
        packed[4] = 3;
        assertFalse(Advertisement.remoteEnvelope(packed));
        assertFalse(Advertisement.remoteEnvelope(new byte[] {13}));
        assertEquals("feed", Advertisement.alias("0000FEED-0000-1000-8000-00805F9B34FB"));
        assertNotEquals("feed", Advertisement.alias("abcdfeed-0000-1000-8000-00805f9b34fb"));
    }

    @Test
    public void calibratedBoundaryAndRelativeSignalAreConservative() {
        List<Double> v = Arrays.asList(-56., -54., -54., -54., -54.);
        assertEquals("Within 3 dB of strongest RSSI", Advertisement.relative(v));
        assertEquals("Stronger than boundary", Advertisement.perimeter(v, -70, 2));
        assertEquals("Weaker than boundary", Advertisement.perimeter(v, -40, 2));
        assertEquals("Boundary overlap", Advertisement.perimeter(v, -70, 10));
        assertEquals("Uncalibrated / insufficient", Advertisement.perimeter(v, Double.NaN, 2));
        assertEquals(
                "Uncalibrated / insufficient", Advertisement.perimeter(v.subList(0, 2), -75, 1));
    }

    @Test
    public void authenticRemoteReceiptRequiresExactLocalBundle() throws Exception {
        // Disposable in-memory receipt identity, unrelated to APK signing.
        java.security.KeyPairGenerator gen = java.security.KeyPairGenerator.getInstance("EC");
        gen.initialize(new java.security.spec.ECGenParameterSpec("secp256r1"));
        java.security.KeyPair pair = gen.generateKeyPair();
        String pem =
                "-----BEGIN PUBLIC KEY-----\n"
                        + Base64.getEncoder().encodeToString(pair.getPublic().getEncoded())
                        + "\n-----END PUBLIC KEY-----";
        java.security.PublicKey trusted = SyncReceipt.publicKey(pem);
        String id = "ab".repeat(16), sha = "cd".repeat(32);
        JSONObject ack =
                new JSONObject()
                        .put("schema", "dd-pocket-sync-receipt-v1")
                        .put("session", id)
                        .put("sha256", sha)
                        .put("station", "test-receiver")
                        .put("verified_at", 1000);
        java.security.Signature sig = java.security.Signature.getInstance("SHA256withECDSA");
        sig.initSign(pair.getPrivate());
        sig.update(SyncReceipt.message(ack));
        ack.put("signature", Base64.getEncoder().encodeToString(sig.sign()));
        SyncReceipt.verify(ack, id, sha, trusted, 1000);
        assertThrows(
                java.security.GeneralSecurityException.class,
                () -> SyncReceipt.verify(ack, id, "ee".repeat(32), trusted, 1000));
        ack.put("station", "other");
        assertThrows(
                java.security.GeneralSecurityException.class,
                () -> SyncReceipt.verify(ack, id, sha, trusted, 1000));
    }
}
