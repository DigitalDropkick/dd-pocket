package com.digitaldropkick.pocket;

import android.app.job.*;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

public final class ExportJob extends JobService {
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ConcurrentMap<Integer, AtomicBoolean> running = new ConcurrentHashMap<>();

    @Override
    public boolean onStartJob(JobParameters params) {
        int id = params.getJobId();
        AtomicBoolean stopped = new AtomicBoolean();
        AtomicBoolean previous = running.put(id, stopped);
        if (previous != null) previous.set(true);
        worker.execute(() -> {
            try {
                if (id == SurveyExports.WORK) {
                    JobWorkItem item;
                    while (!stopped.get() && (item = params.dequeueWork()) != null) {
                        if (drain(stopped)) SurveyExports.retry(this);
                        if (!stopped.get()) params.completeWork(item);
                    }
                    // dequeueWork closes an empty work queue atomically with future enqueues.
                } else {
                    boolean retry = drain(stopped);
                    if (!stopped.get()) jobFinished(params, retry && id == SurveyExports.JOB);
                }
            } catch (IllegalArgumentException | IllegalStateException expired) {
                // A stop can invalidate the work token between the flag check and completeWork.
                if (!stopped.get()) SurveyExports.retry(this);
            } finally {
                running.remove(id, stopped);
            }
        });
        return true;
    }

    private boolean drain(AtomicBoolean stopped) {
        boolean retry = false;
        long after = 0;
        try (RfLedger db = new RfLedger(this, false)) {
            SQLiteDatabase sql = db.getWritableDatabase();
            while (!stopped.get()) {
                String id, kind, target, staging;
                try (Cursor c = sql.rawQuery(
                        "SELECT rowid,id,kind,target,staging FROM export_job WHERE state='pending'"
                                + " AND rowid>? ORDER BY rowid LIMIT 1",
                        new String[] {Long.toString(after)})) {
                    if (!c.moveToFirst()) break;
                    after = c.getLong(0);
                    id = c.getString(1);
                    kind = c.getString(2);
                    target = c.getString(3);
                    staging = c.getString(4);
                }
                try {
                    SurveyExports.export(this, db, id, kind, target, staging);
                } catch (Exception failure) {
                    retry = true;
                    String message = failure instanceof SecurityException
                            ? "Local folder permission unavailable"
                            : failure instanceof java.io.IOException
                                    ? failure.getMessage() : "Unable to verify the local bundle";
                    sql.execSQL("UPDATE export_job SET detail=?,updated=? WHERE id=? AND state='pending'",
                            new Object[] {RfEvidence.bounded(message == null ? "Folder unavailable" : message),
                                    System.currentTimeMillis(), id});
                }
            }
        } catch (RuntimeException failure) {
            retry = true;
        }
        return retry;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        AtomicBoolean flag = running.remove(params.getJobId());
        if (flag != null) flag.set(true);
        return true;
    }
}
