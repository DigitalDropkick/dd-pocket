package com.digitaldropkick.pocket;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.*;
import android.view.View;
import android.widget.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;
import org.json.*;

/** The same visible single-receiver workflow from Pocket, its mesh workspace and Sweep. */
public final class LoRaSurveyActivity extends Activity {
  static final int LOCATION = 684;

  static void open(Context c, boolean start, int preset, boolean gps) {
    c.startActivity(
        new Intent(c, LoRaSurveyActivity.class)
            .putExtra("start", start)
            .putExtra("preset", preset)
            .putExtra("gps", gps));
  }

  static void reconnect(Context c, String sessionId) {
    c.startActivity(
        new Intent(c, LoRaSurveyActivity.class)
            .putExtra("start", true)
            .putExtra("reconnect", sessionId));
  }

  private final Handler main = new Handler(Looper.getMainLooper());
  private final ExecutorService reader = Executors.newSingleThreadExecutor();
  private RfLedger db;
  private SharedPreferences request, options;
  private TextView port, outcome;
  private Button start, stop, choose, remember;
  private int attachment = -1;
  private Spinner duration;
  private EditText antenna;
  private CheckBox gps;
  private JSONObject latest;
  private boolean visible, reading, checkedRun, autoStart, askingLocation;
  private String readError = "", dialogKey = "";
  private final Runnable tick =
      new Runnable() {
        public void run() {
          if (!visible) return;
          update();
          loadRun();
          main.postDelayed(this, 1000);
        }
      };

  @Override
  public void onCreate(Bundle saved) {
    super.onCreate(saved);
    db = new RfLedger(this, false);
    attachment = saved == null ? getIntent().getIntExtra("attachment", -1) : saved.getInt("attachment", -1);
    request = HomeReceiver.prefs(this);
    options = getSharedPreferences("command-center", 0);
    autoStart =
        saved == null ? getIntent().getBooleanExtra("start", false) : saved.getBoolean("autoStart");
    askingLocation = saved != null && saved.getBoolean("askingLocation");
    PocketUi ui = new PocketUi(this, "LoRa survey", this::onBackPressed);
    LinearLayout card = ui.panel(ui.body);
    port = ui.info(card, "Checking Android USB…");
    outcome = ui.info(card, "Checking saved receiver status…");
    start = ui.button(card, "Start survey", true, this::startRequest);
    start.setEnabled(false);
    stop = ui.button(card, "Stop and save", false, this::stopRequest);
    choose = ui.button(card, "Choose receiver", false, () -> select(new ReceiverUsb(this)));
    ui.button(
        card,
        "Recheck USB",
        false,
        () -> {
          update();
          loadRun();
        });
    ui.section(ui.body, "Survey settings");
    ui.info(ui.body, "Duration");
    duration = RegistryForms.options(ui.body, "Survey duration", HomeReceiver.LABELS);
    int preset = saved != null ? saved.getInt("preset") : getIntent().getIntExtra("preset", -1);
    if (preset < 0) preset = options.getInt("receiver-duration", 2);
    duration.setSelection(Math.max(0, Math.min(preset, HomeReceiver.SECONDS.length - 1)));
    gps = new CheckBox(this);
    gps.setText("Record receiver GPS");
    gps.setChecked(
        saved != null ? saved.getBoolean("gps") : getIntent().getBooleanExtra("gps", true));
    ui.body.addView(gps);
    ui.body.addView(GnssEvidence.setting(this));
    ui.info(ui.body,GnssEvidence.NOTICE);
    ui.info(ui.body, "Antenna label");
    antenna =
        RegistryForms.input(
            ui.body,
            "Antenna label",
            saved != null
                ? saved.getString("antenna")
                : options.getString("receiver-antenna", "mobile"));
    ui.section(ui.body, "Automatic USB surveys");
    ui.info(ui.body, "Connect one radio and start a survey. While listening, remember it here. "
        + "Choose DD Pocket and Always in Android’s USB dialog if offered. "
        + "Reconnecting resumes the same survey. A new attachment while idle starts 10 minutes without GPS.");
    remember = ui.button(ui.body, "Remember radio", false, this::rememberRadio);
    ui.button(ui.body, "Live readings and history", false, () -> MeshWorkspace.open(this));
    ui.button(
        ui.body,
        "Saved surveys",
        false,
        () -> startActivity(new Intent(this, SavedResultsActivity.class)));
  }

