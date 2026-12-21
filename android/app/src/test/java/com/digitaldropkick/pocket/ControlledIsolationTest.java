package com.digitaldropkick.pocket;

import static org.junit.Assert.*;

import org.json.*;
import org.junit.Test;

import java.util.*;

/** Synthetic timestamps, radio aliases and operator choices only. */
public class ControlledIsolationTest {
    private static final long T = 100000, AWAY = T + 120000, BACK = T + 180000, END = T + 240000;

    private JSONObject start(boolean timed) throws JSONException {
        return IsolationTimeline.start(
                "trial",
                "first",
                T,
                5000,
                2,
                new JSONArray().put("Headphones"),
                new JSONArray().put("fixed"),
                new JSONObject().put("0", "target"),
                timed);
    }

    private JSONObject manual() throws JSONException {
        JSONObject r = IsolationTimeline.manual(start(false), "phase", AWAY);
        r = IsolationTimeline.manual(r, "phase", BACK);
        return IsolationTimeline.manual(r, "phase", END);
    }

    private Isolation.Series samples(long start, double before, double away, double back) {
        Isolation.Series s = new Isolation.Series();
        for (int n = 0; n < 24; n++)
            s.add(start + n * 10000, n < 12 ? before : n < 18 ? away : back);
        s.add(start + 240000, -1); // outside all half-open phases
        return s;
    }

    private Map<String, Isolation.Series> data(long start) {
        Map<String, Isolation.Series> rows = new HashMap<>();
        rows.put("target", samples(start, -50, -65, -51));
        rows.put("fixed", samples(start, -70, -70, -71));
        return rows;
    }

    private IsolationTrials.Trial trial(JSONObject r, Map<String, Isolation.Series> data)
            throws JSONException {
        return IsolationTrials.assess(r, data).get(0);
    }

    @Test
    public void promptIsAnUnconfirmedPlanAndCatchupHasNoFalseCue() throws Exception {
        JSONObject first = start(true);
        assertSame(first, IsolationTimeline.due(first, AWAY - 1, true));
        JSONObject cue = IsolationTimeline.due(first, AWAY + 55, true);
        assertEquals(1, first.getJSONArray("marks").length());
        JSONObject away = IsolationTimeline.last(cue);
        assertEquals(AWAY, away.getLong("at"));
        assertEquals(AWAY, away.getLong("planned_at"));
        assertEquals(AWAY + 55, away.getLong("cue_at"));
        assertFalse(IsolationTimeline.confirmed(away));
        assertEquals(BACK, IsolationTimeline.next(cue));
        JSONObject ended = IsolationTimeline.due(cue, END + 9000, false);
        assertEquals(END, ended.getLong("ended"));
        JSONArray marks = ended.getJSONArray("marks");
        assertEquals(4, marks.length());
        assertEquals(BACK, marks.getJSONObject(2).getLong("at"));
        assertFalse(marks.getJSONObject(2).has("cue_at"));
        assertEquals(END + 9000, marks.getJSONObject(2).getLong("recorded_at"));
        assertSame(ended, IsolationTimeline.due(ended, END + 10000, true));
        assertThrows(
                IllegalArgumentException.class,
                () -> IsolationTimeline.manual(ended, "receiver", END + 1));
        assertThrows(
                IllegalArgumentException.class,
                () -> IsolationTimeline.manual(first, "phase", AWAY));
        assertFalse(
                IsolationTimeline.last(IsolationTimeline.due(first, AWAY + 3001, true))
                        .has("cue_at"));
    }

    @Test
    public void actualTimesOnlyByReviewAndUndoRestoresPlan() throws Exception {
        JSONObject raw = IsolationTimeline.due(start(true), END, false);
        String original = raw.getJSONArray("marks").toString();
        JSONObject once = IsolationTimeline.edit(raw, 1, "correct", AWAY + 250, END + 5);
        assertEquals(IsolationTrials.Result.INCOMPLETE, trial(once, data(T)).result);
        JSONObject twice = IsolationTimeline.edit(once, 2, "correct", BACK, END + 6);
        assertEquals(IsolationTrials.Result.CONSISTENT, trial(twice, data(T)).result);
        JSONObject missed = IsolationTimeline.edit(twice, 1, "missed", 0, END + 7);
        assertEquals(IsolationTrials.Result.INCOMPLETE, trial(missed, data(T)).result);
        JSONObject restored = IsolationTimeline.edit(missed, 1, "undo", 0, END + 8);
        JSONObject saved = new JSONObject(restored.toString());
        assertEquals(4, saved.getJSONArray("edits").length());
        assertEquals("operator", saved.getJSONArray("edits").getJSONObject(2).getString("basis"));
        assertEquals(
                "planned", IsolationTimeline.phases(saved).getJSONObject(1).getString("basis"));
        assertEquals(original, saved.getJSONArray("marks").toString());
        assertTrue(Isolation.report(data(T), saved, END + 500).contains("Provisional window"));
        assertEquals(0, raw.getJSONArray("edits").length());
        assertEquals(END, saved.getLong("ended"));
        assertEquals("first", saved.getString("session"));
    }

