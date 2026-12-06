package com.digitaldropkick.pocket;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import org.json.*;

/**
 * Rolling collection-time windows. All numeric bounds are UTC epoch milliseconds, end exclusive.
 */
final class ExportPeriod {
  static final int[] HOURS = {6, 12, 24, 72, 168};
  static final String[] LABELS = {"6 hours", "12 hours", "24 hours", "3 days", "7 days"};
  final int hours;
  final long start, end;

  ExportPeriod(int hours, long end) {
    boolean supported = false;
    for (int h : HOURS) if (hours == h) supported = true;
    if (!supported || end <= hours * 3600000L)
      throw new IllegalArgumentException("Invalid export period");
    this.hours = hours;
    this.end = end;
    start = end - hours * 3600000L;
  }

  boolean overlaps(long first, long last) {
    return first > 0 && first < end && last >= start && last >= first;
  }

  static final class Span {
    long first, last;

    void add(long time) {
      if (time <= 0) return;
      first = first == 0 ? time : Math.min(first, time);
      last = Math.max(last, time);
    }
  }

  static long stamp(String value, ZoneId zone) {
    if (value == null || value.isEmpty()) return 0;
    try {
      return Instant.parse(value).toEpochMilli();
    } catch (DateTimeException ignored) {
    }
    try {
      LocalDateTime local =
          value.matches("[0-9]{8}-[0-9]{6}.*")
              ? LocalDateTime.parse(
                  value.substring(0, 15),
                  DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT))
              : LocalDateTime.parse(value);
      List<ZoneOffset> offsets = zone.getRules().getValidOffsets(local);
      return offsets.size() == 1 ? local.toInstant(offsets.get(0)).toEpochMilli() : 0;
    } catch (DateTimeException ignored) {
      return 0;
    }
  }

  static Span span(JSONObject doc, ZoneId zone) {
    Span times = new Span();
    if (doc == null) return times;
    // Prefer packet-header times and explicit survey times to a fallback local capture name.
    JSONArray captures = doc.optJSONArray("captures");
    for (int i = 0; captures != null && i < captures.length(); i++) {
      JSONObject cap = captures.optJSONObject(i);
      if (cap != null) {
        times.add(RfEvidence.ms(cap, "first_epoch"));
        times.add(RfEvidence.ms(cap, "last_epoch"));
      }
    }
    for (String field :
        new String[] {"started_utc", "ended_utc", "started_at", "updated_at", "updated_utc"})
      times.add(stamp(doc.optString(field), zone));
    if (times.first == 0) {
      for (String field :
          new String[] {"captured", "captured_local", "reviewed_utc", "created_utc", "survey"})
        times.add(stamp(doc.optString(field), zone));
    }
    if (times.first == 0)
      for (String field : new String[] {"session", "source", "reference", "recovery"}) {
        JSONObject inner = doc.optJSONObject(field);
        if (inner != null) {
          Span inside = span(inner, zone);
          times.add(inside.first);
          times.add(inside.last);
          if (times.first > 0) break;
        }
      }
    return times;
  }

  JSONObject description() throws JSONException {
    return new JSONObject()
        .put("hours", hours)
        .put("start_ms", start)
        .put("end_exclusive_ms", end)
        .put("start_utc", Instant.ofEpochMilli(start).toString())
        .put("end_exclusive_utc", Instant.ofEpochMilli(end).toString())
        .put(
            "basis",
            "Phone rows use their recorded journal time. Attachments use recorded survey or capture"
                + " times. An overlapping original is a whole file.");
  }
}
