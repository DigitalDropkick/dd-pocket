package com.digitaldropkick.pocket;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.view.View;
import android.widget.*;

import org.json.*;

import java.util.*;

/** Status and controls for the existing Android recorder services. IDs come from local receipts. */
final class RecordingPanel {
    static final class Run {
        final String id, source, outcome;
        final boolean receiver;
        final long expires, last;
        int duration;
        long ended;
        String saved;
        final String health;

        Run(
                String id,
                String source,
                String outcome,
                boolean receiver,
                long expires,
                long last,
                String health) {
            this.id = id;
            this.source = source;
            this.outcome = outcome;
            this.receiver = receiver;
            this.expires = expires;
            this.last = last;
            this.health = health;
        }
    }

    static final class Status {
        final List<Run> active = new ArrayList<>(), finished = new ArrayList<>();
        String nativeState = "";
    }

    static Status read(SQLiteDatabase db, JSONObject health, long now) throws JSONException {
        Status status = new Status();
        String union =
                "SELECT id,sources,state,started,duration,ended,NULL AS body FROM field_run WHERE"
                    + " ended %s UNION ALL SELECT id,'LoRa / GPS','',started,0,ended,body FROM"
                    + " receiver_run WHERE ended %s ";
        for (boolean open : new boolean[] {true, false}) {
            String term = open ? "IS NULL" : "IS NOT NULL";
            String query =
                    String.format(Locale.ROOT, union, term, term)
                            + (open ? " ORDER BY started DESC" : " ORDER BY ended DESC,id LIMIT 6");
            try (Cursor c = db.rawQuery(query, null)) {
                while (c.moveToNext()) {
                    String id = c.getString(0), source = c.getString(1), outcome = c.getString(2);
                    long start = c.getLong(3), length = c.getLong(4), sample = 0;
                    boolean receiver = !c.isNull(6);
                    String condition = "";
                    if (receiver) {
                        JSONObject body = new JSONObject(c.getString(6));
                        boolean radio = body.optBoolean("radio", true),
                                gps = body.optInt("gps") == 1;
                        source =
                                radio
                                        ? (gps ? "LoRa USB + GPS" : "LoRa USB · GPS off")
                                        : "Receiver GPS";
                        length = body.optLong("seconds");
                        outcome = body.optString("state", "unavailable");
                        condition =
                                RfEvidence.recent(RfEvidence.ms(body, "heartbeat"), now, 30000)
                                        ? ReportModel.human(outcome)
                                        : "heartbeat unverified";
                    } else {
                        JSONObject h = health.optJSONObject(source);
                        if (h != null && id.equals(h.optString("session"))) {
                            sample = h.optLong("last_sample");
                            condition =
                                    RfEvidence.recent(h.optLong("at"), now, 15000)
                                            ? h.optString("state")
                                            : "heartbeat unverified";
                        } else condition = "awaiting recorder receipt";
                    }
                    // Health callbacks can precede a successful journal commit.
                    String sql = receiver
                            ? "SELECT max(t) FROM session_event WHERE sid=? AND kind IN ('packet','fix')"
                            : "SELECT max(t) FROM observation WHERE sid=? AND category IN "+ObservationWindow.MEASURED;
                    try (Cursor saved = db.rawQuery(sql,new String[]{id})) {
                        sample = saved.moveToFirst() ? saved.getLong(0) : 0;
                    }
                    List<Run> dest = open ? status.active : status.finished;
                    dest
                            .add(
                                    new Run(
                                            id,
                                            source,
                                            outcome,
                                            receiver,
                                            start + length * 1000L,
                                            sample,
                                            condition));
                    Run run=dest.get(dest.size()-1);
                    run.duration=(int)length;
                    run.ended=c.getLong(5);
                    run.saved=stamp(sample);
                    if(receiver && source.equals("LoRa USB + GPS")){
                        long packet=0,fix=0;
                        try(Cursor events=db.rawQuery("SELECT kind,max(t) FROM session_event WHERE sid=? AND kind IN ('packet','fix') GROUP BY kind",new String[]{id})) {
                            while(events.moveToNext()) {
                                if("packet".equals(events.getString(0)))packet=events.getLong(1);
                                else fix=events.getLong(1);
                            }
                        }
                        run.saved="USB "+stamp(packet)+" · GPS "+stamp(fix);
                    }
                }
            }
        }
        JSONObject nativeReceipt = health.optJSONObject("beacon-stream");
        if (nativeReceipt != null
                && RfEvidence.recent(nativeReceipt.optLong("heartbeat"), now, 10000)
                && Arrays.asList("listening", "restoring", "preparing")
                        .contains(nativeReceipt.optString("state")))
            status.nativeState = nativeReceipt.optString("state");
        return status;
    }

