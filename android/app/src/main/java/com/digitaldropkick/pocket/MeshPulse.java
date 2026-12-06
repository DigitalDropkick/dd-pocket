package com.digitaldropkick.pocket;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.util.*;

/** Process-local notifications from the single USB owner. Durable rows are committed first. */
final class MeshPulse {
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final Set<Runnable> listeners = new LinkedHashSet<>();
    private static final ArrayDeque<Delivery> recent = new ArrayDeque<>();
    private static final ArrayDeque<JSONObject> temporary = new ArrayDeque<>();
    private static JSONObject temporarySession;
    private static long sequence, temporaryCount;
    private static boolean scheduled;
    static final int CAPACITY = 256;

    static final class Delivery {
        final long seq, elapsedNs;
        final JSONObject row;

        Delivery(long seq, long elapsedNs, JSONObject row) {
            this.seq = seq;
            this.elapsedNs = elapsedNs;
            this.row = row;
        }
    }

    static synchronized void listen(Runnable callback) {
        listeners.add(callback);
    }

    static synchronized void remove(Runnable callback) {
        listeners.remove(callback);
        if (listeners.isEmpty()) recent.clear();
    }

    static synchronized long cursor() {
        return sequence;
    }

    static synchronized List<Delivery> since(long after) {
        List<Delivery> result = new ArrayList<>();
        for (Delivery d : recent) if (d.seq > after) result.add(d);
        return result;
    }

    static synchronized void accepted(JSONObject row, long elapsedNs) {
        if (row.optBoolean("temporary_usb")) {
            temporaryCount++;
            if (temporary.size() == CAPACITY) temporary.removeFirst();
            temporary.addLast(row);
        }
        if (!listeners.isEmpty()) {
            if (recent.size() == CAPACITY) recent.removeFirst();
            recent.addLast(new Delivery(++sequence, elapsedNs, row));
        }
        changed();
    }

    static synchronized void temporaryState(JSONObject snapshot) {
        if (snapshot == null
                || temporarySession == null
                || !temporarySession.optString("id").equals(snapshot.optString("id"))) {
            temporary.clear();
            temporaryCount = 0;
        }
        temporarySession = snapshot;
        changed();
    }

    static synchronized MeshSweep temporarySweep(long now) {
        if (temporarySession == null) return null;
        return new MeshSweep(
                "Temporary USB",
                temporarySession,
                new ArrayList<>(temporary),
                Math.max(temporaryCount, temporarySession.optLong("packets")),
                now);
    }

    private static synchronized void changed() {
        if (scheduled || listeners.isEmpty()) return;
        scheduled = true;
        main.postDelayed(
                () -> {
                    List<Runnable> notify;
                    synchronized (MeshPulse.class) {
                        scheduled = false;
                        notify = new ArrayList<>(listeners);
                    }
                    for (Runnable r : notify) r.run();
                },
                100);
    }
}
