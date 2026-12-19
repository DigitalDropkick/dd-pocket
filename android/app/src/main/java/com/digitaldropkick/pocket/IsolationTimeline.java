package com.digitaldropkick.pocket;

import org.json.*;

/** Immutable source marks. Corrections affect a derived view and never alter a radio row. */
final class IsolationTimeline {
    static final long CUE_GRACE = 3000;

    static JSONObject start(
            String id,
            String sid,
            long now,
            long elapsed,
            int boot,
            JSONArray items,
            JSONArray refs,
            JSONObject targets,
            boolean timed)
            throws JSONException {
        JSONObject test =
                new JSONObject()
                        .put("id", id)
                        .put("session", sid)
                        .put("items", items)
                        .put("references", refs)
                        .put("targets", targets)
                        .put("timed", timed)
                        .put("started", now)
                        .put("started_elapsed", elapsed)
                        .put("boot", boot)
                        .put("marks", new JSONArray())
                        .put("edits", new JSONArray());
        add(test, "phase", 0, now, now, now, "operator");
        return test;
    }

    static boolean receiver(JSONObject mark) {
        return "receiver".equals(mark.optString("kind"))
                || !mark.has("kind") && "Receiver moved".equals(mark.optString("label"));
    }

    private static boolean terminal(JSONObject test, JSONObject mark) {
        return mark.optBoolean("end")
                || test.has("ended") && mark.optLong("at") == test.optLong("ended");
    }

    static boolean reliableClock(JSONObject test, long now, long elapsed, int boot) {
        if (!test.has("started_elapsed")) return !test.optBoolean("timed");
        long delta = elapsed - test.optLong("started_elapsed");
        return delta >= 0
                && test.optInt("boot") == boot
                && Math.abs(now - test.optLong("started") - delta) <= 2000;
    }

    static long next(JSONObject test) {
        int step = test.optInt("step");
        if (test.optBoolean("timed")) return test.optLong("started") + 120000 + 60000L * step;
        JSONArray marks = test.optJSONArray("marks");
        for (int i = marks.length() - 1; i >= 0; i--) {
            JSONObject m = marks.optJSONObject(i);
            if (!receiver(m)) return m.optLong("at") + Isolation.interval(step);
        }
        throw new IllegalArgumentException("Baseline missing");
    }

    static JSONObject last(JSONObject test) {
        JSONArray marks = test.optJSONArray("marks");
        return marks.optJSONObject(marks.length() - 1);
    }

    private static void add(
            JSONObject test,
            String kind,
            int step,
            long at,
            long planned,
            long recorded,
            String basis)
            throws JSONException {
        if (test.has("ended") || last(test) != null && at <= last(test).getLong("at"))
            throw new IllegalArgumentException("Markers must be in time order");
        boolean end = kind.equals("end");
        String label =
                end
                        ? "End"
                        : kind.equals("receiver")
                                ? "Receiver moved"
                                : Isolation.phase(step, test.getJSONArray("items"));
        JSONObject m =
                new JSONObject()
                        .put("at", at)
                        .put("end", end)
                        .put("step", step)
                        .put("kind", kind)
                        .put("label", label)
                        .put("basis", basis)
                        .put("recorded_at", recorded);
        if (planned > 0) m.put("planned_at", planned);
        test.getJSONArray("marks").put(m);
        test.put("step", step);
        if (end) test.put("ended", at);
    }

    static JSONObject manual(JSONObject test, String kind, long now) throws JSONException {
        if (!"phase".equals(kind) && !"receiver".equals(kind) && !"end".equals(kind))
            throw new IllegalArgumentException("Unknown marker");
        if (test.optBoolean("timed") && "phase".equals(kind))
            throw new IllegalArgumentException("Use timed prompts");
        JSONObject result = new JSONObject(test.toString());
        int step = test.getInt("step");
        if (kind.equals("phase")) {
            step++;
            if (step > test.getJSONArray("items").length() * 2) kind = "end";
        }
        add(result, kind, step, now, kind.equals("receiver") ? 0 : next(test), now, "operator");
        return result;
    }

