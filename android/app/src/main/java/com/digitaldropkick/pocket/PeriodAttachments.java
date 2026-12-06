package com.digitaldropkick.pocket;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.time.ZoneId;
import java.util.*;
import java.util.zip.*;
import org.json.*;

/** Subsets an existing read-only Termux result bundle without changing the installed bridge. */
final class PeriodAttachments {
  final JSONObject coverage = new JSONObject();
  final ZoneId zone = ZoneId.systemDefault();
  private int outside, undated, included, limited, crossing;

  private void count(ExportPeriod.Span s, ExportPeriod w) {
    if (s.first == 0) undated++;
    else if (!w.overlaps(s.first, s.last)) outside++;
    else {
      included++;
      if (s.first < w.start || s.last >= w.end) crossing++;
    }
  }

  private JSONObject totals() throws JSONException {
    return new JSONObject()
        .put("included", included)
        .put("outside_window", outside)
        .put("undated", undated)
        .put("overlapping_boundary", crossing)
        .put("limited", limited);
  }

  List<Path> phone(LocalReports reports, ExportPeriod period) throws Exception {
    List<Path> matches = new ArrayList<>();
    for (Path p : reports.list(false)) {
      ExportPeriod.Span s = new ExportPeriod.Span();
      if (p.getFileName().toString().endsWith(".pending")) s.add(LocalReports.date(p));
      else {
        boolean ble = p.getParent().equals(reports.folder(true));
        try {
          s = ExportPeriod.span(LocalReports.read(p, ble), zone);
        } catch (Exception invalid) {
          limited++;
        }
      }
      count(s, period);
      if (period.overlaps(s.first, s.last)) matches.add(p);
    }
    coverage.put("phone_reports", totals());
    return matches;
  }

  static JSONObject read(ZipFile zip, String path) throws Exception {
    ZipEntry entry = zip.getEntry(path);
    if (entry == null) return null;
    try (InputStream stream = zip.getInputStream(entry)) {
      return new JSONObject(new String(BleArchive.read(stream), StandardCharsets.UTF_8));
    }
  }

  void nativeFiles(Path original, ExportPeriod period, Path destination) throws Exception {
    outside = undated = included = limited = crossing = 0;
    try (ZipFile zip = new ZipFile(original.toFile());
        ZipOutputStream out =
            new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(destination)))) {
      JSONObject source = read(zip, "manifest.json");
      if (source == null || !"dd-pocket-retained-results-v1".equals(source.optString("schema")))
        throw new IOException("Native result manifest unavailable");
      JSONArray chosen = new JSONArray(), items = source.getJSONArray("entries");
      StringBuilder hashes = new StringBuilder();
      for (int i = 0; i < items.length(); i++) {
        JSONObject item = items.getJSONObject(i);
        String kind = item.getString("kind"), id = item.getString("id");
        if (!kind.matches("[a-z]+") || !id.matches("[a-f0-9]{32}"))
          throw new IOException("Invalid result identity");
        String prefix = kind + "/" + id + "/";
        ExportPeriod.Span s = ExportPeriod.span(item, zone);
        JSONObject view = null;
        try {
          view = read(zip, prefix + "view.json");
        } catch (IOException | JSONException invalid) {
          limited++;
        }
        if (view != null) {
          ExportPeriod.Span t = ExportPeriod.span(view, zone);
          s.add(t.first);
          s.add(t.last);
        }
        if (s.first == 0) s.add(ExportPeriod.stamp(item.optString("title"), zone));
        // A matched frozen reference may also contain its source training and held-out comparison.
        if (kind.equals("reference") && period.overlaps(s.first, s.last))
          item.put(
              "scope",
              "Whole reference and comparison context; member observations may fall outside the"
                  + " period.");
        count(s, period);
        if (!period.overlaps(s.first, s.last)) continue;
        if (item.has("limitation")) limited++;
        chosen.put(item);
        JSONArray paths = item.getJSONArray("files");
        for (int f = 0; f < paths.length(); f++) {
          String leaf = paths.getString(f);
          if (!leaf.matches("[a-zA-Z0-9_.-]+") || leaf.equals(".."))
            throw new IOException("Invalid member");
          String path = prefix + leaf;
          ZipEntry entry = zip.getEntry(path);
          if (entry == null) throw new IOException("Missing native result member");
          try (InputStream in = zip.getInputStream(entry)) {
            member(out, hashes, path, in);
          }
        }
      }
      JSONObject manifest =
          new JSONObject()
              .put("schema", "dd-pocket-retained-results-v1")
              .put("window", period.description())
              .put("entries", chosen)
              .put("selection_counts", totals())
              .put("limitations", source.opt("limitations"))
              .put("includes_original_pcaps", source.optBoolean("includes_original_pcaps"));
      member(
          out,
          hashes,
          "manifest.json",
          new ByteArrayInputStream(manifest.toString().getBytes(StandardCharsets.UTF_8)));
      SurveyExports.entry(out, "SHA256SUMS");
      out.write(hashes.toString().getBytes(StandardCharsets.UTF_8));
      out.closeEntry();
      coverage.put("linked_termux", totals());
    }
  }

  private static void member(ZipOutputStream out, StringBuilder hashes, String name, InputStream in)
      throws Exception {
    SurveyExports.entry(out, name);
    MessageDigest digest = MessageDigest.getInstance("SHA-256");
    RetainedResults.copy(in, new DigestOutputStream(out, digest));
    out.closeEntry();
    hashes.append(SurveyExports.hex(digest.digest())).append("  ").append(name).append('\n');
  }
}