  @Override
  protected void onSaveInstanceState(Bundle b) {
    super.onSaveInstanceState(b);
    b.putInt("preset", duration.getSelectedItemPosition());
    b.putBoolean("gps", gps.isChecked());
    b.putBoolean("askingLocation", askingLocation);
    b.putString("antenna", antenna.getText().toString());
    b.putBoolean("autoStart", autoStart);
    b.putInt("attachment", attachment);
  }

  private void loadRun() {
    if (reading) return;
    reading = true;
    reader.execute(
        () -> {
          JSONObject run = null;
          String error = "";
          try {
            JSONArray found =
                db.queryJson(
                    "SELECT body FROM receiver_run WHERE ended IS NULL ORDER BY started DESC LIMIT"
                        + " 1");
            if (found.length() == 0)
              found = db.queryJson("SELECT body FROM receiver_run ORDER BY started DESC LIMIT 1");
            run = found.optJSONObject(0);
          } catch (RuntimeException | JSONException ex) {
            error = "Receiver journal unavailable. Recheck USB to retry.";
          }
          JSONObject receipt = run;
          String failure = error;
          runOnUiThread(
              () -> {
                reading = false;
                if (!visible || isDestroyed()) return;
                latest = receipt;
                readError = failure;
                checkedRun = failure.isEmpty();
                if (checkedRun && attachment >= 0) handleAttachment();
                if (checkedRun && autoStart) {
                  autoStart = false;
                  String requestedSession = getIntent().getStringExtra("reconnect");
                  if (requestedSession == null
                      || (active() && requestedSession.equals(latest.optString("id"))))
                    startRequest();
                  update();
                } else update();
              });
        });
  }

  private void rememberRadio() {
    boolean ok = !RememberedRadio.node(this).isEmpty() ? RememberedRadio.forget(this)
        : radioRun() && RememberedRadio.enroll(this, latest);
    if (!ok) Toast.makeText(this, "A live verified radio with a USB serial is required. Retry while listening.",
        Toast.LENGTH_LONG).show();
    update();
  }

  private void handleAttachment() {
    int id = attachment;
    attachment = -1;
    ReceiverUsb usb = new ReceiverUsb(this);
    UsbDevice d = usb.find(id);
    if (usb.radios.size() != 1 || !usb.hasGrant(d) || !RememberedRadio.consume(id, SystemClock.elapsedRealtime())
        || HomeReceiver.pending(request) || HomeReceiver.dispatching(request)) return;
    // Existing surveys already re-enumerate. Wake a stopped service only for its own unexpired run.
    Intent service = new Intent(this, ReceiverService.class);
    if (active()) {
      if (!radioRun() || latest.optBoolean("paused")) return;
      service.setAction("attachment").putExtra("gps", latest.optInt("gps") == 1);
    } else {
      if (Rounds.active(this) || MeshPulse.temporarySweep(System.currentTimeMillis()) != null
          || !RememberedRadio.matches(this, d)) return;
      service.setAction("start").putExtra("device", id).putExtra("radio", true)
          .putExtra("gps", false).putExtra("seconds", RememberedRadio.SECONDS)
          .putExtra("antenna", "mobile").putExtra("automatic", true);
    }
    try {
      startForegroundService(service);
    } catch (RuntimeException rejected) {
      Toast.makeText(this, "USB detected. Tap Start or Reconnect to retry.", Toast.LENGTH_LONG).show();
    }
  }

  private boolean active() {
    return latest != null && latest.isNull("ended");
  }

  private boolean cycleOwner() {
    return active() && !latest.optString("round_owner").isEmpty();
  }

  private boolean radioRun() {
    return active() && latest.optBoolean("radio", true);
  }

  private boolean reconnectable() {
    if (!radioRun()) return false;
    String state = latest.optString("state");
    return "awaiting_usb".equals(state) || "disconnected".equals(state);
  }

