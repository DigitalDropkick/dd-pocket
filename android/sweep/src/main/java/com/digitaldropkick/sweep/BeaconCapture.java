package com.digitaldropkick.sweep;

import java.io.*;
import java.nio.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;

/** Read only Pocket's saved, broadcast-beacon PCAPs. Never extract an archive-supplied path. */
final class BeaconCapture implements Closeable {
  static final class Part {
    final String session, file;
    final long base;
    final int first;
    boolean nanos;
    ByteOrder order;
    int count;
    Part(String session, String file, long base, int first) {
      this.session = session;
      this.file = file;
      this.base = base;
      this.first = first;
    }
  }

  final List<Part> parts = new ArrayList<>();
  final RandomAccessFile spool;
  private final long budget;
  private int[] offsets = new int[1024];
  private long[] addresses = new long[1024];
  int count, issues, excluded;
  String firstIssue = "";

  private BeaconCapture(File cache) throws IOException {
    budget = Math.min(1024L * 1024 * 1024, cache.getUsableSpace() / 2);
    File f = File.createTempFile("beacons-", ".tmp", cache);
    spool = new RandomAccessFile(f, "rw");
    // Android and Linux keep this descriptor usable until close, even on process death.
    if (!f.delete()) {
      spool.close();
      throw new IOException("Unable to reserve private temporary storage");
    }
  }

  static BeaconCapture open(InputStream in, String expected, File cache) throws IOException {
    BeaconCapture capture = new BeaconCapture(cache);
    try {
      capture.load(in, expected);
      return capture;
    } catch (IOException | RuntimeException e) {
      capture.close();
      throw e;
    }
  }

  private static void check() throws IOException {
    if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
  }

  private void load(InputStream in, String expected) throws IOException {
    MessageDigest hash;
    try {
      hash = MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException impossible) {
      throw new AssertionError(impossible);
    }
    byte[] buffer = new byte[65536];
    try (DigestInputStream raw = new DigestInputStream(new BufferedInputStream(in), hash);
        ZipInputStream outer = new ZipInputStream(raw)) {
      ZipEntry e;
      while ((e = outer.getNextEntry()) != null) {
        check();
        String name = e.getName();
        if (name.matches("native/[a-f0-9]{32}\\.zip")) {
          try (ZipInputStream nested = new ZipInputStream(new FilterInputStream(outer) {
            @Override public void close() {} // The outer archive owns the stream.
          })) {
            ZipEntry sub;
            while ((sub = nested.getNextEntry()) != null) {
              check();
              String file = sub.getName();
              if (file.matches("[0-9]{4}\\.beacons\\.pcap")) {
                long base = spool.getFilePointer();
                int n;
                while ((n = nested.read(buffer)) != -1) {
                  check();
                  if (spool.getFilePointer() + n > budget)
                    throw new IOException("Insufficient private preview space. Use Export complete ZIP.");
                  spool.write(buffer, 0, n);
                }
                index(new Part(name.substring(7, 39), file, base, count), spool.getFilePointer());
              } else drain(nested, buffer);
            }
          }
        }
        drain(outer, buffer);
      }
      // ZipInputStream may stop at the central directory. Include every remaining byte.
      drain(raw, buffer);
    }
    if (!hex(hash.digest()).equalsIgnoreCase(expected))
      throw new IOException("Archive checksum mismatch. Reopen Saved or rebuild from originals.");
  }

  int[] matching(int index) {
    long address = addresses[index];
    int n = 0;
    for (int i = 0; i < count; i++) if (addresses[i] == address) n++;
    int[] matches = new int[n];
    n = 0;
    for (int i = 0; i < count; i++) if (addresses[i] == address) matches[n++] = i;
    return matches;
  }

  private static void drain(InputStream in, byte[] buf) throws IOException {
    while (in.read(buf) != -1) check();
  }

  static String hex(byte[] bytes) {
    String alphabet = "0123456789abcdef";
    StringBuilder s = new StringBuilder(bytes.length * 2);
    for (byte b : bytes) s.append(alphabet.charAt((b & 255) >>> 4)).append(alphabet.charAt(b & 15));
    return s.toString();
  }

