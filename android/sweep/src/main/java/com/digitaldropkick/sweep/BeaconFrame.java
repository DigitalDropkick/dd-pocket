package com.digitaldropkick.sweep;

import com.digitaldropkick.radio.BssLoad;
import com.digitaldropkick.radio.ApAdmission;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;

/** Offline rendering of one public 802.11 beacon. Keep repeated and unknown elements in wire order. */
final class BeaconFrame {
  final String address, title, details, elements, dump;
  private static final int[] ALIGN = {8, 1, 1, 2, 2, 1, 1};
  private static final int[] SIZE = {8, 1, 1, 4, 2, 1, 1};

  static boolean broadcast(byte[] data, int size) {
    if (size < 8 || data[0] != 0) return false;
    int h = (data[2] & 255) | (data[3] & 255) << 8;
    if (h < 8 || h + 24 > size || (data[h] & 255) != 0x80 || (data[h + 1] & 0x43) != 0)
      return false;
    for (int i = h + 4; i < h + 10; i++) if (data[i] != -1) return false;
    return true;
  }

  private static String mac(byte[] b, int i) {
    StringBuilder text = new StringBuilder();
    for (int n = 0; n < 6; n++) {
      if (n > 0) text.append(':');
      text.append(Integer.toHexString(256 + (b[i + n] & 255)).substring(1));
    }
    return text.toString();
  }

  private static String label(int id) {
    switch (id) {
      case 0: return "SSID";
      case 1: return "Supported rates";
      case 3: return "Advertised primary channel";
      case 5: return "Traffic indication map";
      case 7: return "Country";
      case 11: return "BSS load";
      case 42: return "ERP";
      case 45: return "HT capabilities";
      case 48: return "RSN security";
      case 50: return "Extended rates";
      case 61: return "HT operation";
      case 127: return "Extended capabilities";
      case 191: return "VHT capabilities";
      case 192: return "VHT operation";
      case 221: return "Vendor specific";
      case 255: return "Extension";
      default: return "Unrecognized";
    }
  }

  private static String dump(byte[] packet) {
    StringBuilder out = new StringBuilder();
    String digits = "0123456789abcdef";
    for (int i = 0; i < packet.length; i += 8) {
      out.append(Integer.toHexString(65536 + i).substring(1)).append("  ");
      for (int j = i; j < i + 8; j++) {
        if (j >= packet.length) out.append("   ");
        else {
          int b = packet[j] & 255;
          out.append(digits.charAt(b >>> 4)).append(digits.charAt(b & 15)).append(' ');
        }
      }
      out.append(' ');
      for (int j = i; j < Math.min(i + 8, packet.length); j++) {
        int c = packet[j] & 255;
        out.append(c >= 32 && c < 127 ? (char)c : '.');
      }
      out.append('\n');
    }
    return out.toString();
  }