    static JSONObject interrupt(JSONObject test, long now, long deadline, String reason)
            throws JSONException {
        JSONObject result = new JSONObject(test.toString());
        // A clock reversal has no trustworthy interval after the last mark.
        long end = Math.max(last(test).getLong("at") + 1, Math.min(now, deadline));
        add(result, "end", test.getInt("step"), end, 0, now, "interrupted");
        result.put("interrupted", reason);
        return result;
    }

    /** Backfill any unattended boundaries as plans only. No move is inferred from a clock. */
    static JSONObject due(JSONObject test, long now, boolean prompted) throws JSONException {
        if (!test.optBoolean("timed") || test.has("ended") || now < next(test)) return test;
        JSONObject result = new JSONObject(test.toString());
        while (!result.has("ended") && next(result) <= now) {
            long planned = next(result);
            int step = result.getInt("step") + 1;
            boolean end = step > result.getJSONArray("items").length() * 2;
            add(result, end ? "end" : "phase", step, planned, planned, now, "planned");
            if (prompted && now - planned <= CUE_GRACE) last(result).put("cue_at", now);
        }
        return result;
    }

    // Results retain raw indices despite separate receiver markers and later corrections.
    static JSONArray phases(JSONObject test) throws JSONException {
        JSONArray raw = test.getJSONArray("marks"), edits = test.optJSONArray("edits");
        JSONArray result = new JSONArray();
        long previous = Long.MIN_VALUE;
        for (int i = 0; i < raw.length(); i++) {
            JSONObject marker = raw.getJSONObject(i);
            if (receiver(marker)) continue;
            JSONObject m = new JSONObject(marker.toString()).put("index", i);
            if (terminal(test, marker)) m.put("end", true);
            for (int n = edits == null ? -1 : edits.length() - 1; n >= 0; n--) {
                JSONObject edit = edits.getJSONObject(n);
                if (edit.getInt("index") != i) continue;
                String action = edit.getString("action");
                if ("correct".equals(action)) {
                    m.put("at", edit.getLong("actual_at")).put("basis", "corrected");
                } else if ("missed".equals(action)) m.put("basis", "missed");
                break;
            }
            if (m.getLong("at") <= previous)
                throw new IllegalArgumentException("Crossed phase boundaries");
            previous = m.getLong("at");
            result.put(m);
        }
        return result;
    }

    static JSONObject edit(JSONObject test, int index, String action, long actual, long now)
            throws JSONException {
        if (!test.has("ended")) throw new IllegalArgumentException("Finish the test before review");
        JSONObject original = test.getJSONArray("marks").getJSONObject(index);
        if (index == 0 || receiver(original) || terminal(test, original))
            throw new IllegalArgumentException("Select an item step");
        JSONObject result = new JSONObject(test.toString());
        JSONArray edits = result.optJSONArray("edits");
        if (edits == null) result.put("edits", edits = new JSONArray());
        JSONObject edit =
                new JSONObject()
                        .put("index", index)
                        .put("action", action)
                        .put("at", now)
                        .put("basis", "operator");
        if ("correct".equals(action)) {
            if (actual <= test.getLong("started") || actual > now)
                throw new IllegalArgumentException("Outside measured time");
            edit.put("actual_at", actual);
        } else if (!"missed".equals(action) && !"undo".equals(action))
            throw new IllegalArgumentException("Unknown review");
        edits.put(edit);
        phases(result); // Reject an edit that reverses adjacent phases.
        return result;
    }

    static boolean moved(JSONObject test) {
        JSONArray raw = test.optJSONArray("marks");
        for (int i = 0; raw != null && i < raw.length(); i++)
            if (receiver(raw.optJSONObject(i))) return true;
        return false;
    }

    static boolean confirmed(JSONObject m) {
        return !m.optBoolean("end")
                && switch (m.optString("basis", "operator")) {
                    case "operator", "corrected" -> true;
                    default -> false;
                };
    }

    static String basis(JSONObject mark) {
        return switch (mark.optString("basis", "operator")) {
            case "planned" ->
                    mark.optBoolean("end")
                            ? "planned end"
                            : mark.has("cue_at")
                                    ? "cue requested · movement unconfirmed"
                                    : "cue missed · movement unconfirmed";
            case "corrected" -> "operator correction";
            case "missed" -> "missed step · exclude";
            case "interrupted" -> "recording or clock interrupted";
            default -> "operator mark";
        };
    }
}