  private void startRequest() {
    if (!checkedRun || HomeReceiver.pending(request) || HomeReceiver.dispatching(request)) return;
    if (active() && !reconnectable()) {
      update();
      return;
    }
    String label = antenna.getText().toString().trim();
    if (!label.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,39}")) {
      antenna.setError("Use 1–40 letters, numbers, underscores or hyphens.");
      return;
    }
    int preset = duration.getSelectedItemPosition();
    options.edit().putInt("receiver-duration", preset).putString("receiver-antenna", label).apply();
    HomeReceiver.begin(
        this, preset, label, gps.isChecked() && !active(), active() ? latest.optString("id") : "");
    update();
  }

  private void select(ReceiverUsb usb) {
    if (!HomeReceiver.pending(request) || usb.radios.size() < 2) return;
    String key =
        usb.radios.stream()
            .map(d -> Integer.toString(d.getDeviceId()))
            .collect(Collectors.joining(","));
    if (key.equals(dialogKey)) return;
    dialogKey = key;
    String[] names =
        usb.radios.stream()
            .map(d -> "USB device " + d.getDeviceId() + " · 239a:8029")
            .toArray(String[]::new);
    String token = request.getString("request", "");
    new AlertDialog.Builder(this)
        .setTitle("Choose the receiving radio")
        .setItems(
            names,
            (d, i) -> {
              if (token.equals(request.getString("request", "")))
                request
                    .edit()
                    .putBoolean("chosen", true)
                    .putInt("device", usb.radios.get(i).getDeviceId())
                    .apply();
              update();
            })
        .setNegativeButton(
            "Cancel", (d, i) -> HomeReceiver.finish(this, "Survey request canceled."))
        .setOnCancelListener(d -> HomeReceiver.finish(this, "Survey request canceled."))
        .setOnDismissListener(d -> dialogKey = "")
        .show();
  }

  private void update() {
    if (!visible) return;
    ReceiverUsb usb = new ReceiverUsb(this);
    String pinned = RememberedRadio.node(this);
    boolean canRemember = checkedRun && radioRun() && !cycleOwner()
        && "listening".equals(latest.optString("state")) && !latest.optBoolean("automatic");
    remember.setEnabled(!pinned.isEmpty() || canRemember);
    remember.setText(!pinned.isEmpty() ? "Forget " + pinned + " · disable auto-start"
        : canRemember ? "Remember " + latest.optString("node") + " for auto-start"
        : "Start listening to remember a radio");
    String connection = usb.status();
    if (!pinned.isEmpty()) connection += "\nAuto-start · " + pinned + " · 10 min · GPS off";
    port.setText(connection);
    if (request.contains("request") && !HomeReceiver.pending(request))
      HomeReceiver.finish(this, "USB wait expired. Tap Start or Reconnect to try again.");
    boolean pending = HomeReceiver.pending(request);
    String sid = request.getString("sid", "");
    if (pending
        && checkedRun
        && (active() ? !latest.optString("id").equals(sid) : !sid.isEmpty())) {
      HomeReceiver.finish(this, "Receiver session changed. Review its current status.");
      pending = false;
    }
    ReceiverUsb.Step step = ReceiverUsb.Step.WAIT;
    if (pending && checkedRun) {
      int id = request.getInt("device", -1);
      UsbDevice d = usb.find(id);
      if (d == null && id >= 0 && request.getBoolean("chosen", false)) {
        HomeReceiver.finish(this, "Selected receiver disconnected. Start again to choose a radio.");
        update();
        return;
      }
      if (d == null && id >= 0) HomeReceiver.forgetAttachment(request);
      if (d == null && usb.radios.size() == 1) d = usb.radios.get(0);
      boolean needsGps =
          request.getBoolean("gps", false)
              && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                  != PackageManager.PERMISSION_GRANTED;
      step =
          ReceiverUsb.next(
              usb.radios.size(), d != null, usb.hasGrant(d), request.contains("attempt"), needsGps);
      switch (step) {
        case ASK_USB:
          HomeReceiver.ask(this, usb, d);
          break;
        case ASK_GPS:
          if (request.getInt("device", -1) != d.getDeviceId())
            request.edit().putInt("device", d.getDeviceId()).apply();
          if (!askingLocation) {
            askingLocation = true;
            requestPermissions(
                new String[] {
                  Manifest.permission.ACCESS_COARSE_LOCATION,
                  Manifest.permission.ACCESS_FINE_LOCATION
                },
                LOCATION);
          }
          break;
        case READY:
          HomeReceiver.dispatch(this, d);
          break;
        default:
          break;
      }
    }
    pending = HomeReceiver.pending(request);
    boolean dispatching = HomeReceiver.dispatching(request) && !active();
    start.setText(reconnectable() ? "Reconnect receiver" : "Start survey");
    start.setVisibility(active() && !reconnectable() ? View.GONE : View.VISIBLE);
    start.setEnabled(checkedRun && !pending && !dispatching);
    stop.setVisibility(pending || (radioRun() && !cycleOwner()) ? View.VISIBLE : View.GONE);
    stop.setText(pending ? "Cancel USB request" : "Stop and save");
    choose.setVisibility(
        pending && usb.radios.size() > 1 && usb.find(request.getInt("device", -1)) == null
            ? View.VISIBLE
            : View.GONE);
    boolean editable = !pending && !dispatching && !active();
    duration.setEnabled(editable);
    gps.setEnabled(editable);
    antenna.setEnabled(editable);
    String msg = request.getString("note", "");
    if (!readError.isEmpty()) msg = readError;
    else if (pending) {
      long left =
          (HomeReceiver.WAIT_MS
                  - (SystemClock.elapsedRealtime() - request.getLong("elapsed", 0))
                  + 999)
              / 1000;
      String waiting;
      switch (step) {
        case ASK_GPS:
          waiting = "Waiting for receiver GPS permission";
          break;
        case ASK_USB:
        case WAIT_FOR_GRANT:
          waiting = "Waiting for Android USB permission";
          break;
        case CHOOSE:
          waiting = "Choose which radio to use";
          break;
        default:
          waiting = "Waiting for a USB receiver";
      }
      msg = waiting + " · " + left + " s left";
    } else if (active()) {
      msg = HomeReceiver.status(this, latest) + "\n" + latest.optString("detail", "");
      if (cycleOwner())
        msg +=
            "\n"
                + "This receiver belongs to the active collection cycle. Stop and save from the"
                + " cycle controls.";
      else if (!radioRun())
        msg =
            "An independent GPS survey is running. Finish it from its receiver controls before"
                + " starting LoRa.";
      if (reconnectable()
          && request.getLong("wall", 0) >= RfEvidence.ms(latest, "started")
          && request.getString("note", "").contains("declined"))
        msg += "\n" + request.getString("note", "");
    } else if (latest != null
        && (msg.isEmpty() || RfEvidence.ms(latest, "ended") >= request.getLong("wall", 0)))
      msg = HomeReceiver.status(this, latest);
    if (!active()
        && !pending
        && !dispatching
        && request.contains("dispatch")
        && "Opening USB receiver · waiting for handshake".equals(msg))
      msg = "No active survey confirmed. Tap Start to retry.";
    outcome.setText(
        msg.isEmpty() ? "Ready to start. The survey clock begins after USB access." : msg);
  }

  private void stopRequest() {
    if (HomeReceiver.pending(request)) HomeReceiver.finish(this, "USB request canceled.");
    else if (active())
      startService(
          new Intent(this, ReceiverService.class)
              .setAction("stop")
              .putExtra("sid", latest.optString("id")));
    update();
    loadRun();
  }

  @Override
  public void onRequestPermissionsResult(int code, String[] permissions, int[] grants) {
    super.onRequestPermissionsResult(code, permissions, grants);
    if (code != LOCATION) return;
    askingLocation = false;
    if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
        != PackageManager.PERMISSION_GRANTED)
      HomeReceiver.finish(
          this,
          "Precise GPS permission declined. Turn off Record receiver GPS to start a radio-only"
              + " survey.");
    update();
  }

  private final BroadcastReceiver attachments =
      new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent intent) {
          // Treat the broadcast only as a wakeup. Enumerate from UsbManager on every decision.
          if (visible) update();
        }
      };

  @Override
  protected void onResume() {
    super.onResume();
    visible = true;
    checkedRun = false;
    IntentFilter filter = new IntentFilter(UsbManager.ACTION_USB_DEVICE_ATTACHED);
    filter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
    if (Build.VERSION.SDK_INT >= 33)
      registerReceiver(attachments, filter, Context.RECEIVER_NOT_EXPORTED);
    else registerReceiver(attachments, filter);
    main.post(tick);
  }

  @Override
  protected void onPause() {
    visible = false;
    main.removeCallbacks(tick);
    unregisterReceiver(attachments);
    super.onPause();
  }

  @Override
  public void onBackPressed() {
    if (HomeReceiver.pending(request)) HomeReceiver.finish(this, "USB request canceled.");
    super.onBackPressed();
  }

  @Override
  protected void onDestroy() {
    main.removeCallbacks(tick);
    reader.execute(db::close);
    reader.shutdown();
    super.onDestroy();
  }
}
