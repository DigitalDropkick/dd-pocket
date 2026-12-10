package com.digitaldropkick.pocket;

import android.app.job.*;
import java.io.File;
import org.json.*;

public final class SweepSaveJob extends JobService {
  private volatile boolean stopped;

  @Override
  public boolean onStartJob(JobParameters params) {
    stopped = false;
    new Thread(
            () -> {
              boolean retry = false;
              try (RfLedger db = new RfLedger(this, false)) {
                for (File dir : SweepSessions.folders(this)) {
                  if (stopped) return;
                  JSONObject m = SweepSessions.read(dir);
                  if ("recording".equals(m.optString("status"))
                      && System.currentTimeMillis() - m.optLong("started") > 15000
                      && !m.optString("run").equals(Rounds.prefs(this).getString("id", ""))) {
                    SweepSessions.ended(this, m.getString("run"), "Interrupted · partial coverage");
                    m = SweepSessions.read(dir);
                  }
                  if (!"saving".equals(m.optString("status"))) continue;
                  try {
                    if (!SweepSessions.build(this, db, dir, m)) retry = true;
                  } catch (Exception failure) {
                    SweepSessions.failure(dir, m, failure);
                  }
                }
              } catch (Exception failure) {
                android.util.Log.e("Sweep", "Archive queue unavailable", failure);
                retry = true;
              }
              if (!stopped) jobFinished(params, retry);
            },
            "sweep-archive")
        .start();
    return true;
  }

  @Override
  public boolean onStopJob(JobParameters p) {
    stopped = true;
    return true;
  }
}
