package com.digitaldropkick.pocket;

import android.os.Handler;
import android.os.Looper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

/** In-process invalidation after a journal insert; rows stay in private SQLite. */
final class RadarUpdates {
    private static final Set<Runnable> listeners = new HashSet<>();
    private static Handler main;
    private static boolean pending;

    static synchronized void listen(Runnable listener) {
        if (main == null) main = new Handler(Looper.getMainLooper());
        listeners.add(listener);
    }

    static synchronized void remove(Runnable listener) {
        listeners.remove(listener);
    }

    static synchronized void changed() {
        if (pending || listeners.isEmpty()) return;
        pending = true;
        main.postDelayed(
                () -> {
                    ArrayList<Runnable> targets;
                    synchronized (RadarUpdates.class) {
                        pending = false;
                        targets = new ArrayList<>(listeners);
                    }
                    for (Runnable target : targets) target.run();
                },
                500);
    }
}
