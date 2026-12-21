package com.digitaldropkick.pocket;

import android.content.Context;
import android.database.Cursor;
import android.os.*;

import org.json.*;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Consumer;

/** Process-wide projection owner. Receivers keep their original service and storage ownership. */
final class EnvironmentEngine {
    // Find the latest run once per source. Joining health before choosing the
    // run could show a stale writer while a new run waits for its first row.
    private static final String LATEST_WRITERS =
            "SELECT f.sources,f.id,f.started,f.state,w.received,w.inserted,w.duplicates,w.failed"
                    + " FROM (SELECT DISTINCT sources FROM field_run) s"
                    + " JOIN field_run f ON f.id=(SELECT x.id FROM field_run x"
                    + " WHERE x.sources=s.sources ORDER BY x.started DESC,x.rowid LIMIT 1)"
                    + " JOIN write_health w ON f.id=w.sid";

    private static EnvironmentEngine instance;

    static synchronized EnvironmentEngine get(Context context) {
        if (instance == null) instance = new EnvironmentEngine(context.getApplicationContext());
        return instance;
    }

    interface BleSample {
        void received(String address, long measuredNanos, long arrivalNanos, int dbm);
    }

    private final Set<BleSample> sampleListeners = new LinkedHashSet<>();

    void sampleListener(BleSample l, boolean enabled) {
        if (enabled) sampleListeners.add(l);
        else sampleListeners.remove(l);
    }

    void bleSample(String address, long at, long arrival, int dbm) {
        for (BleSample l : sampleListeners) l.received(address, at, arrival, dbm);
    }

    final RfLedger disk, memory;
    final ObservationWindow window;
    final RfFeed feed;
    final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ExecutorService polling = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<Object> owners = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<Consumer<EnvironmentState>> listeners = new LinkedHashSet<>();
    private final Context context;
    private final AtomicBoolean building = new AtomicBoolean(),
            reading = new AtomicBoolean(),
            draining = new AtomicBoolean();
    private final ArrayBlockingQueue<JSONObject> pending = new ArrayBlockingQueue<>(2048);
    private final ConcurrentHashMap<String, AtomicLong> rejected = new ConcurrentHashMap<>();
    private final ArrayDeque<JSONObject> temporaryPackets = new ArrayDeque<>();
    private final Map<String, JSONObject> timeline = new LinkedHashMap<>();
    private final Map<String, JSONObject> previouslyObserved = new HashMap<>();
    // First reception in a continuous recent episode. A busy sliding window must not mint new
    // arrivals.
    private final Set<Object> graphicsOwners = Collections.newSetFromMap(new IdentityHashMap<>());
    private volatile boolean showSignalHistory;
    void signalDisplay(Object owner,boolean visible){
        if(visible)graphicsOwners.add(owner);else graphicsOwners.remove(owner);
        showSignalHistory=!graphicsOwners.isEmpty();
    }
    private final SignalSite.Cache signalSite = new SignalSite.Cache();
    private final ExecutorService siteReader = Executors.newSingleThreadExecutor();
    private final IdentityReview identityReview = new IdentityReview();
    private final Map<String, Long> arrivals = new HashMap<>();
    private final Map<String, String> states = new TreeMap<>();
    private final Map<String, JSONObject> temporaryHealth = new ConcurrentHashMap<>();
    static final class Held {
        final EnvironmentState state;
        final SnapshotCapture.Frozen evidence;

        Held(EnvironmentState state, SnapshotCapture.Frozen evidence) {
            this.state = state;
            this.evidence = evidence;
        }
    }

    private final ConcurrentLinkedQueue<Consumer<Held>> holdRequests = new ConcurrentLinkedQueue<>();

    void freeze(Consumer<Held> ready) {
        holdRequests.add(ready);
        request();
    }

    private long seq, started, lastPoll, previousRef = -1;
    private volatile long pollMs;
    private volatile long sweepViewAt = -1, projectedAt = -1;

    void sweepView() { sweepViewAt = SystemClock.elapsedRealtime(); }

    // Reduce only the cost of constructing a display frame. Never throttle the
    // receiver, durable journal, feed refresh, rolling window or frozen snapshots.
    static boolean displayDue(long now, long last, long sweep, boolean recordingOnly) {
        if (!recordingOnly || last < 0 || last > now) return true;
        long period = sweep >= 0 && sweep <= now && now-sweep < 3000 ? 900 : 4000;
        return now-last >= period;
    }
    private volatile String pollError = "", ingestError = "";
    volatile EnvironmentState latest;

    private EnvironmentEngine(Context c) {
        context = c;
        disk = new RfLedger(c, false);
        memory = new RfLedger(c, false, true);
        window = new ObservationWindow(disk, memory);
        feed = new RfFeed(c, disk);
    }

    void attach(Object owner, Consumer<EnvironmentState> listener) {
        if (listener != null) {
            listeners.add(listener);
            if (latest != null) listener.accept(latest);
        }
        if (owners.add(owner) && owners.size() == 1) {
            started = System.currentTimeMillis();
            main.post(tick);
        }
    }

