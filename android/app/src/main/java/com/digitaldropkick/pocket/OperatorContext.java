package com.digitaldropkick.pocket;

import android.content.Context;
import android.util.AtomicFile;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import org.json.*;

/**
 * Local operator testimony and review hypotheses. The RF journal and equipment registry are
 * read-only inputs.
 */
final class OperatorContext {
  static final String SCHEMA = "dd-pocket-operator-context-v1";
  static final int LIMIT = 3000, BYTES = 8 * 1024 * 1024;
  static final String[] STATES = {
    "present",
    "powered_off",
    "moved",
    "transmitting",
    "hotspot_enabled",
    "experiment_not_performed",
    "site_confirmed"
  };
  static final String[] LABELS = {
    "Present",
    "Powered off",
    "Moved",
    "Actively transmitting",
    "Hotspot enabled",
    "Experiment not performed",
    "Location confirmed"
  };
  private static final String[] FIELDS = {
    "id",
    "kind",
    "state",
    "subject",
    "asset_id",
    "site",
    "session",
    "precision",
    "zone",
    "provenance",
    "note",
    "role",
    "address",
    "confidence"
  };
  private static final String[] TIMES = {"from_ms", "to_ms", "recorded_ms"};
  private static final String[] PRECISIONS = {"event", "interval", "date"};
  private static final List<String> ROLES =
      Arrays.asList("ble_advertiser", "bluetooth_classic", "wifi_bssid", "wifi_client");

  static String label(String state) {
    int idx = Arrays.asList(STATES).indexOf(state);
    return idx < 0 ? "Candidate association" : LABELS[idx];
  }

  static boolean overlaps(JSONObject n, long first, long end, String session) {
    String sid = n.optString("session");
    return (session.isEmpty() || sid.isEmpty() || sid.equals(session))
        && n.optLong("from_ms") < end
        && first < n.optLong("to_ms");
  }

  static JSONObject entry(
      String state,
      String subject,
      String asset,
      String site,
      String session,
      String precision,
      ZoneId zone,
      long from,
      long end,
      String note)
      throws JSONException {
    return new JSONObject()
        .put("id", UUID.randomUUID().toString())
        .put("kind", "context")
        .put("state", state)
        .put("subject", subject)
        .put("asset_id", asset)
        .put("site", site)
        .put("session", session)
        .put("precision", precision)
        .put("zone", zone.getId())
        .put("from_ms", from)
        .put("to_ms", end)
        .put("recorded_ms", System.currentTimeMillis())
        .put("provenance", "owner-reported")
        .put("note", note)
        .put("role", "")
        .put("address", "")
        .put("confidence", "");
  }

  private static void require(boolean ok, String message) throws JSONException {
    if (!ok) throw new JSONException(message);
  }

