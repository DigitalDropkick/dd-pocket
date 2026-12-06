package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.zip.*;
import org.json.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;

public class ExportPeriodTest {
  @Rule public TemporaryFolder tmp = new TemporaryFolder();
  final long end = Instant.parse("2026-01-03T00:00:00Z").toEpochMilli();

  @Test
  public void halfOpenUtcAcrossAllWindows() {
    for (int hours : ExportPeriod.HOURS) {
      ExportPeriod w = new ExportPeriod(hours, end);
      assertEquals(hours * 3600000L, end - w.start);
      assertTrue(w.overlaps(w.start, w.start));
      assertTrue(w.overlaps(w.start - 5000, w.start));
      assertFalse(w.overlaps(end, end));
      assertFalse(w.overlaps(0, 0));
      assertFalse(w.overlaps(w.start - 2, w.start - 1));
    }
    assertThrows(IllegalArgumentException.class, () -> new ExportPeriod(3, end));
    ZoneId local = ZoneId.of("America/New_York");
    assertEquals(0, ExportPeriod.stamp("2026-11-01T01:30:00", local));
    assertEquals(0, ExportPeriod.stamp("2026-03-08T02:30:00", local));
    assertEquals(end, ExportPeriod.stamp("20260102-190000-field", local));
  }

  @Test
  public void exactClassificationSeparatesOwnerEvidenceAndPriorReception() {
    assertEquals(IdentityReview.NEW, IdentityReview.status("unclassified", false, false));
    assertEquals(IdentityReview.RETURNING, IdentityReview.status("unclassified", false, true));
    assertEquals(IdentityReview.EXPECTED, IdentityReview.status("unclassified", true, false));
    assertEquals("Marked familiar", IdentityReview.status("familiar", false, false));
    assertEquals("Probable equipment match", IdentityReview.status("probable", false, false));
    assertEquals("Verified equipment", IdentityReview.status("verified", false, true));
  }

  @Test
  public void subsetLinkedOriginalsAndKeepTheirChecksums() throws Exception {
    ExportPeriod period = new ExportPeriod(24, end);
    Path input = tmp.newFile("all.zip").toPath(), selected = tmp.newFile("selected.zip").toPath();
    String[] ids = {"1".repeat(32), "2".repeat(32), "3".repeat(32)};
    JSONArray entries = new JSONArray();
    try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(input))) {
      for (int i = 0; i < 3; i++) {
        String label = "PRIVATE-FIXTURE-" + i;
        JSONObject view = new JSONObject();
        if (i < 2) {
          long first = i == 0 ? period.start / 1000 - 1 : end / 1000;
          view.put(
              "captures",
              new JSONArray()
                  .put(new JSONObject().put("first_epoch", first).put("last_epoch", first + 5)));
        }
        String prefix = "capture/" + ids[i] + "/";
        write(zip, prefix + "view.json", view.toString());
        write(zip, prefix + "original.pcap", label);
        entries.put(
            new JSONObject()
                .put("kind", "capture")
                .put("title", label)
                .put("id", ids[i])
                .put("files", new JSONArray().put("view.json").put("original.pcap")));
      }
      write(
          zip,
          "manifest.json",
          new JSONObject()
              .put("schema", "dd-pocket-retained-results-v1")
              .put("entries", entries)
              .put("includes_original_pcaps", true)
              .toString());
    }
    PeriodAttachments attachments = new PeriodAttachments();
    attachments.nativeFiles(input, period, selected);
    try (ZipFile zip = new ZipFile(selected.toFile())) {
      JSONObject m = PeriodAttachments.read(zip, "manifest.json");
      assertEquals(1, m.getJSONArray("entries").length());
      assertEquals(1, m.getJSONObject("selection_counts").getInt("undated"));
      assertEquals(1, m.getJSONObject("selection_counts").getInt("outside_window"));
      assertEquals(1, m.getJSONObject("selection_counts").getInt("overlapping_boundary"));
      assertNull(zip.getEntry("capture/" + ids[1] + "/original.pcap"));
      assertNull(zip.getEntry("capture/" + ids[2] + "/original.pcap"));
      try (BufferedReader lines =
          new BufferedReader(
              new InputStreamReader(
                  zip.getInputStream(zip.getEntry("SHA256SUMS")), StandardCharsets.UTF_8))) {
        for (String line; (line = lines.readLine()) != null; ) {
          String[] member = line.split("  ", 2);
          assertEquals(
              member[0], SurveyExports.digest(zip.getInputStream(zip.getEntry(member[1]))));
        }
      }
    }
  }

  private static void write(ZipOutputStream zip, String name, String bytes) throws IOException {
    zip.putNextEntry(new ZipEntry(name));
    zip.write(bytes.getBytes(StandardCharsets.UTF_8));
    zip.closeEntry();
  }
}
