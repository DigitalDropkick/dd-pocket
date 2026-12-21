package com.digitaldropkick.pocket;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.hardware.usb.*;
import android.location.*;
import android.os.*;

import org.json.*;

import java.io.*;
import java.security.SecureRandom;
import java.util.*;

/** One Android USB owner. All USB operations and journal writes run on one looper. */
@SuppressLint("MissingPermission")
public final class ReceiverService extends Service {
    static final String CHANNEL = "receiver-usb", PREF = "receiver-runtime";
    static final int VID = 0x239a, PID = 0x8029;
    UsbManager usb;
    HandlerThread thread;
    Handler io;
    RfLedger db;
    LocationManager locations;
    UsbDeviceConnection link;
    UsbInterface control, data;
    UsbEndpoint input, output;
    PowerManager.WakeLock wake;
    LocationListener listener;
    GnssEvidence originals;
    JSONObject session, fix, counts, last;
    final Map<String, JSONObject> incomingNodes = new LinkedHashMap<>();
    final ArrayList<JSONObject> early = new ArrayList<>();
    MeshWire.Framer frames;
    byte[] buffer = new byte[64];
    final SecureRandom random = new SecureRandom();
    long deadline, nextOpen, handshakeStarted, nextPublish, nextAttachCheck, segmentStarted, nonce;
    final UsbLiveness health = new UsbLiveness();
    int selected = -1, deviceId = -1, fastErrors;
    String candidateNode = "", candidateFirmware = "", openedFingerprint = "";
    boolean paused, quitting, controlClaimed, dataClaimed;
    private boolean temporary, startedForSurvey;
    private long volatileSeq;
    interface AwarenessListener {
        void receiverState(String state);
        void received(JSONObject observation);
    }
    private AwarenessListener awareness;
    final class AwarenessBinder extends Binder {
        void listen(AwarenessListener listener) {
            io.post(
                    () -> {
                        awareness = listener;
                        try {
                            if (session != null) {
                                listener.receiverState(session.optString("state"));
                                return;
                            }
                            if (android.database.DatabaseUtils.longForQuery(
                                            db.getReadableDatabase(),
                                            "SELECT COUNT(*) FROM receiver_run WHERE ended IS NULL",
                                            null)
                                    > 0) {
                                listener.receiverState("existing survey awaiting recovery");
                                return;
                            }
                            temporary = true;
                            volatileSeq = 0;
                            selected = -1;
                            deadline = mono() + 3600000L;
                            session =
                                    new JSONObject()
                                            .put(
                                                    "id",
                                                    UUID.randomUUID().toString().replace("-", ""))
                                            .put("gps", 0)
                                            .put("radio", true)
                                            .put("packets", 0)
                                            .put("state", "opening")
                                            .put("selected", -1);
                            loadCounters();
                            nextOpen = nextPublish = 0;
                            io.post(loop);
                        } catch (Exception failure) {
                            listener.receiverState("receiver unavailable");
                            endTemporary();
                        }
                    });
        }
        void detach(AwarenessListener listener) {
            io.post(() -> {
                if (awareness == listener) {
                    awareness = null;
                    endTemporary();
                }
            });
        }
    }

    private void endTemporary() {
        if (!temporary) return;
        io.removeCallbacks(loop);
        releaseLink();
        incomingNodes.clear();
        early.clear();
        MeshPulse.temporaryState(null);
        session = null;
        fix = null;
        temporary = false;
        paused = false;
        selected = -1;
    }

    static List<UsbDevice> radios(UsbManager manager) {
        ArrayList<UsbDevice> list = new ArrayList<>();
        if (manager != null)
            for (UsbDevice d : manager.getDeviceList().values())
                if (ReceiverUsb.supported(d.getVendorId(), d.getProductId())) list.add(d);
        list.sort(Comparator.comparingInt(UsbDevice::getDeviceId));
        return list;
    }