    void detach(Object owner, Consumer<EnvironmentState> listener) {
        listeners.remove(listener);
        owners.remove(owner);
        if (owners.isEmpty()) main.removeCallbacks(tick);
    }

    void invalidate() {
        main.post(
                () -> {
                    if (!owners.isEmpty()) request();
                });
    }

    void temporaryStatus(String source, String detail, boolean on) {
        if (!on) {
            temporaryHealth.remove(source);
            return;
        }
        try {
            temporaryHealth.put(
                    source,
                    new JSONObject().put("at", System.currentTimeMillis()).put("state", detail));
        } catch (JSONException ignored) {
        }
    }

    void offer(JSONObject raw) {
        if (!pending.offer(raw)) {
            rejected.computeIfAbsent(raw.optString("src"), k -> new AtomicLong()).incrementAndGet();
            return;
        }
        if (draining.compareAndSet(false, true)) worker.execute(this::drain);
    }

    private void drain() {
        try {
            android.database.sqlite.SQLiteDatabase sql = memory.getWritableDatabase();
            sql.beginTransaction();
            try {
                for (int n = 0; n < 128; n++) {
                    JSONObject e = pending.poll();
                    if (e == null) break;
                    try {
                        window.accept(e);
                        if (e.optBoolean("temporary_usb")) {
                            if (temporaryPackets.size() == 512) temporaryPackets.removeFirst();
                            temporaryPackets.addLast(e);
                        }
                    } catch (Exception ex) {
                        ingestError = "Temporary observation: " + ex.getClass().getSimpleName();
                        rejected.computeIfAbsent(e.optString("src"), k -> new AtomicLong())
                                .incrementAndGet();
                    }
                }
                sql.setTransactionSuccessful();
            } finally {
                sql.endTransaction();
            }
        } catch (Exception e) {
            ingestError = "Projection storage: " + e.getClass().getSimpleName();
        } finally {
            draining.set(false);
            if (!pending.isEmpty() && draining.compareAndSet(false, true))
                worker.execute(this::drain);
        }
    }

    private final Runnable tick =
            new Runnable() {
                public void run() {
                    if (owners.isEmpty()) return;
                    request(true);
                    main.postDelayed(this, 500);
                }
            };

    private void request() { request(false); }

