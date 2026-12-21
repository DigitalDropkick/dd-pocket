package com.digitaldropkick.pocket;

import android.annotation.SuppressLint;
import android.app.*;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.*;
import android.os.*;

import org.json.*;

import java.util.*;

@SuppressLint("MissingPermission")
public final class FieldCaptureService extends Service {
    static final String PREF = "rf-runtime", CHANNEL = "rf-observation";
    static volatile boolean observing;
    final Handler main = new Handler(Looper.getMainLooper());
    HandlerThread thread;
    Handler io;
    RfLedger db;
    PowerManager.WakeLock wake;
    SharedPreferences prefs;
    final Map<String, Slot> runs = new LinkedHashMap<>();
    BluetoothLeScanner scanner;
    ScanCallback full, filtered;
    ManagedWifi wifiDiscovery;
    final SweepReconnect reconnect = new SweepReconnect();
    long nextWifiScan;
    PhoneBluetooth phone;
    private Slot pausedBle;
    private CoverageOutbox outbox;
    private final Map<String, CaptureMetrics> metrics = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<JSONObject, Long> callbackTicks = new IdentityHashMap<>();
    long loraEnd, lease;
    String loraId = "";
    boolean restored, closing, locationForeground;
    private SharedPreferences round;
    private RoundNative nativeSlot;
    private final SweepHealth sweepHealth = new SweepHealth();
    private HomeTrialController homeTrial;
    boolean cycleInUse(){return roundOwnsReceivers();}
    boolean guidedRound(){return roundOwnsReceivers() && round.getBoolean("guided",false);}
    private String locationChoice="";
    private boolean roundOwnsReceivers() { return !round.getString("id", "").isEmpty(); }
    // Android scanner callbacks run on the main looper. A completion enqueues its final batch
    // first.
    private final ArrayList<JSONObject> pendingRows = new ArrayList<>();
    private final Runnable flushRows = this::flush;
    private static final int BATCH_SIZE = 64, MAX_QUEUED_BATCHES = 8;
    private final java.util.concurrent.atomic.AtomicInteger queuedBatches =
            new java.util.concurrent.atomic.AtomicInteger();
    static final String[] TYPES = {RfEvidence.BLE, RfEvidence.WIFI, PhoneBluetooth.CLASSIC};

    static final class Slot {
        String source, id, detail = "Awaiting scanner";
        long start, end, last, boot;
        int seconds, retries;
        boolean ready, balancedRequested, contextRequested, meshRequested, balancedRegistration;
        ReceiverContext context;
        final CaptureMetrics capture;
        BleWindow window;
        Boolean interactive;
        long nextCheck, scanCallbackTick;

        Slot(String source, String id, long start, long end, int seconds, long boot) {
            this.source = source;
            this.id = id;
            this.start = start;
            this.end = end;
            this.seconds = seconds;
            this.boot = boot;
            this.capture = new CaptureMetrics(source, id, start);
        }
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences(PREF, 0);
        round = Rounds.prefs(this);
        nativeSlot = new RoundNative(this);
        homeTrial = new HomeTrialController(this);
        thread = new HandlerThread("rf-journal");
        thread.start();
        io = new Handler(thread.getLooper());
        db = new RfLedger(this, false);
        outbox = new CoverageOutbox(prefs, db);
        io.post(() -> { if (!outbox.retry("")) fault(); });
        EnvironmentEngine.get(this).attach(this, null);
        wake =
                getSystemService(PowerManager.class)
                        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ddpocket:field-survey");
        wake.setReferenceCounted(false);
        getSystemService(NotificationManager.class)
                .createNotificationChannel(
                        new NotificationChannel(
                                CHANNEL, "Field observations", NotificationManager.IMPORTANCE_LOW));
    }

    void notification(String msg) {
        PendingIntent open =
                PendingIntent.getActivity(
                        this,
                        0,
                        new Intent(this, CommandActivity.class),
                        PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b =
                new Notification.Builder(this, CHANNEL)
                        .setSmallIcon(R.drawable.pocket_mark)
                        .setContentTitle("DD Pocket observations")
                        .setContentText(msg)
                        .setOnlyAlertOnce(true)
                        .setOngoing(true)
                        .setContentIntent(open);
        if (!runs.isEmpty() || roundOwnsReceivers())
            b.addAction(
                    0,
                    "Stop and save",
                    PendingIntent.getService(
                            this,
                            1,
                            new Intent(this, FieldCaptureService.class).setAction("stopAndroid"),
                            PendingIntent.FLAG_IMMUTABLE));
        int type = Build.VERSION.SDK_INT >= 34 ? android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE : 0;
        if (locationForeground && checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
                == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            try {
                startForeground(33, b.build(), type | android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
                return;
            } catch (SecurityException restricted) { /* A background restart can lose while-in-use access. */ }
        }
        startForeground(33, b.build(), type);
    }

    long boot() {
        return android.provider.Settings.Global.getInt(getContentResolver(), "boot_count", -1);
    }

    @Override
    public int onStartCommand(Intent i, int flags, int start) {
        locationForeground =
                runs.containsKey(RfEvidence.WIFI)
                        || !prefs.getString("id/" + RfEvidence.WIFI, "").isEmpty()
                        || (i != null
                                && (HomeTrial.START.equals(i.getAction()) || Rounds.ACTION.equals(i.getAction()) || ("observe".equals(i.getAction())
                                && i.getBooleanExtra("wifi", false))));
        notification("Checking collector state");
        if (!restored) {
            restored = true;
            boolean interruptedGuide=guidedRound();
            if (roundOwnsReceivers()) round.edit().putBoolean("gap",true).apply();
            for (String key : prefs.getAll().keySet()) {
                if (key.startsWith("finish/")) io.post(() -> finishRecorded(key));
            }
            for (String src : TYPES) {
                String saved = prefs.getString("id/" + src, "");
                if (saved.isEmpty()) continue;
                Slot slot =
                        new Slot(
                                src,
                                saved,
                                prefs.getLong("start/" + src, 0),
                                prefs.getLong("end/" + src, 0),
                                prefs.getInt("seconds/" + src, 0),
                                prefs.getLong("boot/" + src, -1));
                slot.balancedRequested = prefs.getBoolean(BleWindow.BALANCED + "/" + src, false);
                slot.contextRequested = prefs.getBoolean(ReceiverContext.OPTION + "/" + src, false);
                slot.meshRequested = prefs.getBoolean(BleWindow.MESH + "/" + src, false);
                runs.put(src, slot);
                if (slot.boot != boot()
                        || slot.end <= SystemClock.elapsedRealtime()
                        || src.equals(PhoneBluetooth.CLASSIC) || interruptedGuide) end(src, "interrupted");
                else {
                    begin(slot, true);
                }
            }
            if(interruptedGuide)finishRounds("Service restarted · observation gap");
        }
        String op = i == null ? "" : i.getAction();
        int seconds = i == null ? 0 : i.getIntExtra("seconds", 0);
        if ("observe".equals(op)||Rounds.ACTION.equals(op))locationChoice=i.getStringExtra("locationChoice");
        if (Rounds.ACTION.equals(op)) {
            if (roundOwnsReceivers() && !Rounds.active(this)) advanceRounds(SystemClock.elapsedRealtime(),
                    registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED)));
            startRounds(i,null);
        }
        if(HomeTrial.START.equals(op) || HomeTrial.PAUSE.equals(op) || HomeTrial.ABORT.equals(op))homeTrial.command(i);
        if ("stopAndroid".equals(op) || (Rounds.STOP.equals(op) && (!i.hasExtra("sweepStop")
                || (round.getBoolean("sweep",false) && StationMode.stopMatches(round.getString("id",""),
                        round.getBoolean(StationMode.KEY,false),round.getString(StationMode.SERIES,""),
                        i.getStringExtra("sweepStop"),i.getStringExtra("series"))))))
            finishRounds("Stopped and saved");
        if ("stopAndroid".equals(op)) {
            for (String src : new ArrayList<>(runs.keySet())) end(src, "stopped");
        }
        if ("extend".equals(op) && !roundOwnsReceivers()) {
            Slot slot = runs.get(i.getStringExtra("source"));
            if (slot != null && slot.id.equals(i.getStringExtra("sid"))
                    && (RfEvidence.BLE.equals(slot.source) || RfEvidence.WIFI.equals(slot.source))) {
                int add = Coverage.extension(slot.end, SystemClock.elapsedRealtime(), slot.seconds);
                if (add > 0 && slot.seconds == i.getIntExtra("duration", -1)) {
                    slot.seconds += add;
                    slot.end += add * 1000L;
                    int duration = slot.seconds;
                    prefs.edit().putLong("end/"+slot.source, slot.end)
                            .putInt("seconds/"+slot.source, duration).apply();
                    io.post(() -> {
                        try {
                            db.getWritableDatabase().execSQL(
                                "UPDATE field_run SET duration=? WHERE id=? AND ended IS NULL",
                                new Object[]{duration,slot.id});
                        } catch (RuntimeException failed) { fault(); }
                    });
                }
            }
        }
        if ("stopSource".equals(op)) {
            Slot selected = runs.get(i.getStringExtra("source"));
            if (selected != null && (!i.hasExtra("sid") || selected.id.equals(i.getStringExtra("sid")))) {
                if (roundOwnsReceivers()) finishRounds("Stopped and saved");
                else end(selected.source, "stopped");
            }
        }
        if ("observe".equals(op) && !roundOwnsReceivers()
                && Arrays.asList(30, 120, 300, 900, 1800, 3600).contains(seconds)) {
            if (i.getBooleanExtra("ble", false) && !runs.containsKey(PhoneBluetooth.CLASSIC))
                add(RfEvidence.BLE, seconds, i.getBooleanExtra(BleWindow.BALANCED, false),
                        i.getBooleanExtra(ReceiverContext.OPTION, false),
                        i.getBooleanExtra(BleWindow.MESH, false));
            if (i.getBooleanExtra("wifi", false)) add(RfEvidence.WIFI, seconds);
            if (i.getBooleanExtra("classic", false) && !runs.containsKey(RfEvidence.BLE))
                add(PhoneBluetooth.CLASSIC, 30);
        }
        if ("lora".equals(op) && seconds >= 15 && seconds <= 3600) {
            loraId = i.getStringExtra("sid");
            loraEnd = SystemClock.elapsedRealtime() + seconds * 1000L;
        }
        if ("releaseLoRa".equals(op)) loraEnd = 0;
        main.removeCallbacks(tick);
        tick.run();
        return START_STICKY;
    }