  BeaconFrame(BeaconCapture.Part part, long offset, byte[] record, byte[] data) {
    ByteBuffer r = ByteBuffer.wrap(record).order(part.order);
    long original = Integer.toUnsignedLong(r.getInt(12));
    Instant at = Instant.ofEpochSecond(Integer.toUnsignedLong(r.getInt(0)),
        r.getInt(4) * (part.nanos ? 1L : 1000L));
    ByteBuffer b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
    int h = b.getShort(2) & 65535;
    address = mac(data, h + 16);
    StringBuilder info = new StringBuilder(at.toString()).append("\nBSSID  ").append(address)
        .append("\nTransmitter  ").append(mac(data, h + 10))
        .append("\n").append(part.file).append(" @").append(offset)
        .append("\nSession  ").append(part.session)
        .append("\nStored / original  ").append(data.length).append(" / ").append(original)
        .append(" bytes").append(data.length < original ? " · truncated" : "")
        .append("\nRadiotap  ").append(h).append(" bytes");
    int first = b.getInt(4), word = first, pos = 8, flags = 0;
    while (word < 0 && pos + 4 <= h) {
      word = b.getInt(pos);
      pos += 4;
    }
    boolean valid = word >= 0;
    for (int i = 0; valid && i < SIZE.length; i++) {
      if ((first & (1 << i)) == 0) continue;
      pos = (pos + ALIGN[i] - 1) & -ALIGN[i];
      if (pos + SIZE[i] > h) { valid = false; break; }
      if (i == 1) {
        flags = data[pos] & 255;
        info.append("\nRadio flags  0x").append(Integer.toHexString(flags));
        if ((flags & 0x40) != 0) info.append(" · bad FCS reported");
      }
      if (i == 2) info.append("\nRate  ").append((data[pos] & 255) / 2.0).append(" Mb/s");
      if (i == 3) info.append("\nReceived frequency  ").append(b.getShort(pos) & 65535).append(" MHz");
      if (i == 5) info.append("\nRSSI  ").append(data[pos]).append(" dBm");
      if (i == 6) info.append("\nNoise  ").append(data[pos]).append(" dBm");
      pos += SIZE[i];
    }
    if (!valid) info.append("\nIncomplete receiver header");
    int end = (int)Math.min(data.length, original - ((flags & 0x10) != 0 ? 4 : 0));
    int seq = b.getShort(h + 22) & 65535;
    info.append("\nSequence / fragment  ").append(seq >> 4).append(" / ").append(seq & 15);
    String name = "SSID unavailable";
    StringBuilder ies = new StringBuilder();
    if (h + 36 <= end && valid) {
      info.append("\nTransmitter clock  ").append(Long.toUnsignedString(b.getLong(h + 24)))
          .append(" µs\nInterval  ").append(b.getShort(h + 32) & 65535)
          .append(" TU\nCapabilities  0x").append(Integer.toHexString(b.getShort(h + 34) & 65535));
      byte[] load = null;
      ApAdmission policy = new ApAdmission();
      boolean complete = end == original - ((flags & 0x10) != 0 ? 4 : 0);
      int count = 0;
      for (int i = h + 36; i < end;) {
        int id = data[i] & 255;
        ies.append("IE ").append(id).append(" · ").append(label(id)).append(" @").append(i);
        if (i + 1 >= end) { complete = false; ies.append(" · missing length"); break; }
        int size = data[i + 1] & 255, start = i + 2, limit = Math.min(start + size, end);
        ies.append(" · ").append(size).append(" B");
        if (id == 221 && limit == start + size) policy.vendor(Arrays.copyOfRange(data, start, limit));
        if (id == 11 && limit == start + size && ++count == 1) load = Arrays.copyOfRange(data, start, limit);
        if (limit < start + size) complete = false;
        if (limit < start + size) ies.append(" · truncated");
        else if (id == 0 && size <= 32) {
          String text = new String(data, start, size, StandardCharsets.UTF_8)
              .replaceAll("[\\p{Cc}\\p{Cf}]", " ").trim();
          name = text.isEmpty() ? "Hidden SSID" : text;
          ies.append("\n").append(name);
        } else if (id == 3 && size == 1) ies.append(" · ").append(data[start] & 255);
        ies.append("\n").append(BeaconCapture.hex(Arrays.copyOfRange(data, start, limit))).append("\n\n");
        i = limit;
      }
      info.append("\n").append((flags & 0x40) != 0 ? "BSS load excluded · bad FCS"
              : BssLoad.decode(load, count, complete).describe());
      info.append("\n").append(ApAdmission.describe(policy.state(complete && (flags & 0x40) == 0), policy.reason()));
    } else ies.append("Incomplete headers · see stored bytes");
    title = name + " · " + address;
    details = info.toString();
    elements = ies.length() == 0 ? "No elements retained" : ies.toString().trim();
    dump = "PCAP record header\n" + BeaconCapture.hex(record) + "\n\n" + dump(data);
  }
}