    @Test
    public void crossedFutureAndUnsealedEditsAreRejected() throws Exception {
        JSONObject r = manual();
        for (int index : new int[] {0, 3})
            assertThrows(
                    IllegalArgumentException.class,
                    () -> IsolationTimeline.edit(r, index, "missed", 0, END));
        for (long at : new long[] {T, BACK, END + 1})
            assertThrows(
                    IllegalArgumentException.class,
                    () -> IsolationTimeline.edit(r, 1, "correct", at, END));
        assertThrows(
                IllegalArgumentException.class,
                () -> IsolationTimeline.edit(r, 1, "replace", 0, END));
        JSONObject pending = IsolationTimeline.manual(start(false), "phase", AWAY);
        assertThrows(
                IllegalArgumentException.class,
                () -> IsolationTimeline.edit(pending, 1, "missed", 0, END));
        assertThrows(
                IllegalArgumentException.class,
                () -> IsolationTimeline.manual(pending, "receiver", AWAY));
    }

    @Test
    public void receiverAnnotationsDoNotSplitPhasesOrResetTimer() throws Exception {
        JSONObject r = IsolationTimeline.manual(start(false), "receiver", T + 80000);
        assertEquals(AWAY, IsolationTimeline.next(r));
        r = IsolationTimeline.manual(r, "phase", AWAY + 500);
        assertEquals(AWAY, IsolationTimeline.last(r).getLong("planned_at"));
        assertEquals(BACK + 500, IsolationTimeline.next(r));
        r = IsolationTimeline.manual(r, "phase", BACK + 500);
        JSONObject finished = IsolationTimeline.manual(r, "end", END);
        assertEquals(5, finished.getJSONArray("marks").length());
        JSONArray effective = IsolationTimeline.phases(finished);
        assertEquals(4, effective.length());
        assertEquals(2, effective.getJSONObject(1).getInt("index"));
        assertTrue(IsolationTimeline.moved(finished));
        assertTrue(trial(finished, data(T)).reason.contains("stationary"));
        assertThrows(
                IllegalArgumentException.class,
                () -> IsolationTimeline.edit(finished, 1, "missed", 0, END));
        String report = Isolation.report(data(T), finished, END + 1);
        assertTrue(report.contains("Receiver moved"));
        assertTrue(report.contains("n=13"));
    }

    @Test
    public void oldManualReceiptsRetainTheirRawIndicesAndOperatorMeaning() throws Exception {
        JSONObject old = manual();
        old.remove("timed");
        old.remove("targets");
        old.remove("edits");
        old.remove("started_elapsed");
        for (int i = 0; i < 4; i++) {
            JSONObject m = old.getJSONArray("marks").getJSONObject(i);
            for (String key : List.of("basis", "kind", "recorded_at", "planned_at")) m.remove(key);
        }
        assertTrue(IsolationTimeline.reliableClock(old, END, 0, -1));
        assertTrue(IsolationTimeline.confirmed(IsolationTimeline.phases(old).getJSONObject(1)));
        JSONObject corrected = IsolationTimeline.edit(old, 1, "correct", AWAY - 1000, END);
        assertEquals(
                AWAY - 1000, IsolationTimeline.phases(corrected).getJSONObject(1).getLong("at"));
        assertEquals(AWAY, old.getJSONArray("marks").getJSONObject(1).getLong("at"));
        assertEquals(IsolationTrials.Result.INCOMPLETE, trial(corrected, data(T)).result);
        assertTrue(IsolationTimeline.receiver(new JSONObject().put("label", "Receiver moved")));
        old.getJSONArray("marks").getJSONObject(3).remove("end");
        assertTrue(IsolationTimeline.phases(old).getJSONObject(3).getBoolean("end"));
        assertThrows(
                IllegalArgumentException.class,
                () -> IsolationTimeline.edit(old, 3, "correct", END - 5, END));
    }

