package com.digitaldropkick.pocket;

import org.json.*;

import java.util.*;

/** A trial concerns one operator-selected radio. Never look for replacement addresses. */
final class IsolationTrials {
    enum Result {
        INCOMPLETE,
        CONSISTENT,
        DIVERGENT
    }

    static final class Trial {
        final String item, session, address;
        final long start, end;
        final Map<String, Isolation.Window[]> overlay = new LinkedHashMap<>();
        final Result result;
        final String reason;

        Trial(JSONObject test, int itemIndex, Map<String, Isolation.Series> series)
                throws JSONException {
            item = test.getJSONArray("items").getString(itemIndex);
            session = test.getString("session");
            address = target(test, itemIndex);
            start = test.getLong("started");
            end = test.optLong("ended");
            String problem = "";
            JSONArray phases = IsolationTimeline.phases(test);
            int first = itemIndex * 2;
            if (address.isEmpty()) problem = "Choose a known target in a new trial";
            else if (!test.has("ended") || phases.length() <= first + 3)
                problem = "Complete the return phase";
            else {
                long[] times = new long[4];
                for (int i = 0; i < times.length; i++) {
                    JSONObject mark = phases.getJSONObject(first + i);
                    times[i] = mark.getLong("at");
                    if (!mark.optBoolean("end") && !IsolationTimeline.confirmed(mark))
                        problem = "Check missed steps or confirm actual item times";
                }
                JSONArray refs = test.optJSONArray("references");
                add(address, series, times);
                for (int i = 0; refs != null && i < refs.length(); i++) {
                    String a = refs.getString(i);
                    if (!a.equals(address)) add(a, series, times);
                }
                if (problem.isEmpty()) {
                    if (test.has("interrupted"))
                        problem = "Repeat after the recording or clock interruption";
                    else if (IsolationTimeline.moved(test))
                        problem = "Repeat with the receiver stationary";
                    else if (overlay.size() < 2)
                        problem = "Choose a confirmed fixed reference in a new trial";
                    else problem = coverageProblem();
                }
            }
            if (!problem.isEmpty()) {
                result = Result.INCOMPLETE;
                reason = problem;
                return;
            }
            Isolation.Window[] x = overlay.get(address);
            boolean follows =
                    x[0].median - x[1].median >= 6
                            && x[2].median - x[1].median >= 6
                            && Math.abs(x[2].median - x[0].median) < 6;
            result = follows ? Result.CONSISTENT : Result.DIVERGENT;
            reason =
                    follows
                            ? "Fall and recovery with stable references"
                            : "No consistent fall and recovery · check the selected address";
        }

        private void add(String address, Map<String, Isolation.Series> series, long[] times) {
            Isolation.Window[] stats = new Isolation.Window[3];
            for (int i = 0; i < stats.length; i++)
                stats[i] = new Isolation.Window(series.get(address), times[i], times[i + 1]);
            overlay.put(address, stats);
        }

        private String coverageProblem() {
            for (Map.Entry<String, Isolation.Window[]> entry : overlay.entrySet()) {
                Isolation.Window[] row = entry.getValue();
                for (Isolation.Window w : row) {
                    if (w.clockChange) return "Repeat after the recorder clock change";
                    if (w.movement) return "Receiver variation or tilt overlapped a phase. Repeat with a fixed receiver";
                    if (!w.supported) return "Repeat with fresh readings throughout each phase";
                }
                if (!entry.getKey().equals(address)
                        && (Math.abs(row[1].median - row[0].median) >= 6
                                || Math.abs(row[2].median - row[0].median) >= 6))
                    return "Reference shifted · check the receiver and confirm references";
            }
            return "";
        }
    }

    static String target(JSONObject test, int itemIndex) {
        JSONObject targets = test.optJSONObject("targets");
        return targets == null ? "" : targets.optString(Integer.toString(itemIndex), "");
    }

    static List<Trial> assess(JSONObject test, Map<String, Isolation.Series> series)
            throws JSONException {
        List<Trial> trials = new ArrayList<>();
        JSONArray items = test.optJSONArray("items");
        for (int i = 0; items != null && i < items.length(); i++)
            trials.add(new Trial(test, i, series));
        return trials;
    }

    static boolean sameItem(JSONObject prior, int index, Trial current) {
        return !current.address.isEmpty()
                && current.address.equals(target(prior, index))
                && current.item.equalsIgnoreCase(prior.optJSONArray("items").optString(index));
    }

    static boolean independent(Trial current, Trial prior) {
        return !current.address.isEmpty()
                && current.address.equals(prior.address)
                && current.item.equalsIgnoreCase(prior.item)
                && !current.session.equals(prior.session)
                && (current.end <= prior.start || prior.end <= current.start);
    }

    static String next(Trial current, List<Trial> previous) {
        if (current.result != Result.CONSISTENT) return current.reason;
        boolean repeated = false;
        for (Trial previousTrial : previous) {
            if (!independent(current, previousTrial)) continue;
            if (previousTrial.result == Result.DIVERGENT)
                return "Trials disagree · leave unassigned and repeat";
            if (previousTrial.result == Result.CONSISTENT) repeated = true;
        }
        return repeated
                ? "Independent trials agree · review exact equipment evidence manually"
                : "Repeat this exact target in another recording before review";
    }

    static String queue(List<Trial> current, List<Trial> previous) {
        List<Trial> order = new ArrayList<>(current);
        order.sort(
                Comparator.comparingInt(
                        t ->
                                switch (t.result) {
                                    case DIVERGENT -> 0;
                                    case INCOMPLETE -> 1;
                                    case CONSISTENT -> 2;
                                }));
        StringBuilder text = new StringBuilder("Next checks · exact selections only");
        for (int i = 0; i < Math.min(order.size(), 3); i++) {
            Trial t = order.get(i);
            text.append("\n")
                    .append(i + 1)
                    .append(". ")
                    .append(t.item)
                    .append(" · ")
                    .append(next(t, previous));
        }
        return text.append(
                        "\n"
                            + "No identity or baseline changes. Signal agreement alone cannot"
                            + " verify equipment.")
                .toString();
    }
}