  private void issue(Part p, long offset, String message) {
    if (issues++ == 0) firstIssue = p.file + " @" + offset + " · " + message;
  }

  private void index(Part p, long end) throws IOException {
    parts.add(p);
    try {
      if (end - p.base < 24) {
        issue(p, 0, "Incomplete PCAP header");
        return;
      }
      spool.seek(p.base);
      byte[] bytes = new byte[24];
      spool.readFully(bytes);
      ByteBuffer header = ByteBuffer.wrap(bytes);
      int magic = header.getInt(0);
      if (magic == 0xd4c3b2a1 || magic == 0x4d3cb2a1) header.order(ByteOrder.LITTLE_ENDIAN);
      p.order = header.order();
      int kind = header.getInt(0);
      p.nanos = kind == 0xa1b23c4d;
      int snap = header.getInt(16);
      if ((!p.nanos && kind != 0xa1b2c3d4) || header.getShort(4) != 2 || header.getShort(6) != 4
          || snap <= 0 || snap > (16 << 20) || (header.getInt(20) & 0xffff) != 127) {
        issue(p, 0, "Unsupported PCAP header");
        return;
      }
      long pos = p.base + 24;
      byte[] sample = new byte[65535];
      while (pos < end) {
        check();
        if (end - pos < 16) {
          issue(p, pos - p.base, "Incomplete record header");
          break;
        }
        spool.readFully(bytes, 0, 16);
        int sub = header.getInt(4), size = header.getInt(8);
        if (sub < 0 || sub >= (p.nanos ? 1000000000 : 1000000) || size < 0 || size > snap
            || size > Integer.toUnsignedLong(header.getInt(12)) || end - pos - 16 < size) {
          issue(p, pos - p.base, "Invalid or truncated record");
          break;
        }
        if (size > sample.length) {
          issue(p, pos - p.base, "Oversized record");
          spool.seek(pos + 16 + size);
        } else {
          spool.readFully(sample, 0, size);
          if (BeaconFrame.broadcast(sample, size)) {
            if (count >= 4000000) throw new IOException("Preview limit reached. Export the ZIP.");
            if (count == offsets.length) {
              offsets = Arrays.copyOf(offsets, offsets.length * 2);
              addresses = Arrays.copyOf(addresses, addresses.length * 2);
            }
            int bssid = ((sample[2] & 255) | (sample[3] & 255) << 8) + 16;
            long address = 0;
            for (int j = bssid; j < bssid + 6; j++) address = address << 8 | (sample[j] & 255);
            addresses[count] = address;
            offsets[count++] = (int) pos;
            p.count++;
          } else excluded++;
        }
        pos += 16L + size;
      }
    } finally {
      spool.seek(end);
    }
  }

  int find(String sid, String ref) {
    int at = ref.lastIndexOf('@');
    if (at < 0) return -1;
    for (Part p : parts) {
      if (p.session.equals(sid) && ref.substring(0, at).endsWith("/" + p.file)) {
        try {
          long n = Long.parseLong(ref.substring(at + 1));
          if (n < 24 || n > budget) return -1;
          if (p.base + n > Integer.MAX_VALUE) return -1;
          int i = Arrays.binarySearch(offsets, p.first, p.first + p.count, (int) (p.base + n));
          if (i >= 0) return i;
        } catch (NumberFormatException invalid) {
          return -1;
        }
      }
    }
    return -1;
  }

  BeaconFrame frame(int index) throws IOException {
    if (index < 0 || index >= count) throw new IOException("Frame unavailable");
    for (Part p : parts) {
      if (index < p.first || index >= p.first + p.count) continue;
      spool.seek(offsets[index]);
      byte[] record = new byte[16];
      spool.readFully(record);
      byte[] data = new byte[ByteBuffer.wrap(record).order(p.order).getInt(8)];
      spool.readFully(data);
      return new BeaconFrame(p, offsets[index] - p.base, record, data);
    }
    throw new IOException("Capture unavailable");
  }

  @Override public void close() throws IOException { spool.close(); }
}
