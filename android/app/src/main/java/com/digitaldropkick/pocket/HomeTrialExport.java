package com.digitaldropkick.pocket;

import android.database.sqlite.SQLiteDatabase;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;
import org.json.*;

final class HomeTrialExport {
  static byte[] bytes(String s) {
    return s.getBytes(StandardCharsets.UTF_8);
  }

  static void write(SQLiteDatabase db, JSONObject trial, Path path) throws Exception {
    Map<String, String> sums = new LinkedHashMap<>();
    try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(path))) {
      MessageDigest raw = MessageDigest.getInstance("SHA-256");
      long[] counts = {0, 0};
      zip.putNextEntry(new ZipEntry("stage-evidence.jsonl"));
      JSONObject analysis =
          HomeTrialReport.analyze(
              db,
              trial,
              (table, sid, stage, time, value) -> {
                byte[] line =
                    bytes(
                        new JSONObject()
                                .put("table_or_event", table)
                                .put("session", sid)
                                .put("stage", stage)
                                .put("journal_ms", time)
                                .put("row", new JSONObject(value))
                                .toString()
                            + "\n");
                raw.update(line);
                zip.write(line);
                counts[table.equals("observation") ? 0 : 1]++;
              });
      zip.closeEntry();
      sums.put("stage-evidence.jsonl", SurveyExports.hex(raw.digest()));
      add(zip, sums, "analysis.json", analysis);
      add(
          zip,
          sums,
          "manifest.json",
          new JSONObject()
              .put("schema", "dd-pocket-home-test-export-v1")
              .put("product_commit", BuildConfig.PRODUCT_COMMIT)
              .put("version", BuildConfig.VERSION_NAME)
              .put("trial_id", trial.getString("id"))
              .put("observation_rows", counts[0])
              .put("session_events", counts[1])
              .put(
                  "privacy",
                  "Private local export including exact identities and receiver GPS when"
                      + " available.")
              .put("cutoff_ms", System.currentTimeMillis()));
      StringBuilder manifest = new StringBuilder();
      for (Map.Entry<String, String> e : sums.entrySet())
        manifest.append(e.getValue()).append("  ").append(e.getKey()).append('\n');
      zip.putNextEntry(new ZipEntry("SHA256SUMS"));
      zip.write(bytes(manifest.toString()));
      zip.closeEntry();
    }
    try (ZipFile verified = new ZipFile(path.toFile())) {
      for (Map.Entry<String, String> e : sums.entrySet())
        try (InputStream in = verified.getInputStream(verified.getEntry(e.getKey()))) {
          if (!SurveyExports.digest(in).equals(e.getValue()))
            throw new IOException("Export checksum mismatch.");
        }
    }
  }

  private static void add(ZipOutputStream z, Map<String, String> sums, String name, JSONObject j)
      throws Exception {
    byte[] data = bytes(j.toString() + "\n");
    z.putNextEntry(new ZipEntry(name));
    z.write(data);
    z.closeEntry();
    sums.put(name, SurveyExports.hex(MessageDigest.getInstance("SHA-256").digest(data)));
  }
}
