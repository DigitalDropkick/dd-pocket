package com.digitaldropkick.pocket;

import android.app.*;
import android.database.Cursor;
import android.os.*;
import android.widget.*;

import org.json.*;

import java.util.*;
import java.util.concurrent.Executor;

/**
 * Historical playhead. All database handles are read-only queries and the renderer is shared with
 * Live.
 */
final class SessionReplay {
    private final Activity owner;
    private final RfLedger db;
    private final Executor worker;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final String sid;
    private final long first, last;
    private long position, tickAt;
    private int speed = 1, request;
    private boolean playing, closed, reading, again;
    private RfPlot plot;
    private TextView label;
    private SeekBar time;
    private Button play;

    static void choose(Activity a, RfLedger db, Executor worker) {
        worker.execute(
                () -> {
                    List<String> ids = new ArrayList<>(), titles = new ArrayList<>();
                    List<long[]> bounds = new ArrayList<>();
                    try (Cursor c =
                            db.getReadableDatabase()
                                    .rawQuery(
                                            "SELECT"
                                                + " sid,min(t),max(t),count(*),group_concat(DISTINCT"
                                                + " src) FROM observation WHERE sid<>'' GROUP BY"
                                                + " sid ORDER BY max(t) DESC",
                                            null)) {
                        while (c.moveToNext()) {
                            ids.add(c.getString(0));
                            bounds.add(new long[] {c.getLong(1), c.getLong(2)});
                            titles.add(
                                    c.getString(4)
                                            + " · "
                                            + java.time.Instant.ofEpochMilli(c.getLong(1))
                                            + " · "
                                            + c.getLong(3)
                                            + " records");
                        }
                        a.runOnUiThread(
                                () -> {
                                    if (a.isDestroyed()) return;
                                    AlertDialog.Builder d =
                                            new AlertDialog.Builder(a)
                                                    .setTitle("Replay a retained session");
                                    if (ids.isEmpty())
                                        d.setMessage(
                                                "No dated sessions in the observation journal.");
                                    else
                                        d.setItems(
                                                titles.toArray(new String[0]),
                                                (v, i) ->
                                                        new SessionReplay(
                                                                a,
                                                                db,
                                                                worker,
                                                                ids.get(i),
                                                                bounds.get(i)));
                                    d.setNegativeButton("Close", null).show();
                                });
                    } catch (Exception e) {
                        RegistryForms.error(a, "Stored sessions unavailable.");
                    }
                });
    }

    private SessionReplay(Activity a, RfLedger db, Executor worker, String sid, long[] b) {
        owner = a;
        this.db = db;
        this.worker = worker;
        this.sid = sid;
        first = b[0];
        last = b[1];
        position = first;
        LinearLayout form = RegistryForms.form(a);
        label = new TextView(a);
        form.addView(label);
        plot =
                new RfPlot(
                        a,
                        "scope",
                        row ->
                                new AlertDialog.Builder(a)
                                        .setTitle("Recorded observation")
                                        .setMessage(row.toString())
                                        .setPositiveButton("Done", null)
                                        .show());
        form.addView(
                plot,
                new LinearLayout.LayoutParams(
                        -1, Math.round(285 * a.getResources().getDisplayMetrics().density)));
        time = new SeekBar(a);
        time.setMax(1000);
        time.setContentDescription("Historical session timeline");
        form.addView(time);
        time.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
                    public void onStartTrackingTouch(SeekBar bar) {}

                    public void onStopTrackingTouch(SeekBar bar) {}

                    public void onProgressChanged(SeekBar bar, int n, boolean user) {
                        if (user) {
                            position = first + (last - first) * n / 1000;
                            tickAt = SystemClock.elapsedRealtime();
                            refresh();
                        }
                    }
                });
        LinearLayout buttons = new LinearLayout(a);
        form.addView(buttons);
        play = new Button(a);
        buttons.addView(play);
        play.setText("Play");
        Button rate = new Button(a);
        buttons.addView(rate);
        rate.setText("1×");
        rate.setOnClickListener(
                v -> {
                    speed = speed == 1 ? 2 : speed == 2 ? 4 : 1;
                    rate.setText(speed + "×");
                });
        play.setOnClickListener(
                v -> {
                    playing = !playing;
                    play.setText(playing ? "Pause" : "Play");
                    if (playing && position >= last) position = first;
                    tickAt = SystemClock.elapsedRealtime();
                    main.removeCallbacks(step);
                    step.run();
                });
        AlertDialog dialog =
                new AlertDialog.Builder(a)
                        .setTitle("Historical replay")
                        .setView(form)
                        .setNegativeButton("Done", null)
                        .create();
        dialog.setOnDismissListener(
                v -> {
                    closed = true;
                    main.removeCallbacks(step);
                });
        dialog.show();
        refresh();
    }

    private final Runnable step =
            new Runnable() {
                public void run() {
                    if (closed || !playing) return;
                    long now = SystemClock.elapsedRealtime();
                    position = Math.min(last, position + Math.max(0, now - tickAt) * speed);
                    tickAt = now;
                    time.setProgress((int) ((position - first) * 1000 / Math.max(1, last - first)));
                    refresh();
                    if (position < last) main.postDelayed(this, 350);
                    else {
                        playing = false;
                        play.setText("Play");
                    }
                }
            };

    private void refresh() {
        request++;
        if (reading) {
            again = true;
            return;
        }
        reading = true;
        int ticket = request;
        long at = position;
        worker.execute(
                () -> {
                    List<JSONObject> rows = new ArrayList<>();
                    String q =
                            "WITH ranked AS (SELECT row,t,row_number() OVER(PARTITION BY identity"
                                + " ORDER BY t DESC,rowid DESC) rn FROM observation WHERE sid=? AND"
                                + " t BETWEEN ? AND ? AND signal IS NOT NULL AND category IN"
                                + " ('advertisement','platform_update','beacon','classic_response','fresh','historical_import','dwell_summary','dwell'))"
                                + " SELECT row FROM ranked WHERE rn=1 ORDER BY t DESC LIMIT 1025";
                    boolean ok = true;
                    try (Cursor c =
                            db.getReadableDatabase()
                                    .rawQuery(
                                            q,
                                            new String[] {
                                                sid, "" + (at - RfEvidence.WINDOW), "" + at
                                            })) {
                        while (c.moveToNext()) {
                            JSONObject e = new JSONObject(c.getString(0));
                            rows.add(e.put("replay_only", true));
                        }
                    } catch (Exception e) {
                        ok = false;
                    }
                    boolean success = ok;
                    main.post(
                            () -> {
                                reading = false;
                                if (closed || owner.isDestroyed()) return;
                                if (ticket == request || !again) {
                                    boolean clipped = rows.size() > 1024;
                                    if (clipped) rows.remove(1024);
                                    plot.set(rows, at, false, true, 1024);
                                    label.setText(
                                            success
                                                    ? "REPLAY · "
                                                            + java.time.Instant.ofEpochMilli(at)
                                                            + "\n"
                                                            + rows.size()
                                                            + " recorded identities"
                                                            + (clipped ? " · display limited" : "")
                                                    : "Stored measurements unavailable.");
                                }
                                if (again) {
                                    again = false;
                                    refresh();
                                }
                            });
                });
    }
}