    private final Activity owner;
    private final TextView label;
    private final Button stop, last, advanced, extend;
    private final boolean watching;
    private Status status = new Status();
    private Set<String> stopping = new HashSet<>();

    RecordingPanel(Activity owner, LinearLayout parent, boolean watching) {
        this.owner = owner;
        this.watching = watching;
        LinearLayout box = new LinearLayout(owner);
        box.setOrientation(LinearLayout.VERTICAL);
        parent.addView(box);
        label = new TextView(owner);
        label.setTextSize(16);
        label.setTextColor(PocketUi.INK);
        label.setText("Reading recorder receipts…");
        box.addView(label);
        LinearLayout actions = new LinearLayout(owner);
        box.addView(actions);
        extend = action(box,"Extend recording · up to 5 min",this::extend);
        extend.setVisibility(View.GONE);
        stop = action(actions, "Stop and save", this::confirmStop);
        last = action(actions, "Open last result", this::openLast);
        advanced =
                action(
                        box,
                        "Native Wi-Fi status and recovery",
                        () -> owner.startActivity(new Intent(owner, AdvancedWifiActivity.class)));
        stop.setVisibility(View.GONE);
        last.setVisibility(View.GONE);
        advanced.setVisibility(View.GONE);
    }

    private Button action(LinearLayout parent, String name, Runnable fn) {
        Button b = new Button(owner);
        b.setText(name);
        b.setAllCaps(false);
        b.setOnClickListener(v -> fn.run());
        if (parent.getOrientation() == LinearLayout.HORIZONTAL)
            parent.addView(b, new LinearLayout.LayoutParams(0, -2, 1));
        else parent.addView(b);
        return b;
    }