    @Override
    public IBinder onBind(Intent i) {
        return new AwarenessBinder();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        EnvironmentEngine.get(this).attach(this, null);
        usb = getSystemService(UsbManager.class);
        locations = getSystemService(LocationManager.class);
        db = new RfLedger(this, false);
        thread = new HandlerThread("receiver-transport");
        thread.start();
        io = new Handler(thread.getLooper());
        wake =
                getSystemService(PowerManager.class)
                        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ddpocket:receiver");
        wake.setReferenceCounted(false);
        getSystemService(NotificationManager.class)
                .createNotificationChannel(
                        new NotificationChannel(
                                CHANNEL, "Receiver survey", NotificationManager.IMPORTANCE_LOW));
    }

    void foreground(boolean gps, String status) {
        PendingIntent open =
                PendingIntent.getActivity(
                        this,
                        0,
                        new Intent(this, session != null && session.optBoolean("radio", true)
                                ? LoRaSurveyActivity.class : CommandActivity.class),
                        PendingIntent.FLAG_IMMUTABLE);
        Notification n =
                new Notification.Builder(this, CHANNEL)
                        .setSmallIcon(R.drawable.pocket_mark)
                        .setContentTitle("DD Pocket receiver survey")
                        .setContentText(status)
                        .setContentIntent(open)
                        .setOngoing(true)
                        .setOnlyAlertOnce(true)
                        .build();
        int type =
                android.os.Build.VERSION.SDK_INT >= 34
                        ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                        : 0;
        if (gps
                && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                        == PackageManager.PERMISSION_GRANTED)
            type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION;
        startForeground(44, n, type);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int id) {
        startedForSurvey = true;
        boolean gps =
                intent != null && intent.getBooleanExtra("gps", false)
                        || getSharedPreferences(PREF, 0).getBoolean("gps", false);
        foreground(gps, "Checking local receiver state");
        io.post(
                () -> {
                    try {
                        handle(intent, id);
                    } catch (Exception e) {
                        fail();
                    }
                });
        return START_STICKY;
    }

    private long mono() {
        return SystemClock.elapsedRealtime();
    }

    private double now() {
        return System.currentTimeMillis() / 1000.0;
    }

    private int boot() {
        return android.provider.Settings.Global.getInt(getContentResolver(), "boot_count", -1);
    }

