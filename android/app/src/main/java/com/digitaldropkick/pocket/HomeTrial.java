package com.digitaldropkick.pocket;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.*;
import org.json.*;

/**
 * Six operator gates. Each timed segment owns a regular field cycle and its own source sessions.
 */
final class HomeTrial {
  static final String PREF = "guided-home-v1";
  static final String START = "confirmGuidedHome",
      PAUSE = "pauseGuidedHome",
      ABORT = "abortGuidedHome";
  static final String[] NAMES = {
    "Home-Baseline",
    "iPhone-Hotspot-Off",
    "iPhone-BT-Off",
    "iPad-BT-Off",
    "Beats-On",
    "Everything-Restored"
  };
  static final int[] SECONDS = {600, 300, 300, 300, 300, 600};
  static final String[] INSTRUCTIONS = {
    "Keep the OnePlus stationary on independent Home Wi-Fi. Confirm the iPhone hotspot and"
        + " Bluetooth are on, iPad Bluetooth is on and Beats are off. Keep the normal connections"
        + " and positions.",
    "Turn off Personal Hotspot on the iPhone. Leave Bluetooth on for both Apple devices and keep"
        + " Beats off.",
    "On the iPhone open Settings → Bluetooth and turn Bluetooth off. Keep its hotspot off, iPad"
        + " Bluetooth on and Beats off.",
    "On the iPad open Settings → Bluetooth and turn Bluetooth off. Keep the iPhone hotspot and"
        + " Bluetooth off and Beats off.",
    "Power on the Beats. Leave both Apple Bluetooth radios and the iPhone hotspot off. Keep the"
        + " equipment in place.",
    "Restore the original conditions. Turn iPhone and iPad Bluetooth on, enable the iPhone hotspot"
        + " and power the Beats off. Keep the OnePlus on Home Wi-Fi."
  };

  static JSONObject create(long at, JSONArray priorities) throws JSONException {
    return new JSONObject()
        .put("schema", "dd-pocket-guided-home-v1")
        .put("id", UUID.randomUUID().toString())
        .put("created_ms", at)
        .put("site", "Home")
        .put("stage", 0)
        .put("state", "waiting")
        .put("segments", new JSONArray())
        .put("priorities", priorities)
        .put("decisions", new JSONObject())
        .put("events", new JSONArray());
  }

  static boolean terminal(JSONObject t) {
    return "complete".equals(t.optString("state")) || "aborted".equals(t.optString("state"));
  }

  static JSONObject segment(JSONObject t) throws JSONException {
    JSONArray a = t.getJSONArray("segments");
    return a.length() == 0 ? null : a.getJSONObject(a.length() - 1);
  }

  static long remaining(JSONObject t, long elapsed) throws JSONException {
    int stage = t.getInt("stage");
    if (stage >= SECONDS.length) return 0;
    long used = 0;
    JSONArray a = t.getJSONArray("segments");
    for (int i = 0; i < a.length(); i++) {
      JSONObject s = a.getJSONObject(i);
      if (s.getInt("stage") == stage && !s.optBoolean("repeat_required"))
        used +=
            s.has("end_ms")
                ? s.getLong("active_ms")
                : Math.max(
                    0, Math.min(s.getLong("planned_ms"), elapsed - s.getLong("start_elapsed")));
    }
    return Math.max(0, SECONDS[stage] * 1000L - used);
  }

  static JSONObject confirm(JSONObject t, long wall, long elapsed, long boot) throws JSONException {
    String state = t.getString("state");
    if (!state.equals("waiting") && !state.equals("paused"))
      throw new JSONException("This step is already running or closed.");
    long length = remaining(t, elapsed);
    if (length <= 0) throw new JSONException("This step has no remaining time.");
    JSONObject s =
        new JSONObject()
            .put("owner", UUID.randomUUID().toString())
            .put("stage", t.getInt("stage"))
            .put("start_ms", wall)
            .put("start_elapsed", elapsed)
            .put("boot", boot)
            .put("planned_ms", length)
            .put("confirmed", true);
    t.getJSONArray("segments").put(s);
    t.put("state", "running");
    return s;
  }

  static void end(JSONObject t, String reason, long wall, long elapsed, boolean completed)
      throws JSONException {
    if (!"running".equals(t.getString("state"))) return;
    JSONObject s = segment(t);
    long active =
        Math.min(s.getLong("planned_ms"), Math.max(0, elapsed - s.getLong("start_elapsed")));
    boolean full = completed && active == s.getLong("planned_ms");
    s.put("active_ms", active).put("end_ms", wall).put("outcome", reason);
    if (full) {
      int next = t.getInt("stage") + 1;
      t.put("stage", next).put("state", next == NAMES.length ? "complete" : "waiting");
    } else {
      // If interruption hit at the deadline, only a confirmed completion can advance.
      if (active == s.getLong("planned_ms")) s.put("repeat_required", true);
      t.put("state", "paused");
    }
  }

  static void abort(JSONObject t, long wall) throws JSONException {
    if (terminal(t)) return;
    if ("running".equals(t.optString("state")))
      throw new JSONException("Save the running segment first.");
    t.put("state", "aborted").put("aborted_ms", wall);
  }

  static void event(JSONObject t, String text, long at) throws JSONException {
    t.getJSONArray("events")
        .put(new JSONObject().put("at_ms", at).put("stage", t.optInt("stage")).put("detail", text));
  }

  static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences(PREF, 0);
  }

  static JSONObject get(Context c) throws JSONException {
    return get(c, prefs(c).getString("current", ""));
  }

  static JSONObject get(Context c, String id) throws JSONException {
    String raw = prefs(c).getString("trial/" + id, "");
    return raw.isEmpty() ? null : new JSONObject(raw);
  }

  // All mutations run on the Android main looper, across both the Activity and field service.
  static void save(Context c, JSONObject t) throws JSONException {
    String id = t.getString("id");
    if (!prefs(c).edit().putString("current", id).putString("trial/" + id, t.toString()).commit())
      throw new JSONException("Device storage could not save the experiment.");
  }

  static void updateSaved(Context c, JSONObject t) throws JSONException {
    String id = t.getString("id");
    if (!prefs(c).contains("trial/" + id)
        || !prefs(c).edit().putString("trial/" + id, t.toString()).commit())
      throw new JSONException("Could not update the saved test.");
  }

  static List<JSONObject> history(Context c) throws JSONException {
    List<JSONObject> out = new ArrayList<>();
    for (Map.Entry<String, ?> e : prefs(c).getAll().entrySet())
      if (e.getKey().startsWith("trial/")) out.add(new JSONObject((String) e.getValue()));
    out.sort((a, b) -> Long.compare(b.optLong("created_ms"), a.optLong("created_ms")));
    return out;
  }

  static JSONArray priorities(String text) throws JSONException {
    LinkedHashSet<String> set = new LinkedHashSet<>();
    for (String part : text.trim().split("[,;\\s]+")) {
      if (part.isEmpty()) continue;
      set.add(AssetRegistry.address("ble", part));
      if (set.size() > 32) throw new JSONException("Choose up to 32 exact addresses.");
    }
    return new JSONArray(set);
  }
}