    private void request(boolean periodic) {
        long scheduled = SystemClock.elapsedRealtime();
        if (scheduled - lastPoll >= 1000 && reading.compareAndSet(false, true)) {
            lastPoll = scheduled;
            polling.execute(
                    () -> {
                        long t = SystemClock.elapsedRealtime();
                        try {
                            feed.refresh();
                            pollError =
                                    feed.status.contains("incomplete")
                                                    || feed.status.contains("Unavailable report")
                                            ? feed.status
                                            : "";
                        } catch (Exception e) {
                            pollError = "Receiver journal: " + e.getClass().getSimpleName();
                        } finally {
                            pollMs = SystemClock.elapsedRealtime() - t;
                            reading.set(false);
                        }
                    });
        }
        if (!building.compareAndSet(false, true)) return;
        boolean receiversOnly = periodic && listeners.isEmpty() && !owners.isEmpty()
                && owners.stream().allMatch(o -> o instanceof FieldCaptureService || o instanceof ReceiverService);
        long opened = started;
        worker.execute(
                () -> {
                    List<Consumer<Held>> requests = new ArrayList<>();
                    for (Consumer<Held> r; (r = holdRequests.poll()) != null; ) requests.add(r);
                    long beginning = SystemClock.elapsedRealtime();
                    try {
                        long now = System.currentTimeMillis();
                        window.refresh(now);
                        long projected = SystemClock.elapsedRealtime();
                        if (requests.isEmpty() && latest != null
                                && !displayDue(projected, projectedAt, sweepViewAt, receiversOnly)) return;
                        JSONObject health = disk.observationHealth();
                        for (Map.Entry<String, JSONObject> e : temporaryHealth.entrySet()) {
                            JSONObject durable = health.optJSONObject(e.getKey());
                            if (durable == null
                                    || !RfEvidence.recent(durable.optLong("at"), now, 15000)
                                    || "complete".equals(durable.optString("state")) || "stopped".equals(durable.optString("state")))
                                health.put(e.getKey(), e.getValue());
                        }
                        long ref = context.getSharedPreferences("live-awareness", 0)
                                .getLong("reference", 0);
                        EnvironmentState s =
                                EnvironmentState.read(
                                        memory.getReadableDatabase(),
                                        disk.getReadableDatabase(),
                                        ++seq,
                                        now,
                                        ref,
                                        health);

                        identityReview.project(s, disk.getReadableDatabase(), opened);
                        if(showSignalHistory) {
                            s.signalFrame = window.signalHistory.snapshot(now,s);
                            s.signalSite = signalSite.read(context,disk.getReadableDatabase(),now,siteReader::execute);
                        }
                        int metres = context.getSharedPreferences("command-center", 0).getInt("perimeter", 12);
                        s.nearby = NearbySignals.project(s, metres,
                                NearbySignals.references(disk.getReadableDatabase(), metres));
                        arrivals.keySet().retainAll(s.observed);
                        for (String id : s.observed) {
                            JSONObject current = s.current.get(id);
                            long first = current.optLong("first", now);
                            if (!arrivals.containsKey(id)) {
                                arrivals.put(id, first);
                                if (first >= opened) {
                                    String change =
                                            current.has("asset_id")
                                                    ? "Registered identity observed"
                                                    : IdentityReview.isNew(current) ? IdentityReview.NEW
                                                    : id.startsWith("wifi|")
                                                            ? "AP first seen in window"
                                                            : "First seen in window";
                                    s.event(current, first, change);
                                }
                            }
                            if (arrivals.get(id) >= Math.max(opened, now - RfEvidence.WINDOW))
                                s.newHere++;
                        }
                        if (ref == previousRef)
                            for (String id : s.missing)
                                if (previouslyObserved.containsKey(id)) {
                                    JSONObject last = previouslyObserved.get(id);
                                    if (last != null)
                                        s.event(
                                                last,
                                                now,
                                                "Expected identity without recent reception");
                                }
                        previousRef = ref;
                        previouslyObserved.clear();
                        for (String id : s.observed) previouslyObserved.put(id, s.current.get(id));
                        for (String src : RfEvidence.SOURCES) {
                            JSONObject h = health.optJSONObject(src);
                            String status =
                                    h == null ? "Unavailable" : h.optString("state", "Unavailable");
                            String old = states.put(src, status);
                            if (old != null && !old.equals(status) && h != null)
                                s.event(
                                        new JSONObject()
                                                .put("src", src)
                                                .put("source_event", true)
                                                .put("state", status)
                                                .put("name", "Receiver"),
                                        now,
                                        "Receiver " + old + " → " + status);
                            long[] raw = window.stages.getOrDefault(src, new long[5]);
                            long extra = rejected.containsKey(src) ? rejected.get(src).get() : 0;
                            s.stages.put(
                                    src,
                                    new long[] {
                                        raw[0] + extra,
                                        raw[1],
                                        raw[2],
                                        raw[3],
                                        extra,
                                        window.lostBySource.getOrDefault(src, 0L)
                                    });
                        }
                        for (JSONObject event : s.events) {
                            String key =
                                    event.optString("src")
                                            + "/"
                                            + event.optString("addr")
                                            + "/"
                                            + event.optLong("at")
                                            + "/"
                                            + event.optString("change");
                            timeline.putIfAbsent(key, event);
                        }
                        timeline.values().removeIf(e -> e.optLong("at") < now - RfEvidence.WINDOW);
                        while (timeline.size() > 128)
                            timeline.remove(timeline.keySet().iterator().next());
                        s.events.clear();
                        s.events.addAll(timeline.values());
                        s.events.sort((a, b) -> Long.compare(b.optLong("at"), a.optLong("at")));
                        temporaryPackets.removeIf(e -> e.optLong("at") < now - RfEvidence.WINDOW);
                        s.temporaryMesh.addAll(temporaryPackets);
                        s.lastIngestionLatency = window.lastLatency;
                        try (Cursor writer =
                                disk.getReadableDatabase().rawQuery(LATEST_WRITERS, null)) {
                            while (writer.moveToNext())
                                s.durableWriters.put(writer.getString(0), RfLedger.columns(writer));
                        }
                        s.backlog = window.backlog;
                        s.queuedTemporary = pending.size();
                        s.evictions = window.capacityEvictions;
                        s.queueMs = beginning - scheduled;
                        s.ingestMs = projected - beginning;
                        s.pollMs = pollMs;
                        s.projectionMs = SystemClock.elapsedRealtime() - projected;
                        s.error = (ingestError + " " + pollError).trim();
                        Held held = null;
                        if (!requests.isEmpty()) {
                            // Ingestion and projection share this worker. Serializing the hold here
                            // prevents late or subsequently evicted rows from changing its membership.
                            SnapshotCapture.Frozen copy = SnapshotCapture.prepare(memory, disk.receipts(),
                                    now, feed.linked, false, window.capacityEvictions, false);
                            copy.snapshot.put("environment_sequence", s.sequence)
                                    .put("projection_cutoff_ms", now)
                                    .put("durable_ingestion_rowid", window.durableCursor())
                                    .put("site_reference_id", ref)
                                    .put("site_revision_id", s.siteRevision)
                                    .put("selected_site", s.site);
                            held = new Held(s, copy);
                        }
                        Held result = held;
                        main.post(
                                () -> {
                                    projectedAt = projected;
                                    latest = s;
                                    for (Consumer<Held> r : requests) r.accept(result);
                                    for (Consumer<EnvironmentState> l : new ArrayList<>(listeners))
                                        l.accept(s);
                                });
                    } catch (Exception e) {
                        ingestError = "Environment projection: " + e.getClass().getSimpleName();
                        main.post(
                                () -> {
                                    for (Consumer<Held> r : requests) r.accept(null);
                                    for (Consumer<EnvironmentState> l : new ArrayList<>(listeners))
                                        l.accept(null);
                                });
                    } finally {
                        building.set(false);
                    }
                });
    }

    String diagnosticError() {
        return (ingestError + " " + pollError).trim();
    }
}