    private void handle(Intent i, int startId) throws Exception {
        String op = i == null ? "restore" : i.getAction();
        String roundOwner = i == null ? "" : i.getStringExtra("round_owner");
        String ticket = i == null ? null : i.getStringExtra("round_ticket");
        if (roundOwner == null) roundOwner = "";
        if ("start".equals(op) && !roundOwner.isEmpty()) {
            SharedPreferences p = Rounds.prefs(this);
            String run = p.getString("id", "");
            boolean ticketed = p.getBoolean("sweep", false) || p.getBoolean("continuous", false);
            // A delayed command from a superseded attempt cannot open or replace a receiver.
            if (!roundOwner.equals(run) || ((ticketed || ticket != null)
                    && !FieldCaptureService.ReceiverLease.matches(run, p.getString("usbTicket", ""), roundOwner, ticket))) {
                if (session == null && !temporary) stopSelfResult(startId);
                return;
            }
        }
        if ("stopRound".equals(op) && temporary) {
            // A cycle that never acquired the radio cannot stop an independent temporary owner.
            return;
        }
        boolean automatic = i != null && i.getBooleanExtra("automatic", false);
        if (temporary && (automatic || "attachment".equals(op))) {
            stopSelf();
            return;
        }
        if (temporary) {
            if ("start".equals(op) && !roundOwner.isEmpty() && !i.getBooleanExtra("radio",true)){
                Rounds.prefs(this).edit().putBoolean("gap",true)
                        .putString("usbNote","GPS unavailable · independent USB receiver active").apply();
                FieldCaptureService.receiverReply(this, roundOwner, ticket, 0);
                return;
            }
            if (!"start".equals(op) && !"restore".equals(op)) return;
            endTemporary();
        }
        if (session == null) {
            JSONArray existing =
                    db.queryJson(
                            "SELECT body FROM receiver_run WHERE ended IS NULL ORDER BY started"
                                + " DESC LIMIT 1");
            if (existing.length() > 0) {
                session = existing.getJSONObject(0);
                loadCounters();
                reconcile();
                deadline = session.optLong("deadline_elapsed");
                paused = session.optBoolean("paused");
                if (session.optInt("boot", -2) != boot() || deadline <= mono()) {
                    finish("interrupted", "Previous process ended before its final receipt");
                    return;
                }
                if ("stopRound".equals(op) && !roundOwner.isEmpty() && roundOwner.equals(session.optString("round_owner"))) {
                    finish("stopped","Coverage cycle ended");
                    return;
                }
                if (!paused) state("opening", "Service restarted · gap in observation");
                beginInputs();
            }
        }
        if ("start".equals(op) && session == null) {
            if (automatic) {
                ReceiverUsb host = new ReceiverUsb(this);
                UsbDevice attached = host.find(i.getIntExtra("device", -1));
                if (host.radios.size() != 1 || !host.hasGrant(attached)
                        || !RememberedRadio.matches(this, attached) || Rounds.active(this)
                        || HomeReceiver.pending(HomeReceiver.prefs(this))) {
                    stopSelf();
                    return;
                }
            }
            int length = i.getIntExtra("seconds", 0);
            String label = i.getStringExtra("antenna");
            if (length < 15
                    || length > 3600
                    || label == null
                    || !label.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,39}")) {
                stopSelf();
                return;
            }
            deadline = mono() + length * 1000L;
            selected = i.getIntExtra("device", -1);
            boolean gps = i.getBooleanExtra("gps", false), radio = i.getBooleanExtra("radio", true);
            if (!radio && !gps) {
                stopSelf();
                return;
            }
            session =
                    new JSONObject()
                            .put("id", UUID.randomUUID().toString().replace("-", ""))
                            .put("native", true)
                            .put("receiver_model", Build.MODEL)
                            .put("receiver_manufacturer", Build.MANUFACTURER)
                            .put("capture_product_commit", BuildConfig.PRODUCT_COMMIT)
                            .put("started", now())
                            .put("seconds", length)
                            .put("gps", gps ? 1 : 0)
                            .put(GnssEvidence.KEY, gps && GnssEvidence.selected(this))
                            .put("radio", radio)
                            .put("antenna", label)
                            .put("packets", 0)
                            .put("segments", 0)
                            .put("ended", JSONObject.NULL)
                            .put("boot", boot())
                            .put("deadline_elapsed", deadline)
                            .put("state", "opening")
                            .put("selected", selected);
            if (automatic) session.put("automatic", true).put("expected_node", RememberedRadio.node(this));
            if (i.hasExtra("home_request")) session.put("home_request",i.getStringExtra("home_request"));
            if (!roundOwner.isEmpty()) {
                session.put("round_owner",roundOwner);
                CycleCoverage.link(db,roundOwner,session.getString("id"),"USB / GPS");
            }
            loadCounters();
            state("opening", automatic ? "Remembered USB radio attached" : "Operator started receiver survey");
            beginInputs();
        } else if (session != null && "stopRound".equals(op) && !roundOwner.isEmpty()
                && roundOwner.equals(session.optString("round_owner"))) {
            finish("stopped","Coverage cycle ended");
            return;
        } else if (session != null && "start".equals(op) && !roundOwner.isEmpty()
                && !roundOwner.equals(session.optString("round_owner"))) {
            Rounds.prefs(this).edit().putString("usbNote","Existing receiver survey retains USB and its selected GPS settings").apply();
        } else if (session != null
                && i != null
                && session.getString("id").equals(i.getStringExtra("sid"))) {
            if ("stop".equals(op)) {
                finish("stopped", "Operator stopped and saved");
                return;
            }
            if ("pause".equals(op)) {
                paused = true;
                session.put("paused", true);
                releaseLink();
                dropGps();
                if (wake.isHeld()) wake.release();
                state("paused", "Operator paused USB and GPS");
            }
            if ("resume".equals(op) && paused) {
                paused = false;
                session.put("paused", false);
                state("opening", "Operator resumed");
                beginInputs();
            }
            if ("authorize".equals(op)) {
                selected = i.getIntExtra("device", selected);
                session.put("selected", selected);
                nextOpen = 0;
            }
        }
        if (session == null) {
            stopSelf();
            return;
        }
        if (!quitting && !temporary && !roundOwner.isEmpty() && "start".equals(op)) {
            boolean ours = roundOwner.equals(session.optString("round_owner"));
            FieldCaptureService.receiverReply(this, roundOwner, ticket, ours ? deadline : 0);
        }
        io.removeCallbacks(loop);
        io.post(loop);
    }

    private void loadCounters() throws JSONException {
        JSONObject h = session.optJSONObject("usb_health");
        if (h == null) h = new JSONObject();
        counts = h.optJSONObject("counts");
        if (counts == null) counts = new JSONObject();
        last = h.optJSONObject("last");
        if (last == null) last = new JSONObject();
        session.put("usb_health", h.put("counts", counts).put("last", last));
        selected = session.optInt("selected", -1);
    }

    private void reconcile() throws JSONException {
        String sid = session.getString("id");
        int packets = 0, fixes = 0;
        Map<String, Integer> classes = new HashMap<>();
        try (android.database.Cursor rows =
                db.getReadableDatabase()
                        .rawQuery(
                                "SELECT kind,row FROM session_event WHERE sid=? AND kind IN"
                                    + " ('packet','fix') ORDER BY seq",
                                new String[] {sid})) {
            while (rows.moveToNext()) {
                JSONObject e = new JSONObject(rows.getString(1));
                double t = e.optDouble("time");
                if (rows.getString(0).equals("fix")) {
                    fixes++;
                    last.put("gps", t);
                } else {
                    packets++;
                    String k = e.optString("class");
                    classes.put(k, classes.getOrDefault(k, 0) + 1);
                    last.put("packet", t);
                    if (k.equals("fresh")) last.put("fresh_rf", t);
                }
            }
        }
        for (Map.Entry<String, Integer> e : classes.entrySet())
            counts.put("packet_" + e.getKey(), e.getValue());
        session.put("packets", packets);
        counts.put("gps_fixes", fixes);
        if (session.optBoolean(GnssEvidence.KEY)) {
            try (android.database.Cursor extra = db.getReadableDatabase().rawQuery(
                    "SELECT kind,count(*) FROM session_event WHERE sid=? AND kind IN ('gnss','nmea') GROUP BY kind",
                    new String[]{sid})) {
                while (extra.moveToNext()) counts.put(extra.getString(0)+"_events", extra.getLong(1));
            }
        }
    }

    private void count(String key, long n) throws JSONException {
        counts.put(key, counts.optLong(key) + n);
    }

    private void beginInputs() throws Exception {
        boolean gps = session.optInt("gps") == 1;
        getSharedPreferences(PREF, 0).edit().putBoolean("gps", gps).apply();
        if (paused) return;
        if (!wake.isHeld()) wake.acquire(Math.max(1, deadline - mono() + 2000));
        if (!gps || listener != null) return;
        listener =
                new LocationListener() {
                    @Override
                    public void onLocationChanged(Location l) {
                        if (session == null || paused || quitting) return;
                        try {
                            long age =
                                    SystemClock.elapsedRealtimeNanos()
                                            - l.getElapsedRealtimeNanos();
                            if (!"gps".equals(l.getProvider())
                                    || !l.hasAccuracy()
                                    || age < 0
                                    || age > 600_000_000_000L) return;
                            JSONObject v =
                                    new JSONObject()
                                            .put("lat", l.getLatitude())
                                            .put("lon", l.getLongitude())
                                            .put("accuracy_m", l.getAccuracy())
                                            .put("provider", l.getProvider())
                                            .put("mock", l.isMock())
                                            .put("time", now() - age / 1e9);
                            if (!RfEvidence.validFix(v)) return;
                            JSONObject record = v;
                            if (session.optBoolean(GnssEvidence.KEY)) {
                                record = new JSONObject(v.toString());
                                try {record.put("platform_fix", GnssEvidence.fix(l));}
                                catch (RuntimeException | JSONException unavailable) {record.put("platform_fix_incomplete",true);}
                            }
                            db.journal(session.getString("id"), "fix", RfEvidence.ms(v, "time"), record);
                            fix = v;
                            ReceiverContext.position(session.optString("round_owner"),
                                    l.getElapsedRealtimeNanos() / 1_000_000L, l.getAccuracy());
                            last.put("gps", v.getDouble("time"));
                            count("gps_fixes", 1);
                        } catch (Exception e) {
                            fail();
                        }
                    }
                };
        try {
            locations.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER, 3000, 0, listener, thread.getLooper());
        } catch (RuntimeException e) {
            listener = null;
            receipt("gps_unavailable", "GPS permission or provider unavailable");
            return;
        }
        if (session.optBoolean(GnssEvidence.KEY) && !temporary) {
            originals = new GnssEvidence(locations, io, this::gpsSource);
            session.put("gps_source_status", originals.start());
        }
    }

    private void gpsSource(String kind, long received, JSONObject data) {
        if (originals == null || session == null || paused || quitting || temporary) return;
        try {
            if (data == null) {
                count(kind+"_errors",1);
                receipt(kind+"_incomplete","Receiver source record unavailable");
                return;
            }
            db.journal(session.getString("id"), kind, received, data.put("callback_ms",received));
            count(kind+"_events",1);
            last.put(kind,received/1000.);
        } catch (Exception error) { fail(); }
    }

    private void dropGps() {
        if (originals != null) { originals.stop(); originals = null; }
        if (listener != null) {
            try {
                locations.removeUpdates(listener);
            } catch (RuntimeException ignored) {
            }
            listener = null;
        }
        fix = null;
    }

    private void receipt(String status, String detail) throws JSONException {
        if (temporary) return;
        db.journal(
                session.getString("id"),
                "receipt",
                System.currentTimeMillis(),
                new JSONObject().put("time", now()).put("state", status).put("detail", detail));
    }

    private void state(String state, String detail) throws JSONException {
        if (!state.equals(session.optString("state"))
                || !detail.equals(session.optString("detail"))) receipt(state, detail);
        session.put("state", state).put("detail", detail);
        publish();
    }

    private void publish() throws JSONException {
        session.put("heartbeat", now());
        if (!temporary) db.receiver(session);
        else MeshPulse.temporaryState(new JSONObject(session.toString()));
        if (awareness != null)
            awareness.receiverState(
                    session.optString("state") + " · " + session.optString("detail"));
        nextPublish = mono() + 2500;
    }

    private void open() throws Exception {
        List<UsbDevice> found = radios(usb);
        UsbDevice d = null;
        for (UsbDevice v : found) if (v.getDeviceId() == selected) d = v;
        if (d == null
                && found.size() == 1
                && (selected < 0 || session.optBoolean("automatic")
                        || !session.optString("node").isEmpty())) d = found.get(0);
        if (d == null || !usb.hasPermission(d)) {
            state(
                    session.optInt("segments") > 0 ? "disconnected" : "awaiting_usb",
                    d == null
                            ? "Waiting for one selected DDM1"
                            : "Android USB permission required");
            return;
        }
        if (session.optBoolean("automatic")
                && (found.size() != 1 || !RememberedRadio.matches(this, d)
                        || !session.optString("expected_node").equals(RememberedRadio.node(this)))) {
            finish("wrong_radio", "Automatic survey canceled · check remembered USB radio");
            return;
        }
        if (!temporary && !session.has("round_owner") && !session.optBoolean("automatic"))
            openedFingerprint = RememberedRadio.fingerprint(d);
        control = null;
        data = null;
        input = null;
        output = null;
        for (int k = 0; k < d.getInterfaceCount(); k++) {
            UsbInterface f = d.getInterface(k);
            if (f.getId() == 0) control = f;
            if (f.getId() == 1) data = f;
        }
        if (control == null || data == null) throw new IOException("Unsupported interfaces");
        for (int k = 0; k < data.getEndpointCount(); k++) {
            UsbEndpoint e = data.getEndpoint(k);
            if (e.getType() != UsbConstants.USB_ENDPOINT_XFER_BULK) continue;
            if (e.getAddress() == 0x82) input = e;
            if (e.getAddress() == 1) output = e;
        }
        if (input == null || output == null) throw new IOException("Unsupported endpoints");
        link = usb.openDevice(d);
        if (link == null) throw new IOException("Open failed");
        controlClaimed = link.claimInterface(control, false);
        dataClaimed = controlClaimed && link.claimInterface(data, false);
        if (!dataClaimed) throw new IOException("USB interfaces busy");
        byte[] coding = {(byte) 0x00, (byte) 0xc2, 1, 0, 0, 0, 8};
        if (link.controlTransfer(0x21, 0x20, 0, 0, coding, 7, 1500) != 7
                || link.controlTransfer(0x21, 0x22, 3, 0, null, 0, 1500) < 0)
            throw new IOException("CDC setup failed");
        frames = new MeshWire.Framer();
        incomingNodes.clear();
        early.clear();
        candidateNode = "";
        candidateFirmware = "";
        fastErrors = 0;
        deviceId = d.getDeviceId();
        nonce = 1 + random.nextInt(1_000_000_000);
        handshakeStarted = mono();
        segmentStarted = System.currentTimeMillis();
        write(new byte[] {(byte) 0x94, (byte) 0x94, (byte) 0x94, (byte) 0x94});
        write(MeshWire.control(3, (int) nonce));
        count("handshakes_requested", 1);
        state("handshake", "CDC ready · awaiting matching configuration nonce");
    }

    private void write(byte[] data) throws IOException {
        if (link.bulkTransfer(output, data, data.length, 1500) != data.length)
            throw new IOException("USB write failed");
    }

    private void releaseLink() {
        RememberedRadio.verified("", "");
        openedFingerprint = "";
        if (link != null) {
            try {
                if ("listening".equals(session.optString("state"))) write(MeshWire.control(4, 1));
            } catch (Exception ignored) {
            }
            try {
                if (dataClaimed) link.releaseInterface(data);
                if (controlClaimed) link.releaseInterface(control);
            } catch (RuntimeException ignored) {
            }
            link.close();
            link = null;
            dataClaimed = false;
            controlClaimed = false;
        }
        incomingNodes.clear();
        early.clear();
    }

    private void frame(byte[] raw) throws Exception {
        MeshWire.Frame f;
        try {
            f = MeshWire.parse(raw);
        } catch (IOException invalid) {
            count("decode_errors", 1);
            return;
        }
        count("frames", 1);
        last.put("frame", now());
        if (f.queueStatus && "listening".equals(session.optString("state"))
                && health.queueStatus(mono())) {
            count("usb_replies", 1);
            last.put("usb_reply", now());
            session.put("detail", "Radio verified · USB responding");
        }
        if (f.kind == 4) {
            count("node_info_frames", 1);
            if (!temporary && f.cachedNode != null) {
                if ("listening".equals(session.optString("state"))) cacheNode(f.cachedNode);
                else if (incomingNodes.size() < 4096)
                    incomingNodes.put(f.cachedNode.getString("node"), f.cachedNode);
                else count("node_cache_overflow", 1);
            }
        }
        if (f.kind == 8) {
            throw new IOException("Radio reported restart");
        }
        if (f.kind == 3 && f.node > 0 && f.node <= 0xffffffffL) candidateNode = String.format(Locale.ROOT, "!%08x", f.node);
        if (f.kind == 13 && !f.firmware.isEmpty()) candidateFirmware = f.firmware;
        if (f.kind == 7
                && f.nonce == nonce
                && session.optString("state").equals("handshake")
                && !candidateNode.isEmpty()) {
            String expected = session.optString("node", session.optString("expected_node"));
            if (!RememberedRadio.acceptsNode(expected, candidateNode)) {
                finish("wrong_radio", "Receiver identity did not match · check the connected radio");
                return;
            }
            session.put("node", candidateNode)
                    .put("firmware", candidateFirmware)
                    .put("segments", session.optInt("segments") + 1);
            if (!temporary && !session.optBoolean("automatic") && !session.has("round_owner"))
                RememberedRadio.verified(session.getString("id"), openedFingerprint);
            last.remove("usb_reply");
            state("listening", "Configuration nonce and radio identity verified");
            health.connected(mono());
            for (JSONObject n : incomingNodes.values()) cacheNode(n);
            incomingNodes.clear();
            for (JSONObject row : early) packet(row, 0);
            early.clear();
            return;
        }
        if (f.packet != null && f.packet.has("source")) {
            f.packet.put("time", now()).put("arrival_phase", session.optString("state"));
            if ("listening".equals(session.optString("state")))
                packet(f.packet, SystemClock.elapsedRealtimeNanos());
            else if (early.size() < 512) early.add(f.packet);
            else count("handshake_packet_overflow", 1);
        }
    }

    private void cacheNode(JSONObject node) throws JSONException {
        String receiver = session.optString("node");
        if (receiver.isEmpty()) return;
        db.getWritableDatabase()
                .execSQL(
                        "INSERT INTO mesh_node VALUES(?,?,?,?,?,?) ON CONFLICT(receiver,node) DO"
                            + " UPDATE SET"
                            + " long_name=coalesce(nullif(excluded.long_name,''),mesh_node.long_name),short_name=coalesce(nullif(excluded.short_name,''),mesh_node.short_name),updated=excluded.updated",
                        new Object[] {
                            receiver,
                            node.getString("node"),
                            node.optString("long_name"),
                            node.optString("short_name"),
                            System.currentTimeMillis(),
                            "Radio node database"
                        });
    }

    private void packet(JSONObject p, long arrivalNanos) throws Exception {
        p.put("receiver_node", session.optString("node"));
        String sid = session.getString("id");
        MeshWire.classify(
                p,
                session.getString("node"),
                p.getDouble("time"),
                segmentStarted / 1000.,
                session.optInt("gps") == 1,
                fix);
        JSONObject event;
        if (temporary) {
            event = RfEvidence.packet(p.put("seq", ++volatileSeq), sid).put("temporary_usb", true);
        } else {
            android.database.sqlite.SQLiteDatabase sql = db.getWritableDatabase();
            sql.beginTransaction();
            try {
                long seq = db.journal(sid, "packet", RfEvidence.ms(p, "time"), p);
                event = RfEvidence.packet(p.put("seq", seq), sid);
                db.add(event);
                sql.setTransactionSuccessful();
            } finally {
                sql.endTransaction();
            }
        }
        if (awareness != null && "fresh".equals(event.optString("class")) && event.has("rssi"))
            awareness.received(event);
        count("packet_" + p.getString("class"), 1);
        last.put("packet", p.getDouble("time"));
        if ("fresh".equals(p.getString("class"))) last.put("fresh_rf", p.getDouble("time"));
        session.put("packets", session.optLong("packets") + 1);
        MeshPulse.accepted(event, arrivalNanos);
    }

    private void readUsb() throws Exception {
        if (link == null) {
            if (mono() >= nextOpen) {
                nextOpen = mono() + 3000;
                open();
            }
            return;
        }
        if ("handshake".equals(session.optString("state"))
                && mono() - handshakeStarted > 60000)
            throw new IOException("Handshake timed out");
        if ("listening".equals(session.optString("state"))) {
            switch (health.poll(mono())) {
                case SEND:
                    // Empty heartbeat only. Nonce 1 would request an over-air node broadcast.
                    write(MeshWire.control(7, 0));
                    count("client_heartbeats", 1);
                    session.put("detail", "Checking USB response…");
                    break;
                case REOPEN:
                    count("usb_timeouts", 1);
                    throw new IOException("Two USB checks unanswered · reopening receiver");
                default:
                    break;
            }
        }
        long began = mono();
        int n = link.bulkTransfer(input, buffer, buffer.length, 220);
        if (n > 0) {
            fastErrors = 0;
            count("usb_bytes", n);
            last.put("bytes", now());
            frames.accept(
                    buffer,
                    n,
                    raw -> {
                        if (!quitting && link != null) frame(raw);
                    });
        } else {
            count("empty_reads", 1);
            if (mono() - began < 40) fastErrors++;
            else fastErrors = 0;
            if (fastErrors > 5) throw new IOException("Repeated immediate USB read failures");
            if (mono() >= nextAttachCheck) {
                nextAttachCheck = mono() + 2000;
                if (radios(usb).stream().noneMatch(d -> d.getDeviceId() == deviceId))
                    throw new IOException("USB detached");
            }
        }
    }

    final Runnable loop =
            new Runnable() {
                public void run() {
                    if (quitting || session == null) return;
                    try {
                        if (mono() >= deadline) {
                            boolean enough =
                                    session.optBoolean("radio", true)
                                            ? counts.optInt("packet_fresh") > 0
                                            : counts.optInt("gps_fixes") > 0;
                            finish(
                                    enough
                                            ? ("listening".equals(session.optString("state"))
                                                            || !session.optBoolean("radio")
                                                    ? "complete"
                                                    : "partial")
                                            : "insufficient",
                                    "Bounded survey window ended");
                            return;
                        }
                        if (mono() >= nextPublish) {
                            Intent power =
                                    registerReceiver(
                                            null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                            int level = FieldPower.level(power);
                            if (level >= 0) {
                                session.put("battery_percent", level);
                                if (FieldPower.critical(power)) {
                                    finish(
                                            "partial",
                                            temporary
                                                    ? "Critical battery · passive receiver stopped"
                                                    : "Critical handset battery · survey saved");
                                    return;
                                }
                                session.put("battery_warning", FieldPower.low(power));
                            }
                            publish();
                            if (!temporary)
                                foreground(
                                        session.optInt("gps") == 1,
                                        session.optString("state")
                                                + " · "
                                                + session.optLong("packets")
                                                + " packet receipts"
                                                + (FieldPower.low(power) ? " · low battery" : ""));
                        }
                        if (!paused && session.optBoolean("radio", true)) {
                            try {
                                readUsb();
                            } catch (IOException | SecurityException e) {
                                releaseLink();
                                count("usb_interruptions", 1);
                                nextOpen = mono() + 3500;
                                state(
                                        "disconnected",
                                        e instanceof SecurityException
                                                ? "USB permission unavailable"
                                                : e.getMessage());
                            }
                        } else if (!paused && !session.optString("state").equals("collecting"))
                            state("collecting", "Independent receiver GPS");
                        if (!quitting) io.postDelayed(this, link == null ? 350 : 5);
                    } catch (Exception e) {
                        fail();
                    }
                }
            };

    private void finish(String outcome, String detail) throws Exception {
        if (quitting) return;
        if (temporary) {
            if (awareness != null) awareness.receiverState(outcome + " · " + detail);
            endTemporary();
            return;
        }
        quitting = true;
        releaseLink();
        dropGps();
        if (wake.isHeld()) wake.release();
        android.database.sqlite.SQLiteDatabase sql = db.getWritableDatabase();
        boolean queued;
        sql.beginTransaction();
        try {
            session.put("ended", now());
            state(outcome, detail);
            queued = SurveyExports.recordCompletion(this, db, session.getString("id"), "receiver");
            sql.setTransactionSuccessful();
        } finally {
            sql.endTransaction();
        }
        if (queued) SurveyExports.schedule(this);
        stopSelf();
    }

    private void fail() {
        try {
            if (session != null && !quitting)
                finish("failed", "Local receiver or journal failure · partial rows retained");
        } catch (Exception ignored) {
        }
        stopSelf();
    }

    @Override
    public void onDestroy() {
        if (startedForSurvey) getSharedPreferences(PREF, 0).edit().remove("gps").apply();
        io.post(
                () -> {
                    io.removeCallbacks(loop);
                    releaseLink();
                    dropGps();
                    if (wake.isHeld()) wake.release();
                    db.close();
                    thread.quitSafely();
                });
        EnvironmentEngine.get(this).detach(this, null);
        super.onDestroy();
    }
}
