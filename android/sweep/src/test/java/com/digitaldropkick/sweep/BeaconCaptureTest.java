package com.digitaldropkick.sweep;

import static org.junit.Assert.*;
import java.io.*;
import java.nio.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;

public final class BeaconCaptureTest {
  @Rule public TemporaryFolder cache = new TemporaryFolder();
  private static final String SID = "e".repeat(32);

  private static byte[] zip(Map<String,byte[]> members) throws Exception {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try (ZipOutputStream z = new ZipOutputStream(out)) {
      for (Map.Entry<String,byte[]> entry : members.entrySet()) {
        z.putNextEntry(new ZipEntry(entry.getKey()));
        z.write(entry.getValue());
        z.closeEntry();
      }
    }
    return out.toByteArray();
  }

  private static byte[] archive(byte[] pcap) throws Exception {
    byte[] nested = zip(Map.of("2412.beacons.pcap", pcap, "../2417.beacons.pcap", pcap,
        "2412.log", "ignored".getBytes()));
    return zip(Map.of("native/" + SID + ".zip", nested, "observations.jsonl", new byte[5000]));
  }

  private static byte[] packet(int address, int type) {
    ByteBuffer b = ByteBuffer.allocate(128).order(ByteOrder.LITTLE_ENDIAN);
    b.putShort((short)0).putShort((short)16).putInt(0x6a).putShort((short)0)
        .putShort((short)2412).putShort((short)0).put((byte)-47).put((byte)-95);
    b.putInt(type);
    for (int i = 0; i < 6; i++) b.put((byte)255);
    for (int i = 0; i < 2; i++) b.put(new byte[]{2,0,0,0,0,(byte)address});
    b.putShort((short)0).putLong(123L).putShort((short)100).putShort((short)17);
    b.put(new byte[]{0,0,(byte)250,1,0x11,(byte)250,1,0x22,3,8,0x44});
    return Arrays.copyOf(b.array(), b.position());
  }

  private static byte[] pcap(boolean nanos, ByteOrder order, byte[]... list) {
    ByteBuffer b = ByteBuffer.allocate(4096).order(order);
    b.putInt(nanos ? 0xa1b23c4d : 0xa1b2c3d4).putShort((short)2).putShort((short)4)
        .putLong(0).putInt(65535).putInt(127);
    for (byte[] pkt : list) b.putInt(1).putInt(123456).putInt(pkt.length).putInt(pkt.length).put(pkt);
    return Arrays.copyOf(b.array(), b.position());
  }

  private BeaconCapture open(byte[] data) throws Exception {
    String sha = BeaconCapture.hex(MessageDigest.getInstance("SHA-256").digest(data));
    return BeaconCapture.open(new ByteArrayInputStream(data), sha, cache.getRoot());
  }

  @Test public void originalBytesBoundariesAndPublicBroadcastFilter() throws Exception {
    byte[] a = packet(1, 0x80), directed = a.clone();
    directed[20] = 2;
    byte[] data = archive(pcap(false, ByteOrder.LITTLE_ENDIAN, a, packet(2,0x80),
        packet(1,0x08), packet(1,0x4080), directed, a));
    try (BeaconCapture c = open(data)) {
      assertEquals(1, c.parts.size());
      assertEquals(3, c.count);
      assertEquals(3, c.excluded);
      assertArrayEquals(new int[]{0,2}, c.matching(2));
      assertEquals(0, c.find(SID,"test/2412.beacons.pcap@24"));
      assertEquals(-1, c.find(SID,"test/2412.beacons.pcap@25"));
      assertEquals(-1, c.find("f".repeat(32),"test/2412.beacons.pcap@24"));
      BeaconFrame f = c.frame(0);
      assertTrue(f.details.contains("01.123456Z"));
      assertTrue(f.details.contains("-47 dBm"));
      assertTrue(f.title.startsWith("Hidden SSID"));
      assertTrue(f.elements.contains("truncated"));
      assertEquals(3, f.elements.split("IE 250").length);
      assertTrue(f.dump.contains("00 00 10 00 6a 00 00 00"));
      assertTrue(f.dump.contains("44 "));
      assertThrows(IOException.class, () -> c.frame(3));
    }
    assertEquals(0, cache.getRoot().list().length);
  }

  @Test public void retainsEarlierRecordsWithBadTailAndReportsBadFcs() throws Exception {
    byte[] a = packet(3, 0x80);
    a[8] = 0x40;
    byte[] raw = pcap(true, ByteOrder.BIG_ENDIAN,a,a);
    try (BeaconCapture c = open(archive(Arrays.copyOf(raw,raw.length-1)))) {
      assertEquals(1,c.count);
      assertEquals(1,c.issues);
      assertTrue(c.frame(0).details.contains("bad FCS"));
      assertTrue(c.frame(0).details.contains("01.000123456Z"));
    }
  }

  @Test public void noFabricatedFramesOrUnverifiedPreview() throws Exception {
    byte[] data = archive(new byte[22]);
    try (BeaconCapture c = open(data)) {
      assertEquals(0,c.count);
      assertEquals(1,c.issues);
    }
    assertThrows(IOException.class, () -> BeaconCapture.open(
        new ByteArrayInputStream(data), "0".repeat(64), cache.getRoot()));
    assertEquals(0, cache.getRoot().list().length);
    try (BeaconCapture c = open(zip(Map.of("observations.jsonl",new byte[0])))) {
      assertTrue(c.parts.isEmpty());
    }
  }
}