  static JSONObject checked(JSONObject raw) throws JSONException {
    require(
        raw.length() == FIELDS.length + TIMES.length, "Unrecognized or missing context fields.");
    JSONObject n = new JSONObject();
    for (String k : FIELDS) {
      Object v = raw.get(k);
      require(
          v instanceof String
              && ((String) v).length() <= (k.equals("note") ? 1200 : 160)
              && ((String) v).chars().noneMatch(x -> x < 32 && x != '\n'),
          "Invalid field: " + k);
      n.put(k, ((String) v).trim());
    }
    for (String k : TIMES) {
      Object value = raw.get(k);
      require(value instanceof Long || value instanceof Integer, "Expected timestamp: " + k);
      long t = ((Number) value).longValue();
      require(t > 0 && t < 253402300800000L, "Invalid time: " + k);
      n.put(k, t);
    }
    try {
      require(
          UUID.fromString(n.getString("id")).toString().equals(n.getString("id")),
          "Invalid note ID.");
    } catch (IllegalArgumentException e) {
      throw new JSONException("Invalid note ID.");
    }
    long first = n.getLong("from_ms"), end = n.getLong("to_ms");
    require(
        end > first && !n.getString("subject").isEmpty(),
        "Select a subject and valid time bounds.");
    String precision = n.getString("precision");
    require(Arrays.asList(PRECISIONS).contains(precision), "Unknown time precision.");
    try {
      ZoneId zone = ZoneId.of(n.getString("zone"));
      if (precision.equals("date")) {
        LocalDate date = Instant.ofEpochMilli(first).atZone(zone).toLocalDate();
        require(
            first == date.atStartOfDay(zone).toInstant().toEpochMilli()
                && end == date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),
            "Date-only bounds do not match timezone.");
      }
    } catch (DateTimeException e) {
      throw new JSONException("Unknown time zone.");
    }
    require(!precision.equals("event") || end == first + 1, "An event marks one instant.");
    String kind = n.getString("kind");
    if (kind.equals("context")) {
      require(
          Arrays.asList(STATES).contains(n.getString("state"))
              && n.getString("provenance").equals("owner-reported")
              && n.getString("address").isEmpty()
              && n.getString("confidence").isEmpty()
              && n.getString("role").isEmpty(),
          "A reported circumstance must be separate from a candidate identity.");
    } else {
      String addr = n.getString("address").toUpperCase(Locale.ROOT);
      require(
          kind.equals("candidate")
              && n.getString("state").equals("candidate")
              && n.getString("provenance").equals("owner-nominated")
              && ROLES.contains(n.getString("role"))
              && addr.matches("(?:[0-9A-F]{2}:){5}[0-9A-F]{2}")
              && Arrays.asList("tentative", "high").contains(n.getString("confidence"))
              && !n.getString("note").isEmpty(),
          "A candidate needs a radio role, exact address, review confidence and evidence.");
      n.put("address", addr);
    }
    return n;
  }

  static JSONObject packet(Collection<JSONObject> entries) throws JSONException {
    JSONArray array = new JSONArray();
    for (JSONObject n : entries) array.put(n);
    return new JSONObject().put("schema", SCHEMA).put("entries", array);
  }

  static String readText(InputStream in) throws IOException {
    ByteArrayOutputStream buf = new ByteArrayOutputStream();
    byte[] block = new byte[16384];
    int n;
    while ((n = in.read(block)) != -1) {
      if (buf.size() + n > BYTES) throw new IOException("Context exceeds the 8 MiB limit.");
      buf.write(block, 0, n);
    }
    return buf.toString("UTF-8");
  }

  static LinkedHashMap<String, JSONObject> decode(String text) throws JSONException {
    JSONTokener input = new JSONTokener(text);
    Object value = input.nextValue();
    require(
        value instanceof JSONObject && input.nextClean() == 0,
        "Expected a single context document.");
    JSONObject doc = (JSONObject) value;
    require(
        doc.length() == 2 && SCHEMA.equals(doc.getString("schema")),
        "Unsupported operator-context document.");
    JSONArray a = doc.getJSONArray("entries");
    require(a.length() <= LIMIT, "Context entry limit exceeded.");
    LinkedHashMap<String, JSONObject> entries = new LinkedHashMap<>();
    for (int i = 0; i < a.length(); i++) {
      JSONObject n = checked(a.getJSONObject(i));
      JSONObject prev = entries.put(n.getString("id"), n);
      require(
          prev == null || prev.toString().equals(n.toString()), "Conflicting entries share an ID.");
    }
    return entries;
  }

  private static AtomicFile file(Context c) {
    return new AtomicFile(new File(c.getFilesDir(), "operator-context-v1.json"));
  }

  private static LinkedHashMap<String, JSONObject> read(Context c)
      throws IOException, JSONException {
    AtomicFile f = file(c);
    try (InputStream in = f.openRead()) {
      return decode(readText(in));
    } catch (FileNotFoundException missing) {
      if (f.getBaseFile().exists() || new File(f.getBaseFile().getPath() + ".bak").exists())
        throw missing;
      return new LinkedHashMap<>();
    }
  }

  private static void write(Context c, Map<String, JSONObject> entries) throws Exception {
    require(entries.size() <= LIMIT, "Local context entry limit reached.");
    byte[] bytes = packet(entries.values()).toString().getBytes(StandardCharsets.UTF_8);
    if (bytes.length > BYTES) throw new IOException("Local context exceeds 8 MiB.");
    AtomicFile f = file(c);
    FileOutputStream out = f.startWrite();
    try {
      out.write(bytes);
      f.finishWrite(out);
    } catch (Exception e) {
      f.failWrite(out);
      throw e;
    }
  }

  static synchronized List<JSONObject> list(Context c, long first, long end, String session)
      throws Exception {
    List<JSONObject> result = new ArrayList<>();
    for (JSONObject n : read(c).values()) if (overlaps(n, first, end, session)) result.add(n);
    result.sort(
        Comparator.comparingLong((JSONObject n) -> n.optLong("from_ms"))
            .reversed()
            .thenComparing(
                Comparator.comparingLong((JSONObject n) -> n.optLong("recorded_ms")).reversed()));
    return result;
  }

  static synchronized int merge(Context c, Collection<JSONObject> rows, boolean apply)
      throws Exception {
    Map<String, JSONObject> local = read(c);
    int before = local.size();
    for (JSONObject raw : rows) {
      JSONObject n = checked(raw);
      String key = n.getString("id");
      JSONObject old = local.get(key);
      require(
          old == null || old.toString().equals(n.toString()),
          "A saved entry has this ID with different content. Nothing was imported.");
      local.put(key, n);
    }
    require(local.size() <= LIMIT, "Local context entry limit reached.");
    if (apply && local.size() != before) write(c, local);
    return local.size() - before;
  }

  static synchronized void remove(Context c, String key) throws Exception {
    Map<String, JSONObject> local = read(c);
    if (local.remove(key) != null) write(c, local);
  }
}