    @Test
    public void clockJumpRebootAndExpiredRecordingAreNotMoves() throws Exception {
        JSONObject r = start(true);
        assertTrue(IsolationTimeline.reliableClock(r, T + 10000, 15000, 2));
        assertFalse(IsolationTimeline.reliableClock(r, T + 10000, 15000, 3));
        assertFalse(IsolationTimeline.reliableClock(r, T + 20000, 15000, 2));
        assertFalse(IsolationTimeline.reliableClock(r, T - 10000, 0, 2));
        JSONObject stopped = IsolationTimeline.interrupt(r, BACK, AWAY - 1, "recording closed");
        assertEquals(AWAY - 1, stopped.getLong("ended"));
        assertEquals(2, stopped.getJSONArray("marks").length());
        assertEquals("interrupted", IsolationTimeline.last(stopped).getString("basis"));
        JSONObject reversed = IsolationTimeline.interrupt(r, T - 7000, END, "clock");
        assertTrue(reversed.has("interrupted"));
        assertEquals(T + 1, reversed.getLong("ended"));
        assertEquals(IsolationTrials.Result.INCOMPLETE, trial(reversed, data(T)).result);
    }

    @Test
    public void overlaysRespectMeasurementBoundariesAndInternalCoverageGaps() throws Exception {
        Map<String, Isolation.Series> rows = data(T);
        IsolationTrials.Trial t = trial(manual(), rows);
        assertEquals(IsolationTrials.Result.CONSISTENT, t.result);
        Isolation.Window[] target = t.overlay.get("target");
        assertEquals(12, target[0].count);
        assertEquals(6, target[1].count);
        assertEquals(6, target[2].count);
        assertEquals(-51, target[2].median, 0);
        assertEquals(10000, target[2].lag);
        assertEquals(-70, t.overlay.get("fixed")[1].median, 0);
        rows.get("target").points.subMap(T + 10000, true, T + 100000, false).clear();
        t = trial(manual(), rows);
        Isolation.Window sparse = t.overlay.get("target")[0];
        assertEquals(3, sparse.bins);
        assertFalse(sparse.stale);
        assertEquals(100000, sparse.maxGap);
        assertEquals(IsolationTrials.Result.INCOMPLETE, t.result);
        rows.get("target").points.subMap(AWAY, true, BACK, false).clear();
        assertEquals(0, trial(manual(), rows).overlay.get("target")[1].count);
        assertTrue(Double.isNaN(trial(manual(), rows).overlay.get("target")[1].median));
    }

    @Test
    public void missingStaleAndShiftingReferencesVetoAgreement() throws Exception {
        JSONObject r = manual();
        Map<String, Isolation.Series> rows = data(T);
        rows.get("fixed").points.subMap(AWAY + 10000, true, BACK, false).clear();
        assertTrue(trial(r, rows).overlay.get("fixed")[1].stale);
        assertEquals(IsolationTrials.Result.INCOMPLETE, trial(r, rows).result);
        rows.remove("fixed");
        assertEquals(IsolationTrials.Result.INCOMPLETE, trial(r, rows).result);
        rows.put("fixed", samples(T, -70, -76, -71));
        assertTrue(trial(r, rows).reason.contains("shifted"));
        r.getJSONArray("references").put("other").put("steady").put("other");
        rows.put("other", samples(T, -80, -70, -81));
        rows.put("steady", samples(T, -75, -74, -76));
        assertTrue(Isolation.report(rows, r, END).contains("Simultaneous reference changes · 2/3"));
        r.put("references", new JSONArray());
        assertTrue(trial(r, rows).reason.contains("confirmed fixed"));
    }