    private static String stamp(long time){
        return time>0?java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT,
                java.text.DateFormat.MEDIUM).format(new Date(time)):"none in this run";
    }

    private List<Run> eligible = new ArrayList<>();

    private void extend() {
        List<Run> choices = new ArrayList<>(eligible);
        String[] names = new String[choices.size()];
        for(int i=0;i<names.length;i++) names[i]=choices.get(i).source;
        new AlertDialog.Builder(owner).setTitle("Extend one recorder · 60 min total limit")
                .setItems(names,(d,i)->{
                    Run r=choices.get(i);
                    owner.startService(new Intent(owner,FieldCaptureService.class).setAction("extend")
                            .putExtra("source",r.source).putExtra("sid",r.id).putExtra("duration",r.duration));
                }).show();
    }

    String summary(long now) {
        List<String> lines = new ArrayList<>();
        for(Run r:status.active) lines.add(r.source+" · "+Coverage.remaining(r.expires,now));
        if (!lines.isEmpty()) return "RECORDER · " + String.join(" / ", lines);
        if (!status.nativeState.isEmpty()) return "Native Wi-Fi · " + status.nativeState;
        if (!status.finished.isEmpty()) {
            Run done = status.finished.get(0);
            if (RfEvidence.recent(done.ended, now, 120000))
                return "RECORDING ENDED · " + done.source + " · " + ReportModel.human(done.outcome)
                        + "\nLive · temporary only";
        }
        return "Live · temporary only";
    }

    void update(EnvironmentState state) {
        extend.setVisibility(View.GONE);
        eligible.clear();
        if (state == null) {
            status = new Status();
            label.setText("Recording status unavailable");
            stop.setVisibility(View.GONE);
            last.setVisibility(View.GONE);
            advanced.setVisibility(View.GONE);
            return;
        }
        for(Run prev:status.active)
            for(Run done:state.recordings.finished)
                if(prev.id.equals(done.id)) Toast.makeText(owner,"RECORDING ENDED · "+done.source+" · "+done.outcome,Toast.LENGTH_LONG).show();
        status = state.recordings;
        List<String> text = new ArrayList<>();
        Set<String> activeIds = new HashSet<>();
        for (Run r : status.active) activeIds.add(r.id);
        stopping.retainAll(activeIds);
        if (!stopping.isEmpty()) text.add("Waiting for the recorder to save…");
        for (Run r : status.active) {
            if ((RfEvidence.BLE.equals(r.source)||RfEvidence.WIFI.equals(r.source))
                    && !Rounds.active(owner) && Coverage.extension(r.expires,state.generated,r.duration)>0)
                eligible.add(r);
            text.add("RECORDER · "+r.source+" · "+r.health+" · "+Coverage.remaining(r.expires,state.generated)
                    +" · saved "+r.saved);
        }
        extend.setVisibility(eligible.isEmpty()?View.GONE:View.VISIBLE);
        if (!status.nativeState.isEmpty()) text.add("Native Wi-Fi · " + status.nativeState);
        if (text.isEmpty())
            text.add(
                    watching
                            ? "Temporary view · no open local recording"
                            : "No open local recording");
        // The previous result remains accessible from its button. Do not
        // announce it as an expiry or show its saved time under a running lease.
        if (status.active.isEmpty() && status.nativeState.isEmpty() && !status.finished.isEmpty()) {
            Run r = status.finished.get(0);
            text.add("RECORDING ENDED · Last result · " + r.source + " · " + ReportModel.human(r.outcome));
            Set<String> seen=new HashSet<>();
            for(Run done:status.finished) if(seen.add(done.source))
                text.add(done.source+" · last saved "+done.saved);
        }
        else if (!status.active.isEmpty() || !status.nativeState.isEmpty()) {
            Set<String> reported = new HashSet<>();
            for (Run run : status.active) reported.add(run.source);
            for (Run done : status.finished) {
                if (reported.add(done.source) && RfEvidence.recent(done.ended, state.generated, 120000))
                    text.add(done.source + " ended · last saved " + done.saved);
            }
        }
        String next = String.join("\n", text);
        if (!next.contentEquals(label.getText())) label.setText(next);
        stop.setVisibility(status.active.isEmpty() ? View.GONE : View.VISIBLE);
        stop.setEnabled(!stopping.containsAll(activeIds));
        last.setVisibility(status.finished.isEmpty() ? View.GONE : View.VISIBLE);
        advanced.setVisibility(status.nativeState.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void openLast() {
        if (!status.finished.isEmpty())
            SavedResultsActivity.open(owner, "all", status.finished.get(0).id);
    }

    private void confirmStop() {
        List<Run> selected = new ArrayList<>(status.active);
        if (selected.isEmpty()) return;
        List<String> labels = new ArrayList<>();
        for (Run run : selected) labels.add(run.source);
        new AlertDialog.Builder(owner)
                .setTitle("Stop and save these recordings?")
                .setMessage(String.join("\n", labels))
                .setNegativeButton("Keep recording", null)
                .setPositiveButton(
                        "Stop and save",
                        (dialog, which) -> {
                            for (Run run : selected) {
                                Intent command =
                                        run.receiver
                                                ? new Intent(owner, ReceiverService.class)
                                                        .setAction("stop")
                                                : new Intent(owner, FieldCaptureService.class)
                                                        .setAction("stopSource")
                                                        .putExtra("source", run.source);
                                try {
                                    owner.startService(command.putExtra("sid", run.id));
                                    stopping.add(run.id);
                                } catch (RuntimeException failure) {
                                    Toast.makeText(
                                                    owner,
                                                    "Stop request declined for " + run.source,
                                                    Toast.LENGTH_LONG)
                                            .show();
                                }
                            }
                        })
                .show();
    }
}