    void startGuidedRound(JSONObject segment) throws JSONException {
        int minutes=HomeTrial.SECONDS[segment.getInt("stage")]/60;
        Intent options=new Intent().putExtra("cycle",minutes).putExtra("minutes",minutes)
                .putExtra("classic",segment.optBoolean("classic",false)).putExtra("gps",true).putExtra("antenna","handset");
        locationChoice=new JSONObject().put("site","Home").put("auto",false).toString();
        startRounds(options,segment);
    }

    private void startRounds(Intent i,JSONObject guided) {
        int cycle=i.getIntExtra("cycle",0), total=i.getIntExtra("minutes",0);
        if ((guided==null && !Rounds.valid(cycle,total)) || roundOwnsReceivers()) return;
        if (!runs.isEmpty()) {
            round.edit().putString("outcome","An independent Android recording is active. Finish it before starting cycles.").apply();
            return;
        }
        if (FieldPower.critical(registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED)))) {
            round.edit().putString("outcome","Battery too low to start coverage cycles").apply();
            return;
        }
        long now=SystemClock.elapsedRealtime();
        boolean useRoot=i.getBooleanExtra("root",false);
        String profile=i.hasExtra("rootProfile")?i.getStringExtra("rootProfile"):BeaconPlan.QUICK.id;
        boolean localRoot = useRoot && i.getBooleanExtra("localRoot",false);
        boolean custom = localRoot && profile != null && profile.startsWith("custom-");
        if(custom) {
            try { cycle=RoundNative.cycleMinutes(cycle,profile); }
            catch(IllegalArgumentException bad) { round.edit().putString("outcome",bad.getMessage()).apply(); return; }
            if(total!=0 && total<cycle) { round.edit().putString("outcome","Recording is shorter than the requested Wi-Fi pass and recovery window").apply(); return; }
        }
        if(useRoot && !custom && BeaconPlan.fromId(profile)==null){
            round.edit().putString("outcome","Root cycle blocked · choose a supported listening time").apply();
            return;
        }
        boolean sweep=i.getBooleanExtra("sweep",false) && guided==null;
        if (sweep) {
            nativeSlot.reconcileIdle();
            if (i.getBooleanExtra("onePass",false)) total=cycle;
        }
        if (useRoot && ((!sweep && RoundNative.busy(this)) || !localRoot && (ReceiverPlace.read(this,i.getStringExtra("rootSite")==null?"":i.getStringExtra("rootSite"))==null || !i.getBooleanExtra("gps",false)))) {
            round.edit().putString("outcome","Root cycle blocked · verify previous recovery and select an authorized receiver place with GPS").apply();
            return;
        }
        String id=guided==null?UUID.randomUUID().toString():guided.optString("owner");
        if (sweep && useRoot && (!i.getBooleanExtra("localRoot",false) || i.getBooleanExtra("cyclePan",false))) {
            round.edit().putString("outcome","Sweep requires local Wi-Fi recovery").apply();return;
        }
        long stopAt = i.getLongExtra(SweepLimit.END, 0);
        int stopChoice = i.getIntExtra(SweepLimit.CHOICE, 0);
        boolean supervised = sweep && stopAt > now && i.getBooleanExtra(SweepLimit.SUPERVISE,false);
        if (stopAt != 0 || stopChoice != 0) {
            if (!sweep || total != 0 || stopAt <= now || stopAt - now > SweepLimit.MAX
                    || Rotation.choice(SweepLimit.MINUTES, stopChoice) == 0) {
                round.edit().putString("outcome","Timed sweep declined · review stop time").apply();
                return;
            }
            String hold = SweepLimit.preflight(this,supervised);
            if (!hold.isEmpty()) {
                round.edit().putString("outcome","Timed sweep declined · " + hold).apply();
                return;
            }
        }
        boolean station=sweep && i.getBooleanExtra(StationMode.KEY,false);
        if (station) {
            String problem=StationMode.preflight(this);
            if (!problem.isEmpty() || !StationMode.valid(StationMode.target(this)) || useRoot
                    || total!=0 || stopAt!=0 || i.getBooleanExtra("radio",false)
                    || i.getBooleanExtra("gps",false) || i.getBooleanExtra("classic",false)
                    || i.getBooleanExtra(ReceiverContext.OPTION,false) || i.getBooleanExtra(BleWindow.MESH,false)
                    || RoundNative.busy(this)) {
                round.edit().putString("outcome","Station declined · "+(problem.isEmpty()?
                        "review station settings and Wi-Fi recovery":problem)).apply();
                return;
            }
            locationChoice="{\"site\":\"\",\"auto\":false}";
        }
        if(sweep) {
            try { SweepSessions.begin(this,id,station?id:"",station?1:0); }
            catch(Exception problem) { round.edit().putString("outcome","Could not reserve a survey folder: "+problem.getMessage()).apply(); return; }
        }
        int groupSize=sweep && custom && total==0 ? i.getIntExtra("groupSize",0):0;
        int interval=sweep && total==0 && i.getBooleanExtra("classic",false) ? i.getIntExtra("classicMinutes",0):0;
        if(Rotation.choice(Rotation.CLASSIC,interval)==0)interval=0;
        if(Rotation.choice(Rotation.GROUPS,groupSize)==0)groupSize=0;
        int requestedCycle = 0;
        if (sweep && total == 0) {
            requestedCycle = Rotation.selected(i.getIntExtra("repeatCycle",20));
            cycle = Rotation.repeatMinutes(useRoot, profile, groupSize, requestedCycle);
        }
        if (station) requestedCycle=cycle=StationMode.MINUTES;
        long start=guided==null?now:guided.optLong("start_elapsed",now);
        long length=guided==null?(total==0?cycle:total)*Rounds.MINUTE:guided.optLong("planned_ms");
        length = SweepLimit.cap(start+length, stopAt) - start;
        boolean usbUnavailable=i.getBooleanExtra("usbUnavailable",false);
        boolean useRadio=i.getBooleanExtra("radio",false);
        boolean receiver=useRadio || i.getBooleanExtra("gps",false);
        round.edit().putBoolean(StationFilters.KEY,station && StationFilters.selected(this))
                .putBoolean(StationMode.KEY,station).putString(StationMode.SERIES,station?id:"")
                .putInt(StationMode.SLICE,station?1:0).putString("id",id).putString("lastRun",id).putLong("wallStart",System.currentTimeMillis()).putLong("wallEnd",0).putLong("start",start).putLong("end",start+length)
                .remove("guardTemperature").remove("guardAt")
                .putLong(SweepLimit.END,stopAt)
                .putLong(SweepLimit.UNTIL,SweepLimit.supervisedEnd(supervised,start,length,stopAt))
                .putLong(SweepLimit.WALL,stopAt == 0 ? 0 : System.currentTimeMillis()+stopAt-SystemClock.elapsedRealtime())
                .putInt(SweepLimit.CHOICE, stopChoice)
                .putBoolean(BleWindow.BALANCED, sweep && i.getBooleanExtra(BleWindow.BALANCED, false))
                .putBoolean(ReceiverContext.OPTION, sweep && i.getBooleanExtra(ReceiverContext.OPTION, false))
                .putBoolean(BleWindow.MESH, sweep && i.getBooleanExtra(BleWindow.MESH, false))
                .putInt("requestedCycle",requestedCycle)
                .putInt("groupSize",groupSize).putInt("nextGroup",0).remove("managedUntil").remove("lastRecoveredIndex")
                .putInt("classicMinutes",interval).putLong("nextInquiry",start+interval*Rounds.MINUTE)
                .putBoolean("guided",guided!=null).putLong("guidedHeartbeat",start)
                .putInt("cycle",cycle).putInt("roundMinutes",total).putBoolean("continuous",total==0).putBoolean("root",useRoot).putBoolean("localRoot",localRoot).putBoolean("sweep",sweep)
                .putString("rootProfile",useRoot?profile:round.getString("rootProfile",BeaconPlan.QUICK.id))
                .putBoolean("cyclePan",useRoot && i.getBooleanExtra("cyclePan",false)).remove("nativePanIndex")
                .putString("locationChoice",locationChoice).putString("rootSite",i.getStringExtra("rootSite")).putLong("nativeIndex",-1)
                .putString("priorNative",sweep ? round.getString("nativeId","") : "").remove("recoveryRetryAt")
                .putLong("nativePreIndex",-1).putLong("nativeStatusIndex",-1).remove("nativeProblem").remove("nativeRetryAt")
                .putBoolean("wantCycleUsb",useRadio || usbUnavailable).putBoolean("roundRadio",useRadio)
                .putBoolean("roundGps",i.getBooleanExtra("gps",false))
                .putInt("roundDevice",i.getIntExtra("device",-1)).putString("roundAntenna",i.getStringExtra("antenna"))
                .putLong("usbNext",0).remove("usbTicket").remove("usbTries").putLong("boot",boot()).putInt("phase",-1)
                .putBoolean("classic",i.getBooleanExtra("classic",false)).putBoolean("receiver",receiver)
                .putBoolean("gap",usbUnavailable).putBoolean("wifiStarted",false).putString("outcome","")
                .putString("stage","Starting recorders").putString("usbNote",usbUnavailable?"USB LoRa unavailable at setup · check receiver and USB access":"").apply();
        if (!RoundNative.busy(this))round.edit().remove("nativeOp").putString("nativeNote",useRoot?"Waiting for scheduled native slot":"Native monitoring off").apply();
        if (receiver) {
            int seconds=(int)Math.min(3600,(length+999)/1000);
            if(guided!=null && seconds<15){round.edit().putBoolean("gap",true).putString("usbNote","Resumed interval shorter than the GPS recorder minimum").apply();return;}
            dispatchReceiver(i, seconds, now);
        }
    }

    // Accept a lease only after the receiver worker has opened or resumed a matching session.
    // A service start can be accepted by Android just as the previous worker is closing.
    static final class ReceiverLease {
        static final long ACK_MS = 12_000, CLOSE_MS = 2_500;
        static final int MAX_TRIES = 3;

        static boolean matches(String run, String pending, String owner, String ticket) {
            return !run.isEmpty() && run.equals(owner) && !pending.isEmpty() && pending.equals(ticket);
        }

        static long next(long now, long end, long deadline) {
            return (deadline > now ? deadline : end) + CLOSE_MS;
        }
    }

    private void dispatchReceiver(Intent selection, int seconds, long now) {
        String owner = round.getString("id", "");
        Intent request = Rounds.receiver(this, selection, owner, seconds);
        if (round.getBoolean("sweep", false) || round.getBoolean("continuous", false)) {
            int tries = round.getInt("usbTries", 0);
            if (tries >= ReceiverLease.MAX_TRIES) {
                round.edit().remove("usbTicket").remove("usbTries").putBoolean("gap", true)
                        .putString("usbNote", "USB / GPS lease unconfirmed · retry next cycle")
                        .putLong("usbNext", round.getLong("end", now) + ReceiverLease.CLOSE_MS).apply();
                return;
            }
            String ticket = UUID.randomUUID().toString();
            request.putExtra("round_ticket", ticket);
            round.edit().putString("usbTicket", ticket).putInt("usbTries", tries + 1)
                    .putLong("usbNext", now + ReceiverLease.ACK_MS).apply();
        }
        try { startForegroundService(request); }
        catch (RuntimeException unavailable) {
            round.edit().putBoolean("gap",true).putString("usbNote","Android declined the optional receiver").apply();
        }
    }

    static void receiverReply(Context context, String owner, String ticket, long deadline) {
        if (ticket == null || ticket.isEmpty()) return;
        Context app = context.getApplicationContext();
        new Handler(Looper.getMainLooper()).post(() -> {
            SharedPreferences p = Rounds.prefs(app);
            if (!ReceiverLease.matches(p.getString("id", ""), p.getString("usbTicket", ""), owner, ticket)) return;
            long now = SystemClock.elapsedRealtime();
            if (deadline > 0 && deadline <= now) return; // Keep the bounded retry for an expired worker.
            SharedPreferences.Editor e = p.edit().remove("usbTicket").remove("usbTries");
            if (deadline <= 0) e.putBoolean("gap", true); // Independent owner. Do not compete.
            e.putLong("usbNext", ReceiverLease.next(now, p.getLong("end", now), deadline)).apply();
        });
    }

    void finishRounds(String reason) {
        String id=round.getString("id","");
        if (id.isEmpty()) return;
        boolean usb=round.getBoolean("receiver",false);
        if(nativeSlot.waitingForRecovery()) {
            round.edit().putBoolean("gap",true).apply();
        } else if(round.getBoolean("root",false))nativeSlot.cancel();
        String outcome=reason+(round.getBoolean("gap",false) ? " · partial coverage" : "");
        boolean wasGuided=guidedRound();
        round.edit().remove("id").putLong("wallEnd",System.currentTimeMillis()).putString("outcome",outcome).apply();
        nativeSlot.reconcileIdle();
        for (String src : new ArrayList<>(runs.keySet()))
            end(src,reason.startsWith("Completed") ? "complete" : reason.startsWith("Stopped") ? "stopped" : "interrupted");
        if(round.getBoolean("sweep",false)) {
            java.io.File dir=SweepSessions.ended(this,id,outcome);
            if (dir!=null && !usb && !round.getBoolean("root",false)
                    && !round.getBoolean("roundGps",false) && (reason.startsWith("Completed") || round.getBoolean(StationMode.KEY,false)))
                io.post(()->SweepSessions.afterDrain(this,dir));
        }
        if(wasGuided)homeTrial.finish(id,reason,round.getString("stage","")+" · "+outcome+" · "+round.getString("usbNote",""));
        if (usb) {
            try { startService(new Intent(this,ReceiverService.class).setAction("stopRound").putExtra("round_owner",id)); }
            catch (RuntimeException e) { round.edit().putString("outcome",outcome+" · check USB recorder deadline").apply(); }
        }
    }

    private void advanceRounds(long now, Intent battery) {
        if (!roundOwnsReceivers()) return;
        long start=round.getLong("start",now), end=round.getLong("end",now);
        int cycle=round.getInt("cycle",10);
        boolean continuous=round.getBoolean("continuous",false);
        if (round.getLong("boot",-2)!=boot() || now<start || (!continuous && now>=end) || FieldPower.critical(battery)) {
            finishRounds(FieldPower.critical(battery) ? "Low battery · saved" :
                    boot()!=round.getLong("boot",-2) || now<start ? "Interrupted · saved" : "Completed and saved");
            return;
        }
        long stopAt=round.getLong(SweepLimit.END,0);
        boolean station=round.getBoolean(StationMode.KEY,false);
        if (stopAt != 0 || station) {
            if (stopAt!=0 && now >= stopAt) {
                finishRounds("Completed and saved · timed stop");
                return;
            }
            String hold=station?StationMode.hold(this,battery):SweepLimit.check(this,battery,SweepLimit.supervised(round,now));
            if (!hold.isEmpty()) {
                // The last periodic health sample can precede a thermal stop by 30 seconds.
                if (battery != null && battery.hasExtra(BatteryManager.EXTRA_TEMPERATURE)) {
                    int t = battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,Integer.MIN_VALUE);
                    if (t != Integer.MIN_VALUE)
                        round.edit().putInt("guardTemperature",t).putLong("guardAt",now).apply();
                }
                finishRounds("Stopped and saved · " + hold);
                return;
            }
        }
        if(guidedRound()){
            if(!HomeTrialController.wifi(this)){finishRounds("Home Wi-Fi connection unavailable");return;}
            round.edit().putLong("guidedHeartbeat",now).apply();
        }
        if(continuous && now>=end){
            for(String src:new ArrayList<>(runs.keySet()))end(src,"complete");
            if (station) {
                String owner=round.getString("id","");
                String series=round.getString(StationMode.SERIES,"");
                int next=round.getInt(StationMode.SLICE,1)+1;
                String result="Completed and saved"+(round.getBoolean("gap",false)?" · partial coverage":"");
                java.io.File closed=SweepSessions.ended(this,owner,result);
                if (closed==null) { finishRounds("Station archive index unavailable"); return; }
                String fresh=UUID.randomUUID().toString();
                try { SweepSessions.begin(this,fresh,series,next); }
                catch(Exception unavailable) {
                    round.edit().remove("id").putLong("wallEnd",System.currentTimeMillis())
                            .putString("outcome","Station stopped · cannot reserve next archive").apply();
                    io.post(()->SweepSessions.afterDrain(this,closed));
                    return;
                }
                // A late tick never fabricates the missing time or truncates the next interval.
                start=now;
                end=start+StationMode.PERIOD;
                round.edit().putString("id",fresh).putString("lastRun",fresh).putLong("start",start)
                        .putLong("wallStart",System.currentTimeMillis()).putBoolean("gap",false)
                        .putInt(StationMode.SLICE,next).putLong("end",end)
                        .putBoolean("wifiStarted",false).putInt("phase",-1).apply();
                io.post(()->SweepSessions.afterDrain(this,closed));
            } else {
                long period=cycle*Rounds.MINUTE;
                end=SweepLimit.cap(start+((now-start)/period+1)*period,stopAt);
                round.edit().putLong("end",end).putBoolean("wifiStarted",false).putInt("phase",-1).apply();
            }
        }
        // ReceiverService leases are capped at an hour. Custom single passes can be longer.
        if((continuous || round.getBoolean("sweep",false)) && round.getBoolean("receiver",false) && now>=round.getLong("usbNext",Long.MAX_VALUE)){
            int seconds=(int)Math.min(3600,Math.max(0,(end-now)/1000));
            if(seconds>=15) {
                Intent selection=new Intent().putExtra("device",round.getInt("roundDevice",-1))
                        .putExtra("antenna",round.getString("roundAntenna","mobile"))
                        .putExtra("radio",round.getBoolean("roundRadio",false)).putExtra("gps",round.getBoolean("roundGps",false));
                dispatchReceiver(selection, seconds, now);
            } else round.edit().remove("usbTicket").remove("usbTries")
                    .putLong("usbNext", end + ReceiverLease.CLOSE_MS).apply();
        }
        if(nativeSlot.waitingForRecovery()){
            nativeSlot.checkRecovery(now);
        } else if(round.getBoolean("root",false)){
            String before=round.getString("nativeId","");
            String owner=round.getString("id","");
            String fail=nativeSlot.tick(now);
            String after=round.getString("nativeId","");
            if(!after.isEmpty() && !after.equals(before)){
                final String siteChoice=round.getString("locationChoice","");
                io.post(()->{try{CycleCoverage.link(db,owner,after,RfEvidence.NATIVE);SurveyLocation.remember(db,after,siteChoice);}catch(Exception issue){fault();}});
            }
            if(!fail.isEmpty()){finishRounds(fail);return;}
        }
        boolean classic=round.getBoolean("classic",false);
        int phase=guidedRound() && classic ? (end-now<=Rounds.CLASSIC_WINDOW?1:0) : Rounds.phase(now-start,cycle,classic);
        int remaining=(int)((end-now+999)/1000);
        if (!round.getBoolean("wifiStarted",false)) {
            round.edit().putBoolean("wifiStarted",true).apply();
            add(RfEvidence.WIFI,remaining);
        }
        int interval=round.getInt("classicMinutes",0);
        if(interval>0 && classic && continuous && round.getBoolean("sweep",false)){
            rotateBluetooth(now,end,remaining,interval);
            return;
        }
        int previous=round.getInt("phase",-1);
        if (phase==previous) return;
        if (previous>=0 && classic && phase>previous+1)
            round.edit().putBoolean("gap",true).apply();
        round.edit().putInt("phase",phase).apply();
        if ((phase&1)==1) {
            BluetoothManager manager=getSystemService(BluetoothManager.class);
            BluetoothAdapter adapter=manager==null ? null : manager.getAdapter();
            boolean safe=false;
            try { safe=PhoneBluetooth.panClear(this,adapter) && !adapter.isDiscovering(); }
            catch (RuntimeException ignored) { /* A missing permission also blocks inquiry. */ }
            if (!safe || (!round.getBoolean("sweep",false) && !runs.containsKey(RfEvidence.BLE))) {
                round.edit().putBoolean("gap",true).putString("stage","Classic skipped · Bluetooth busy or unavailable").apply();
                return;
            }
            end(RfEvidence.BLE,"complete");
            round.edit().putString("stage","Classic inquiry window · BLE paused").apply();
            add(PhoneBluetooth.CLASSIC, Math.min(30,remaining));
        } else {
            if (runs.containsKey(PhoneBluetooth.CLASSIC)) end(PhoneBluetooth.CLASSIC,"complete");
            round.edit().putString("stage","BLE listening window · managed Wi-Fi scheduled").apply();
            if (!runs.containsKey(RfEvidence.BLE)) add(RfEvidence.BLE,remaining);
        }
    }

    private void rotateBluetooth(long now,long end,int remaining,int interval) {
        if(runs.containsKey(PhoneBluetooth.CLASSIC))return;
        Slot ble=runs.get(RfEvidence.BLE);
        if(ble==null){
            if(round.getInt("phase",-1)<0){
                round.edit().putInt("phase",0).putString("stage","BLE listening · Classic every "+interval+" min when free").apply();
                add(RfEvidence.BLE,remaining);
            }
            return;
        }
        if(!Rotation.due(now,round.getLong("nextInquiry",Long.MAX_VALUE),end,!ble.ready))return;
        boolean free=false;
        try{
            BluetoothAdapter adapter=getSystemService(BluetoothManager.class).getAdapter();
            free=PhoneBluetooth.panClear(this,adapter) && !adapter.isDiscovering();
        }catch(RuntimeException unavailable){ /* Leave BLE in place. */ }
        round.edit().putLong("nextInquiry",now+interval*Rounds.MINUTE).apply();
        if(!free){
            round.edit().putString("stage","BLE listening · Classic skipped while Bluetooth busy").putBoolean("gap",true).apply();
            return;
        }
        pausedBle=ble;
        stopBle();
        if(phone!=null)phone.close();
        phone=null;
        ble.ready=false;
        ble.detail="BLE paused for Classic inquiry";
        ble.nextCheck=now+Rounds.CLASSIC_WINDOW;
        transition(ble, "paused for Classic", false);
        journal(ble,"coverage",ble.detail);
        round.edit().putString("stage",ble.detail).apply();
        add(PhoneBluetooth.CLASSIC,30);
    }

    private void resumeBle(){
        Slot slot=pausedBle;
        pausedBle=null;
        if(slot==null || runs.get(RfEvidence.BLE)!=slot || !roundOwnsReceivers()
                || SystemClock.elapsedRealtime()>=slot.end || closing)return;
        try{
            phone=new PhoneBluetooth(this,slot.id);
            phone.start(false);
            if (runs.get(slot.source) != slot) return;
            if (!startBle(slot)) return;
            journal(slot,"coverage","BLE resumed after Classic");
            round.edit().putString("stage","BLE listening · Classic every "+round.getInt("classicMinutes",0)+" min when free").apply();
        }catch(Exception failed){end(RfEvidence.BLE,"failed");}
    }

    void add(String src, int seconds) {
        add(src, seconds, roundOwnsReceivers() && round.getBoolean(BleWindow.BALANCED, false),
                roundOwnsReceivers() && round.getBoolean(ReceiverContext.OPTION, false),
                roundOwnsReceivers() && round.getBoolean(BleWindow.MESH, false));
    }

    private void add(String src, int seconds, boolean balanced, boolean motion, boolean mesh) {
        if (runs.containsKey(src)) return;
        Slot slot =
                new Slot(
                        src,
                        UUID.randomUUID().toString(),
                        System.currentTimeMillis(),
                        SystemClock.elapsedRealtime() + seconds * 1000L,
                        seconds,
                        boot());
        slot.balancedRequested = balanced && RfEvidence.BLE.equals(src);
        slot.contextRequested = motion && RfEvidence.BLE.equals(src);
        slot.meshRequested = mesh && RfEvidence.BLE.equals(src);
        runs.put(src, slot);
        prefs.edit()
                .putBoolean(BleWindow.BALANCED + "/" + src, slot.balancedRequested)
                .putBoolean(ReceiverContext.OPTION + "/" + src, slot.contextRequested)
                .putBoolean(BleWindow.MESH + "/" + src, slot.meshRequested)
                .putString("id/" + src, slot.id)
                .putLong("start/" + src, slot.start)
                .putLong("end/" + src, slot.end)
                .putInt("seconds/" + src, seconds)
                .putLong("boot/" + src, slot.boot)
                .apply();
        begin(slot, false);
    }

    void begin(Slot slot, boolean restored) {
        metrics.put(slot.id, slot.capture);
        if (restored) slot.capture.interrupted();
        String runOwner=round.getString("id","");
        String chosen=runOwner.isEmpty()?locationChoice:round.getString("locationChoice","");
        if (restored) prefs.edit().putBoolean("gap/" + slot.id, true).apply();
        io.post(
                () -> {
                    try {
                        db.startRun(slot.id, slot.start, slot.seconds, slot.source);
                        CycleCoverage.link(db,runOwner,slot.id,slot.source);
                        if(!restored)SurveyLocation.remember(db,slot.id,chosen);
                    } catch (RuntimeException | JSONException failed) {
                        fault();
                        main.post(
                                () -> {
                                    if (runs.get(slot.source) == slot) end(slot.source, "failed");
                                });
                    }
                });
        journal(
                slot,
                restored ? "interruption" : "start",
                restored
                        ? "Service restored within original deadline"
                        : "Operator started collection");
        try {
            if (slot.source.equals(RfEvidence.WIFI)) startWifi(slot);
            else {
                // A station listens for broadcasts. It does not inventory unrelated phone pairings.
                if (phone == null && !(roundOwnsReceivers() && round.getBoolean(StationMode.KEY,false))) {
                    phone = new PhoneBluetooth(this, slot.id);
                    phone.start(slot.source.equals(PhoneBluetooth.CLASSIC));
                }
                if (runs.get(slot.source) != slot) return;
                if (slot.source.equals(RfEvidence.BLE)) {
                    if (slot.contextRequested) {
                        slot.context = new ReceiverContext(this, runOwner,
                                !runOwner.isEmpty() && round.getBoolean("roundGps", false));
                    }
                    startBle(slot);
                }
                else {
                    slot.ready = true;
                    slot.detail = "Operator-requested Classic inquiry";
                    slot.capture.mode("active Classic discovery", "");
                    transition(slot, "collecting", true);
                }
            }
        } catch (Exception e) {
            slot.detail = "Android scanner unavailable or connection in use";
            journal(slot, "failed", slot.detail);
            end(slot.source, "failed");
        }
    }

    void journal(Slot s, String state, String detail) {
        long t = System.currentTimeMillis();
        if ("coverage".equals(state)) {
            try {
                JSONObject event = CoverageOutbox.event(s.source, detail, t, SystemClock.elapsedRealtime());
                String key = outbox.enqueue(s.id, event);
                io.post(() -> {
                    try {
                        if (key.isEmpty()) db.journal(s.id, "receipt", t, event);
                        else outbox.deliver(key);
                    } catch (Exception unavailable) {
                        fault();
                        if (key.isEmpty()) prefs.edit().putBoolean("coverageLost/" + s.id, true).apply();
                        else io.postDelayed(() -> {
                            try { outbox.deliver(key); }
                            catch (Exception ignored) { /* Retry before close and at startup. */ }
                        }, 1000);
                    }
                });
                return;
            } catch (JSONException | RuntimeException unavailable) {
                // Try the ordinary worker journal below even if the recovery queue is unavailable.
            }
        }
        io.post(
                () -> {
                    try {
                        db.journal(
                                s.id,
                                "receipt",
                                t,
                                new JSONObject()
                                        .put("state", state)
                                        .put("detail", detail)
                                        .put("at", t));
                    } catch (Exception e) {
                        if ("coverage".equals(state)) prefs.edit().putBoolean("coverageLost/" + s.id, true).apply();
                        fault();
                    }
                });
    }

    void fault() {
        try {
            db.receipt(
                    "journal_fault",
                    new JSONObject()
                            .put("at", System.currentTimeMillis())
                            .put("detail", "Local observation journal write failed"));
        } catch (Exception ignored) {
        }
    }

    private void transition(Slot slot, String condition, boolean listening) {
        slot.capture.transition(condition, slot.detail, listening, System.currentTimeMillis(),
                SystemClock.elapsedRealtime(), slot.nextCheck);
    }

    void mark(String src, String state, String detail) {
        Slot s = runs.get(src);
        if (s == null) return;
        long at = System.currentTimeMillis(), latest = s.last, tick = SystemClock.elapsedRealtime();
        s.capture.transition(state, detail, s.ready, at, tick, s.nextCheck);
        io.post(
                () -> {
                    try {
                        JSONObject report = s.capture.snapshot(System.currentTimeMillis(), SystemClock.elapsedRealtime());
                        db.receipt(CaptureMetrics.PREFIX + src, report);
                        db.receipt(
                                src,
                                new JSONObject()
                                        .put("at", at)
                                        .put("session", s.id)
                                        .put("state", state)
                                        .put("last_received", latest)
                                        .put("last_sample", report.optLong("committed_measurement_ms"))
                                        .put("detail", detail));
                    } catch (Exception e) {
                        fault();
                    }
                });
    }

    private void sampleSweep(long now, Intent battery) {
        if (runs.isEmpty()) return;
        boolean sweep = roundOwnsReceivers() && round.getBoolean("sweep", false);
        Slot ble = runs.get(RfEvidence.BLE);
        if (!sweep && (ble == null || ble.context == null)) return;
        String run = sweep ? round.getString("id", "") : ble.id;
        if (!sweepHealth.due(run, now)) return;
        long at = System.currentTimeMillis();
        try {
            JSONObject row = sweepHealth.frame(run, at, now, android.os.Process.getElapsedCpuTime());
            SweepHealth.power(row, this, battery);
            if (ble != null && ble.context != null)
                row.put("receiver_context", ble.context.summary(now, at));
            if (!sweep) row.put("scope", "saved_ble");
            if (sweep && round.getLong(SweepLimit.END,0)>0)
                row.put("remaining_ms", Math.max(0,round.getLong(SweepLimit.END,0)-now))
                        .put("supervised",SweepLimit.supervised(round,now));
            row.put("native_reserved", RoundNative.busy(this));
            JSONObject sources = new JSONObject();
            for (Slot s : runs.values())
                sources.put(s.source, SweepHealth.counters(s.capture.snapshot(at, now), at));
            row.put("sources", sources);
            // One anchor per sample. End and save use this same queue.
            Slot anchor = runs.get(RfEvidence.BLE);
            if (anchor == null) anchor = runs.values().iterator().next();
            String sid = anchor.id;
            row.put("anchor", anchor.source);
            io.post(() -> {
                try {
                    db.journal(sid, "receipt", at, row);
                    db.receipt(SweepHealth.KEY, new JSONObject(row.toString()).put("run", run));
                } catch (Exception unavailable) { fault(); }
            });
        } catch (JSONException | RuntimeException unavailable) {
            io.post(this::fault);
        }
    }

    final Runnable tick =
            new Runnable() {
                public void run() {
                    long now = SystemClock.elapsedRealtime(), end = 0;
                    Intent power =
                            registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                    advanceRounds(now,power);
                    sampleSweep(now, power);
                    if (roundOwnsReceivers()) end = round.getLong("end",now);
                    for (Slot s : new ArrayList<>(runs.values())) {
                        if (now >= s.end || FieldPower.critical(power)) {
                            end(s.source, now >= s.end ? "complete" : "low_battery");
                            continue;
                        }
                        end = Math.max(end, s.end);
                        if (s.source.equals(RfEvidence.WIFI) && wifiDiscovery != null) {
                            updateWifi(s, now, false);
                            if (!closing && RoundNative.busy(FieldCaptureService.this)) recoveryScan(s, power);
                        }
                        String detail = s.detail;
                        boolean screenOff =
                                s.source.equals(RfEvidence.BLE)
                                        && !getSystemService(PowerManager.class).isInteractive();
                        if (s.ready && s.source.equals(RfEvidence.BLE))
                            observeScreen(s, !screenOff);
                        if (screenOff && s!=pausedBle && s.ready)
                            detail =
                                    filtered != null
                                            ? "Screen off · selected AD types; verify recent"
                                                  + " callbacks"
                                            : "Screen off · Android may suspend this scan";
                        boolean pausedWifi = RfEvidence.WIFI.equals(s.source) && !s.ready
                                && RoundNative.busy(FieldCaptureService.this);
                        mark(s.source, s == pausedBle ? "paused for Classic"
                                : pausedWifi ? "paused for native Wi-Fi"
                                : s.ready ? "collecting" : s.nextCheck > now ? "retry pending" : "unavailable", detail);
                    }
                    if (loraEnd > now) {
                        end = Math.max(end, loraEnd);
                    }
                    observing = !runs.isEmpty() || roundOwnsReceivers();
                    long androidEnd = 0;
                    for (Slot s : runs.values()) androidEnd = Math.max(androidEnd, s.end);
                    prefs.edit()
                            .putLong("androidEnd", roundOwnsReceivers() ? round.getLong("end",androidEnd) : androidEnd)
                            .putBoolean("managedSelected", runs.containsKey(RfEvidence.WIFI))
                            .putLong("loraEnd", loraEnd)
                            .apply();
                    if (end <= now) {
                        if (wake.isHeld()) wake.release();
                        stopForeground(STOP_FOREGROUND_REMOVE);
                        stopSelf();
                        return;
                    }
                    if (!wake.isHeld() || lease != end) {
                        lease = end;
                        wake.acquire(end - now + 2000);
                    }
                    notification(
                            (roundOwnsReceivers() && round.getLong(SweepLimit.END,0)>0 ?
                                "Save " + SweepLimit.when(round.getLong(SweepLimit.WALL,0)) + " · " : "")
                            + (FieldPower.low(power) ? "Low battery · " : "")
                                    + (runs.isEmpty()
                                            ? "USB survey"
                                            : String.join(" · ", runs.keySet())));
                    main.postDelayed(this, Math.min(4000, end - now));
                }
            };

    private void observeScreen(Slot slot, boolean interactive) {
        if (slot.interactive != null && slot.interactive != interactive) {
            journal(slot, "coverage", interactive ? "Display observed interactive"
                    : "Display observed non-interactive · filtered delivery may vary");
        }
        slot.interactive = interactive;
    }

    // Re-evaluate on registration only. Restarting an active scan can create gaps or hit OS limits.
    private boolean balancedStart(Slot slot) {
        if (!slot.balancedRequested) return false;
        try {
            Intent battery = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            return BleWindow.balanced(true, battery != null
                    && battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0,
                    FieldPower.level(battery), getSystemService(PowerManager.class).getCurrentThermalStatus(),
                    slot.retries);
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    boolean startBle(Slot slot) {
        BluetoothAdapter adapter = getSystemService(BluetoothManager.class).getAdapter();
        scanner = adapter == null ? null : adapter.getBluetoothLeScanner();
        if (scanner == null) throw new IllegalStateException();
        full = callback(slot, false);
        boolean balanced = balancedStart(slot);
        ScanSettings.Builder settings = new ScanSettings.Builder().setScanMode(
                balanced ? ScanSettings.SCAN_MODE_BALANCED : ScanSettings.SCAN_MODE_LOW_POWER);
        boolean extended = adapter.isLeExtendedAdvertisingSupported();
        if (extended) settings.setLegacy(false).setPhy(ScanSettings.PHY_LE_ALL_SUPPORTED);
        ScanSettings options = settings.build();
        slot.window = new BleWindow(SystemClock.elapsedRealtimeNanos(), System.currentTimeMillis());
        slot.balancedRegistration = balanced;
        slot.capture.bleRequest(balanced);
        String request = balanced ? "BLE balanced requested" : "BLE low power requested";
        if (!balanced && slot.balancedRequested) {
            request += " · power, heat or scanner retry";
            journal(slot, "coverage", request);
        }
        slot.capture.mode(request + (extended ? " · legacy and extended · all supported PHYs"
                : " · legacy"), "Screen-off filter unavailable");
        slot.interactive = getSystemService(PowerManager.class).isInteractive();
        try {
            scanner.startScan(null, options, full);
        } catch (RuntimeException unavailable) {
            journal(slot, "scan_failure", "Android declined primary BLE registration");
            primaryFailure(slot, "BLE registration failed", BleWindow.transientStart(unavailable));
            return false;
        }
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                List<ScanFilter> filters = new ArrayList<>();
                String note;
                if(roundOwnsReceivers() && round.getBoolean(StationMode.KEY,false)
                        && round.getBoolean(StationFilters.KEY,false)) {
                    note=StationFilters.add(this,filters);
                } else {
                    for (int ad : BleWindow.filters(slot.meshRequested))
                        filters.add(new ScanFilter.Builder().setAdvertisingDataType(ad).build());
                    note="Screen-off AD types requested · 01 02 03 06 07 08 09 16 20 21 FF"
                            + (slot.meshRequested ? " 2A 2B" : "");
                }
                filtered = callback(slot, true);
                scanner.startScan(filters, options, filtered);
                slot.capture.filter(note);
            } catch (RuntimeException e) {
                filtered = null;
                journal(slot, "coverage", "Screen-off filter registration unavailable");
            }
        }
        slot.ready = true;
        slot.nextCheck = 0;
        slot.detail = request + " · Android callback timestamps";
        transition(slot, "collecting", true);
        return true;
    }

    private boolean bleAvailable() {
        try {
            BluetoothAdapter adapter = getSystemService(BluetoothManager.class).getAdapter();
            return adapter != null && adapter.isEnabled()
                    && checkSelfPermission(android.Manifest.permission.BLUETOOTH_SCAN)
                        == android.content.pm.PackageManager.PERMISSION_GRANTED
                    && checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT)
                        == android.content.pm.PackageManager.PERMISSION_GRANTED;
        } catch (RuntimeException denied) {
            return false;
        }
    }

    private void primaryFailure(Slot slot, String detail, boolean retryable) {
        stopBle();
        slot.ready = false;
        slot.detail = detail;
        slot.capture.bleGap();
        if (roundOwnsReceivers()) round.edit().putBoolean("gap", true).apply();
        long now = SystemClock.elapsedRealtime();
        if (!BleWindow.canRetry(retryable, slot.retries, now, slot.end) || !bleAvailable()) {
            end(slot.source, "failed");
            return;
        }
        int attempt = ++slot.retries;
        slot.nextCheck = now + BleWindow.RETRY_MS;
        transition(slot, "retry pending", false);
        journal(slot, "coverage", "BLE listening suspended · retry in 31 s");
        main.postDelayed(() -> {
            if (runs.get(slot.source) != slot || slot == pausedBle || slot.ready
                    || attempt != slot.retries || SystemClock.elapsedRealtime() >= slot.end || closing) return;
            try {
                if (!bleAvailable()) {
                    end(slot.source, "failed");
                    return;
                }
                if (startBle(slot)) journal(slot, "coverage", "BLE registration requested after scanner error");
            } catch (RuntimeException unavailable) {
                end(slot.source, "failed");
            }
        }, BleWindow.RETRY_MS);
    }

    ScanCallback callback(Slot slot, boolean background) {
        return new ScanCallback() {
            boolean valid() {
                return runs.get(slot.source) == slot && (background ? filtered : full) == this;
            }

            @Override
            public void onScanResult(int type, ScanResult r) {
                if (!valid()) return;
                // Either subscription may deliver a delayed batch across a screen transition.
                // Use the measurement's boot clock and the same identity as the journal key.
                long received = System.currentTimeMillis(), nanos = SystemClock.elapsedRealtimeNanos();
                slot.capture.callback(received, background);
                boolean screen = getSystemService(PowerManager.class).isInteractive();
                observeScreen(slot, screen);
                try {
                    String address = r == null || r.getDevice() == null ? null : r.getDevice().getAddress();
                    long measured = r == null ? 0 : r.getTimestampNanos();
                    BleWindow.Decision d = slot.window.check(address, measured, nanos, slot.end);
                    if (d != BleWindow.Decision.ACCEPT) {
                        if (d == BleWindow.Decision.DUPLICATE)
                            slot.window.overlap.exact(address, measured, background);
                        slot.capture.reject(d == BleWindow.Decision.DUPLICATE);
                        return;
                    }
                    JSONObject e = BleEvents.observation(r, slot.id, 0, !screen, true, nanos, received);
                    if (e == null) { slot.capture.reject(false); return; }
                    e.put("callback_ms", received).put("callback_delay_ms", (nanos - measured) / 1_000_000L)
                            .put("timestamp_source", "Android ScanResult.timestampNanos")
                            .put("ble_request", slot.balancedRegistration ? "balanced" : "low_power")
                            .put("delivery_path", background ? "filtered" : "unfiltered")
                            .put("screen_state_basis", "callback");
                    if(roundOwnsReceivers() && round.getBoolean(StationMode.KEY,false))
                        e.put("filter_request",round.getBoolean(StationFilters.KEY,false)?"company_service":"ad_type");
                    long shift = slot.window.wallChange(nanos, received);
                    if (Math.abs(shift) >= 2000) e.put("wall_change_ms", shift);
                    // Android may assign slightly different boot timestamps to the same
                    // result on the two registrations. Remember both exact keys even when
                    // only the first delivery is counted in the observation journal.
                    long skew = slot.window.overlap.pair(address, measured, nanos, background,
                            e.optJSONObject("metadata"));
                    slot.window.remember(address, measured);
                    if (skew >= 0) {
                        slot.capture.overlap(skew);
                        return;
                    }
                    slot.last = Math.max(slot.last, e.getLong("at"));
                    record(e, nanos / 1_000_000L);
                    // A display failure cannot discard an accepted journal observation.
                    try {
                        EnvironmentEngine.get(FieldCaptureService.this)
                                .bleSample(address, measured, nanos, r.getRssi());
                    } catch (RuntimeException displayFailure) {
                        slot.detail = "Recording · live signal display unavailable";
                    }
                } catch (Exception failure) {
                    slot.capture.reject(false);
                    journal(slot, "decode_error", "Android advertisement metadata unavailable");
                }
            }

            @Override
            public void onBatchScanResults(List<ScanResult> batch) {
                for (ScanResult r : batch) onScanResult(0, r);
            }

            @Override
            public void onScanFailed(int error) {
                if (!valid()) return;
                journal(
                        slot,
                        "scan_failure",
                        (background ? "Screen-off" : "All-advertisement")
                                + " scanner error "
                                + error);
                if (background) {
                    slot.capture.filter("Screen-off filter failed · Android error " + error);
                    filtered = null;
                    return;
                }
                primaryFailure(slot, "Scanner error " + error, BleWindow.transientFailure(error));
            }
        };
    }

    void stopBle() {
        if (scanner != null)
            for (ScanCallback cb : new ScanCallback[] {full, filtered})
                if (cb != null)
                    try {
                        scanner.stopScan(cb);
                    } catch (RuntimeException ignored) {
                    }
        full = null;
        filtered = null;
        scanner = null;
    }

    void startWifi(Slot slot) {
        wifiDiscovery = new ManagedWifi(this, slot.id, row -> {
            if (runs.get(slot.source) != slot || RoundNative.busy(this)) return;
            if (RfEvidence.localRf(row)) slot.last = Math.max(slot.last, row.optLong("at"));
            record(row, slot.scanCallbackTick);
        });
        slot.capture.mode("Android managed Wi-Fi · platform updates", "");
        wifiDiscovery.onCompletion(() -> {
            if (runs.get(slot.source) != slot || RoundNative.busy(this)) return;
            slot.scanCallbackTick = SystemClock.elapsedRealtime();
            slot.capture.callback(System.currentTimeMillis(), false);
        });
        if (wifiDiscovery.pause(RoundNative.busy(this)))
            journal(slot, "coverage", "Managed Wi-Fi waiting for native recovery");
        wifiDiscovery.open();
        long now=SystemClock.elapsedRealtime();
        boolean defer = roundOwnsReceivers() && !round.getBoolean("sweep",false);
        nextWifiScan = defer ? now+15000 : now;
        updateWifi(slot, now, !defer);
    }

    static boolean nativePreflight(String operation) {
        return "bridge".equals(operation) || "inspect".equals(operation);
    }

    void recoveryScan(Slot slot, Intent power) {
        try {
            if (!reconnect.due(this, round, wifiDiscovery, power, nextWifiScan)) return;
            String outcome = wifiDiscovery.recoveryRequest();
            if (outcome.isEmpty()) return;
            nextWifiScan = SystemClock.elapsedRealtime() + ManagedWifi.SURVEY_INTERVAL;
            journal(slot, "coverage", "Due Android scan during managed restoration · " + outcome
                    + " · waiting for independent recovery verification");
        } catch (RuntimeException unavailable) {
            // An unavailable advisory cannot alter the ordinary recovery path.
        }
    }

    void updateWifi(Slot slot, long now, boolean first) {
        boolean busy = RoundNative.busy(this);
        if (wifiDiscovery.pause(busy)) {
            journal(slot, "coverage", busy ? "Managed Wi-Fi paused for native capture and restoration"
                    : "Native recovery verified · managed Wi-Fi eligible");
            if (!busy && roundOwnsReceivers() && round.getInt("groupSize", 0) > 0) {
                // Start the reserved minute from resumption, even if handling the receipt was slow.
                long until = SystemClock.elapsedRealtime() + ManagedWifi.SURVEY_INTERVAL;
                // Leave room for a fresh reply if a moved scan consumed most of the minute.
                until = Math.max(until, wifiDiscovery.due(nextWifiScan) + ManagedWifi.REPLY_TIMEOUT);
                round.edit().putLong("managedUntil", Math.max(until, round.getLong("managedUntil", 0))).apply();
            }
        }
        if (busy) {
            slot.ready = false;
            slot.nextCheck = 0;
            slot.detail = "Managed scans paused for native capture and restoration";
            return;
        }
        slot.ready = wifiDiscovery.registered() && wifiDiscovery.prerequisite().isEmpty();
        if (slot.ready && !first && roundOwnsReceivers() && round.getBoolean("root", false)
                && nativePreflight(round.getString("nativeOp", "")) && now >= nextWifiScan) {
            // Do not start a new platform request immediately before handing Wi-Fi to the backend.
            slot.nextCheck = 0;
            slot.detail = "Native preflight · managed request deferred · listener registered";
            return;
        }
        // A shared cooldown can outlive the previous recording. Retry on its actual deadline.
        if (slot.ready) nextWifiScan = wifiDiscovery.due(nextWifiScan);
        if (slot.ready && now >= nextWifiScan) {
            nextWifiScan = now + ManagedWifi.SURVEY_INTERVAL;
            wifiDiscovery.request();
        }
        slot.nextCheck = slot.ready ? nextWifiScan : 0;
        slot.detail = wifiDiscovery.health();
    }

    void classicResponse(PhoneBluetooth owner, long at) {
        Slot slot = runs.get(PhoneBluetooth.CLASSIC);
        if (slot == null || phone != owner || !slot.id.equals(owner.sid)) return;
        slot.last = Math.max(slot.last, at);
        slot.capture.callback(at, false);
    }

    void record(JSONObject e) {
        record(e, SystemClock.elapsedRealtime());
    }

    private void record(JSONObject e, long callbackTick) {
        String category = e.optString("class");
        // Local adapter events and managed cache entries have separate provenance.
        if (!"local_event".equals(category)) {
            CaptureMetrics capture = metrics.get(e.optString("session"));
            boolean cache = "platform_cache".equals(category);
            if (capture != null) capture.accept(e.optLong("at"), cache);
            if (!cache) callbackTicks.put(e, callbackTick);
        }
        pendingRows.add(e);
        if (pendingRows.size() >= BATCH_SIZE) flush();
        else if (pendingRows.size() == 1) main.postDelayed(flushRows, 200);
    }

    private void flush() {
        main.removeCallbacks(flushRows);
        if (pendingRows.isEmpty()) return;
        ArrayList<JSONObject> batch = new ArrayList<>(pendingRows);
        pendingRows.clear();
        int depth = queuedBatches.incrementAndGet();
        Map<JSONObject, Long> ticks = new IdentityHashMap<>(callbackTicks);
        callbackTicks.clear();
        for (JSONObject event : batch) {
            CaptureMetrics capture = metrics.get(event.optString("session"));
            if (capture != null) capture.queue(depth);
        }
        io.post(
                () -> {
                    try {
                        writeBatch(batch, ticks);
                    } finally {
                        queuedBatches.decrementAndGet();
                    }
                });
        // Close reception before accepting another batch. Everything accepted so far still drains.
        if (depth >= MAX_QUEUED_BATCHES) {
            for (Slot slot : new ArrayList<>(runs.values())) {
                slot.detail =
                        "Local writer backlog reached its limit; accepted batches are draining";
                end(slot.source, "partial");
            }
        }
    }

    private void writeBatch(List<JSONObject> batch, Map<JSONObject, Long> ticks) {
        Set<JSONObject> written = Collections.newSetFromMap(new IdentityHashMap<>());
        try {
            android.database.sqlite.SQLiteDatabase sql = db.getWritableDatabase();
            sql.beginTransactionNonExclusive();
            try {
                Map<String, int[]> stats = new HashMap<>();
                for (JSONObject event : batch) {
                    int[] counts =
                            stats.computeIfAbsent(event.getString("session"), k -> new int[2]);
                    counts[0]++;
                    if (db.add(event)) {
                        counts[1]++;
                        written.add(event);
                    }
                }
                for (Map.Entry<String, int[]> entry : stats.entrySet()) {
                    int[] c = entry.getValue();
                    sql.execSQL(
                            "INSERT INTO write_health VALUES(?,?,?,?,0) ON CONFLICT(sid) DO UPDATE"
                                + " SET received=received+excluded.received,inserted=inserted+excluded.inserted,duplicates=duplicates+excluded.duplicates",
                            new Object[] {entry.getKey(), c[0], c[1], c[0] - c[1]});
                }
                sql.setTransactionSuccessful();
            } finally {
                sql.endTransaction();
            }
        } catch (Exception failed) {
            fault();
            Map<String, Integer> lost = new HashMap<>();
            for (JSONObject row : batch) {
                String sid = row.optString("session");
                lost.merge(sid, 1, Integer::sum);
                CaptureMetrics capture = metrics.get(sid);
                if (capture != null && ticks.containsKey(row)) capture.fail();
            }
            SharedPreferences.Editor saved = prefs.edit();
            for (Map.Entry<String, Integer> entry : lost.entrySet()) {
                String key = "lost/" + entry.getKey();
                saved.putLong(key, prefs.getLong(key, 0) + entry.getValue());
            }
            saved.commit();
            main.post(
                    () -> {
                        for (Slot slot : new ArrayList<>(runs.values()))
                            if (lost.containsKey(slot.id)) end(slot.source, "partial");
                    });
            return;
        }
        long wall = System.currentTimeMillis(), elapsed = SystemClock.elapsedRealtime();
        for (JSONObject event : batch) {
            Long callbackTick = ticks.get(event);
            if (callbackTick == null) continue;
            CaptureMetrics capture = metrics.get(event.optString("session"));
            if (capture == null) continue;
            if (!written.contains(event)) capture.reject(true);
            else capture.committed(event.optLong("at"), wall, elapsed, callbackTick);
        }
    }

    void classicEnded(PhoneBluetooth owner) {
        if (phone==owner) end(PhoneBluetooth.CLASSIC, "complete");
    }

    void end(String src, String state) {
        Slot s = runs.get(src);
        if (s == null) return;
        state = s.capture.closingState(state);
        if (s.capture.bleGaps() > 0) s.detail = "BLE scanner coverage interrupted · " + s.detail;
        if (roundOwnsReceivers() && ("failed".equals(state) || "partial".equals(state) || "interrupted".equals(state)))
            round.edit().putBoolean("gap",true).putString("stage",src+" "+state+" · see receiver health").apply();
        if (s.context != null) {
            s.context.close();
            s.context = null;
        }
        runs.remove(src);
        s.nextCheck = 0;
        transition(s, state, false);
        flush();
        if (src.equals(RfEvidence.BLE)) stopBle();
        boolean paused=s==pausedBle;
        if(paused)pausedBle=null;
        if (!paused && phone != null && phone.sid.equals(s.id)) {
            // Restoring a stale Classic slot must never close the new BLE event receiver.
            phone.close();
            phone = null;
        }
        if (src.equals(RfEvidence.WIFI) && wifiDiscovery != null) {
            if (!state.equals("partial")) s.detail = wifiDiscovery.health();
            wifiDiscovery.close();
            wifiDiscovery = null;
        }
        if(src.equals(PhoneBluetooth.CLASSIC))resumeBle();
        journal(s, state, s.detail);
        String key = "finish/" + s.id;
        try {
            JSONObject done =
                    new JSONObject()
                            .put("source", src)
                            .put("id", s.id)
                            .put("state", state)
                            .put("detail", s.detail)
                            .put("ended", System.currentTimeMillis());
            prefs.edit()
                    .putString(key, done.toString())
                    .remove("id/" + src)
                    .remove(BleWindow.BALANCED + "/" + src)
                    .remove(ReceiverContext.OPTION + "/" + src)
                    .remove(BleWindow.MESH + "/" + src)
                    .remove("end/" + src)
                    .apply();
            io.post(() -> finishRecorded(key));
        } catch (JSONException invalid) {
            fault();
        }
    }

    // Runs on the single journal worker, after the last batch, including after an interrupted
    // close.
    private void finishRecorded(String key) {
        try {
            String encoded = prefs.getString(key, "");
            if (encoded.isEmpty()) return;
            JSONObject done = new JSONObject(encoded);
            String id = done.getString("id");
            CaptureMetrics capture = metrics.remove(id);
            if (capture != null) {
                // This worker has drained the final batch. Keep the summary with a retriable close.
                done.put("capture", capture.snapshot(System.currentTimeMillis(), SystemClock.elapsedRealtime()));
                prefs.edit().putString(key, done.toString()).apply();
            }
            long lost = prefs.getLong("lost/" + id, 0);
            String state = done.getString("state"), detail = done.getString("detail");
            if (lost > 0) {
                state = "partial";
                detail = lost + " accepted observations could not be committed. " + detail;
            } else if (prefs.getBoolean("gap/" + id, false) && state.equals("complete")) {
                state = "partial";
                detail = "A service interruption left a coverage gap. " + detail;
            }
            if (prefs.getBoolean("coverageLost/" + id, false)) {
                state = "partial";
                detail = "An interval could not be saved. " + detail;
            }
            if (!outbox.retry(id)) {
                state = "partial";
                detail = "An interval receipt is pending recovery. " + detail;
            }
            boolean queued;
            android.database.sqlite.SQLiteDatabase sql = db.getWritableDatabase();
            sql.beginTransactionNonExclusive();
            try {
                if (lost > 0)
                    sql.execSQL(
                            "INSERT INTO write_health VALUES(?,?,0,0,?) ON CONFLICT(sid) DO UPDATE"
                                + " SET received=inserted+duplicates+excluded.failed,failed=excluded.failed",
                            new Object[] {id, lost, lost});
                String source = done.getString("source");
                long ended = done.getLong("ended");
                db.finishSource(id, source, ended, state, detail);
                JSONObject report = done.optJSONObject("capture");
                if (report != null) {
                    String outcome = android.database.DatabaseUtils.stringForQuery(sql,
                            "SELECT coalesce((SELECT state FROM field_run WHERE id=?), 'failed')",
                            new String[]{id});
                    report.put("state", outcome).put("detail", detail);
                    db.receipt(CaptureMetrics.PREFIX + source, report);
                    CoverageOutbox.insertOnce(db, id, new JSONObject()
                            .put("receipt_id", "capture_summary-" + id)
                            .put("state", "capture_summary").put("at", ended)
                            .put("capture", report));
                }
                queued = SurveyExports.recordCompletion(this, db, id, "android");
                sql.setTransactionSuccessful();
            } finally {
                sql.endTransaction();
            }
            prefs.edit().remove(key).remove("lost/" + id).remove("gap/" + id)
                    .remove("coverageLost/" + id).apply();
            if (queued) SurveyExports.schedule(this);
        } catch (Exception failed) {
            fault(); // Leave the pending close intact for the next service start.
        }
    }

    @Override
    public void onDestroy() {
        main.removeCallbacks(tick);
        closing = true;
        finishRounds("Service interrupted · saved");
        EnvironmentEngine.get(this).detach(this, null);
        for (String src : new ArrayList<>(runs.keySet())) end(src, "interrupted");
        observing = false;
        if (wake.isHeld()) wake.release();
        io.post(() -> db.close());
        thread.quitSafely();
        super.onDestroy();
    }
}