    @Test
    public void nextItemUsesItsOwnImmediatelyPrecedingWindow() throws Exception {
        JSONObject r =
                IsolationTimeline.start(
                        "dual",
                        "multi",
                        T,
                        5000,
                        2,
                        new JSONArray().put("Headphones").put("Tablet"),
                        new JSONArray().put("fixed"),
                        new JSONObject().put("0", "target").put("1", "second"),
                        false);
        for (long t = AWAY; t <= END + 120000; t += 60000)
            r = IsolationTimeline.manual(r, "phase", t);
        Map<String, Isolation.Series> rows = data(T);
        Isolation.Series second = new Isolation.Series();
        rows.put("second", second);
        rows.get("fixed").points.remove(END);
        for (long t = T; t < END + 120000; t += 10000) {
            second.add(t, t < BACK ? -82 : t < END ? -50 : t < END + 60000 ? -65 : -52);
            if (t >= END) rows.get("fixed").add(t, -70);
        }
        List<IsolationTrials.Trial> result = IsolationTrials.assess(r, rows);
        assertEquals(IsolationTrials.Result.CONSISTENT, result.get(0).result);
        assertEquals(IsolationTrials.Result.CONSISTENT, result.get(1).result);
        assertEquals(-50, result.get(1).overlay.get("second")[0].median, 0);
        r = IsolationTimeline.edit(r, 3, "missed", 0, END + 120001);
        result = IsolationTrials.assess(r, rows);
        assertEquals(IsolationTrials.Result.INCOMPLETE, result.get(0).result);
        assertEquals(IsolationTrials.Result.INCOMPLETE, result.get(1).result);
    }

    private IsolationTrials.Trial previous(String sid, long start, String address, boolean follows)
            throws Exception {
        JSONObject r =
                IsolationTimeline.start(
                        "other",
                        sid,
                        start,
                        5000,
                        2,
                        new JSONArray().put("headphones"),
                        new JSONArray().put("fixed"),
                        new JSONObject().put("0", address),
                        false);
        r = IsolationTimeline.manual(r, "phase", start + 120000);
        r = IsolationTimeline.manual(r, "phase", start + 180000);
        r = IsolationTimeline.manual(r, "phase", start + 240000);
        Map<String, Isolation.Series> rows = data(start);
        rows.put(address, samples(start, -50, follows ? -65 : -51, -51));
        return trial(r, rows);
    }

    @Test
    public void agreementRequiresExactItemAndNonOverlappingDistinctSessions() throws Exception {
        IsolationTrials.Trial current = trial(manual(), data(T));
        IsolationTrials.Trial same = previous("first", END, "target", true);
        IsolationTrials.Trial overlap = previous("second", END - 1, "target", true);
        IsolationTrials.Trial otherAddress = previous("second", END, "alternate", true);
        assertTrue(
                IsolationTrials.next(current, List.of(same, overlap, otherAddress))
                        .startsWith("Repeat"));
        IsolationTrials.Trial repeat = previous("second", END, "target", true);
        assertTrue(IsolationTrials.next(current, List.of(repeat)).contains("trials agree"));
        IsolationTrials.Trial conflict = previous("third", END + 240000, "target", false);
        assertEquals(IsolationTrials.Result.DIVERGENT, conflict.result);
        assertTrue(IsolationTrials.next(current, List.of(repeat, conflict)).contains("disagree"));
        String queue =
                IsolationTrials.queue(List.of(current, repeat, conflict, otherAddress), List.of());
        assertTrue(queue.indexOf(conflict.reason) < queue.indexOf("Repeat this exact"));
        assertFalse(queue.contains("\n4."));
        assertTrue(queue.contains("No identity or baseline changes"));
    }

    @Test public void delayedMeasurementsStayInPhaseWhileClockAndMotionRequireReview() throws Exception {
        Map<String,Isolation.Series> lines=data(T);
        Isolation.Series target=lines.get("target");
        target.delivery(AWAY-300,new JSONObject().put("callback_ms",AWAY+100));
        assertEquals(1,new Isolation.Window(target,T,AWAY).late);
        assertEquals(0,new Isolation.Window(target,AWAY,BACK).late);
        assertEquals(IsolationTrials.Result.CONSISTENT,trial(manual(),lines).result);
        JSONObject hint=new JSONObject().put("version",1).put("from_elapsed_ms",1000)
                .put("through_elapsed_ms",31000).put("tilt","changed");
        target.context(new JSONObject().put("state","sweep_health").put("at",AWAY+1000)
                .put("elapsed_ms",31000).put("receiver_context",hint));
        assertEquals(IsolationTrials.Result.INCOMPLETE,trial(manual(),lines).result);
        lines=data(T);
        lines.get("fixed").delivery(AWAY,new JSONObject().put("wall_change_ms",-5500));
        assertEquals(IsolationTrials.Result.INCOMPLETE,trial(manual(),lines).result);
    }
}
