package com.digitaldropkick.pocket;

import android.app.job.*;
import android.database.Cursor;

import java.util.concurrent.*;

public final class ExportJob extends JobService {
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();

    @Override
    public boolean onStartJob(JobParameters params) {
        worker.execute(
                () -> {
                    boolean retry = false;
                    try (RfLedger db = new RfLedger(this, false);
                            Cursor c =
                                    db.getReadableDatabase()
                                            .rawQuery(
                                                    "SELECT id,kind,target,staging FROM export_job"
                                                        + " WHERE state='pending' ORDER BY updated"
                                                        + " LIMIT 32",
                                                    null)) {
                        while (c.moveToNext()) {
                            String id = c.getString(0);
                            try {
                                SurveyExports.export(
                                        this,
                                        db,
                                        id,
                                        c.getString(1),
                                        c.getString(2),
                                        c.getString(3));
                            } catch (Exception failure) {
                                retry = true;
                                String msg =
                                        failure instanceof SecurityException
                                                ? "Local folder permission unavailable"
                                                : failure instanceof java.io.IOException
                                                        ? failure.getMessage()
                                                        : "Unable to verify the local bundle";
                                db.getWritableDatabase()
                                        .execSQL(
                                                "UPDATE export_job SET detail=?,updated=? WHERE"
                                                    + " id=?",
                                                new Object[] {
                                                    RfEvidence.bounded(
                                                            msg == null
                                                                    ? "Folder unavailable"
                                                                    : msg),
                                                    System.currentTimeMillis(),
                                                    id
                                                });
                            }
                        }
                    } catch (Exception e) {
                        retry = true;
                    }
                    jobFinished(params, retry && params.getJobId() == SurveyExports.JOB);
                });
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters p) {
        return true;
    }
}
