package com.digitaldropkick.pocket;

import android.app.job.*;

/** Retry only opt-in pending receipts. Never starts a recorder. */
public final class StationJob extends JobService {
    private volatile JobParameters current;

    public boolean onStartJob(JobParameters p) {
        current = p;
        StationOutbox.submit(
                this,
                () -> {
                    if (current == p) jobFinished(p, StationOutbox.due(this));
                });
        return true;
    }

    public boolean onStopJob(JobParameters p) {
        current = null;
        return StationOutbox.due(this);
    }
}
