package com.digitaldropkick.pocket;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.hardware.usb.*;
import android.os.Bundle;
import android.os.SystemClock;
import android.widget.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

/** Only a visible, same-signer companion can request these narrowly defined operations. */
public final class SweepAction extends Activity {
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private RfLedger ledger;
  private SharedPreferences settings;
  private boolean starting;
  private boolean skipUsb;
  private int radioId = -1;
  private int awaitingUsb = -1;
  private long grantDeadline;
  private String attempt = "";
  private SharedPreferences consent;

  private void clearGrant() {
    awaitingUsb = -1;
    if (attempt.equals(consent.getString("pending", "")))
      consent.edit().remove("pending").remove("returned").apply();
    attempt = "";
  }

  private void waiting() {
    PocketUi ui = new PocketUi(this, "USB permission", this::finish);
    ui.info(
        ui.body,
        "Waiting for Android to allow the selected LoRa receiver. The collection settings will"
            + " resume here.");
    ui.button(ui.body, "Cancel request", false, this::finish);
  }

  private boolean visible;
  private final Runnable checkGrant = this::checkGrant;

  private void checkGrant() {
    if (!visible || awaitingUsb < 0) return;
    ReceiverUsb usb = new ReceiverUsb(this);
    UsbDevice device = usb.find(awaitingUsb);
    if (SystemClock.elapsedRealtime() >= grantDeadline
        || !attempt.equals(consent.getString("pending", ""))) {
      clearGrant();
      withoutUsb("The USB request timed out.");
    } else if (device != null && usb.hasGrant(device)) {
      clearGrant();
      prepare();
    } else if (device == null || attempt.equals(consent.getString("returned", ""))) {
      clearGrant();
      withoutUsb(
          device == null
              ? usb.status()
              : "USB access was not granted.");
    } else getWindow().getDecorView().postDelayed(checkGrant, 400);
  }

  @Override
  protected void onResume() {
    super.onResume();
    visible = true;
    checkGrant();
  }

  @Override
  protected void onPause() {
    visible = false;
    getWindow().getDecorView().removeCallbacks(checkGrant);
    super.onPause();
  }

  @Override
  protected void onSaveInstanceState(Bundle state) {
    super.onSaveInstanceState(state);
    state.putInt("awaitingUsb", awaitingUsb);
    state.putBoolean("skipUsb", skipUsb);
    state.putLong("grantDeadline", grantDeadline);
    state.putInt("radioId", radioId);
    state.putString("attempt", attempt);
  }

  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    settings = getSharedPreferences("sweep-options", 0);
    consent = getSharedPreferences("sweep-usb-consent", 0);
    ledger = new RfLedger(this, false);
    String action = getIntent().getStringExtra("operation");
    if (action == null) {
      finish();
      return;
    }
    switch (action) {
      case "lora":
        LoRaSurveyActivity.open(this, true, -1, true);
        finish();
        break;
      case "station-settings":
        startActivity(new Intent(this, StationSettings.class));
        finish();
        break;
      case "station":
      case "start":
        starting = true;
        if (state != null) {
          awaitingUsb = state.getInt("awaitingUsb", -1);
          skipUsb = state.getBoolean("skipUsb", false);
          grantDeadline = state.getLong("grantDeadline", 0);
          radioId = state.getInt("radioId", -1);
          attempt = state.getString("attempt", "");
        }
        if (awaitingUsb < 0) permissions();
        else waiting();
        break;
      case "settings":
        options();
        break;
      case "stop":
        {
          SharedPreferences p = Rounds.prefs(this);
          if (p.getBoolean("sweep",false) && StationMode.stopMatches(
                  p.getString("id",""), p.getBoolean(StationMode.KEY,false),p.getString(StationMode.SERIES,""),
                  getIntent().getStringExtra("run"),getIntent().getStringExtra("series")))
            startService(
                new Intent(this, FieldCaptureService.class)
                    .setAction(Rounds.STOP)
                    .putExtra("sweepStop", getIntent().getStringExtra("run"))
                    .putExtra("series",getIntent().getStringExtra("series")));
          finish();
          break;
        }
      case "baseline":
      case "enroll":
      case "bssid-history":
      case "ap-clients":
      case "signal-trend":
      case "fields":
      case "raw":
        identity(action);
        break;
      case "sites":
        BaselineManager.open(this);
        finish();
        break;
      case "wifi-recovery":
        if (!new RoundNative(this).recoveryReview().isEmpty())
          startActivity(new Intent(this, AdvancedWifiActivity.class).putExtra("review_recovery", true));
        finish();
        break;
      case "capabilities":
        capabilities();
        break;
      case "integration":
        startActivity(new Intent(this, DashboardActivity.class).putExtra("page", "Integration"));
        finish();
        break;
      case "run-export":
        RunExportActivity.open(this,getIntent().getStringExtra("folder"));
        finish();
        break;
      case "rebuild":
        worker.execute(
            () -> {
              try {
                SweepSessions.repack(this, getIntent().getStringExtra("folder"));
              } catch (Exception e) {
                android.util.Log.e("Sweep", "Repack", e);
              }
              runOnUiThread(this::finish);
            });
        break;
      default:
        finish();
    }
  }

  private void capabilities() {
    LinearLayout f = RegistryForms.form(this);
    for (String[] row :
        new String[][] {
          {
            "Bluetooth LE",
            "Advertisements, address and local bond clues, RSSI, advertised names, services,"
                + " company data and public advertisement bytes when Android supplies them."
          },
          {
            "Android Wi-Fi",
            "AP BSSID and SSID, frequency, channel width, security capabilities, Wi-Fi standard and"
                + " RSSI. Cached results retain their observation time."
          },
          {
            "Root Wi-Fi",
            "A single tuned channel receives beacons. Each row retains receiver time, BSSID,"
                + " frequency, RSSI and its original log reference. Around me offers a separate"
                + " scoped channel hold for client transmissions."
          },
          {
            "Bluetooth Classic",
            "Optional discovery sends inquiries and pauses BLE. Use the last 30 seconds or a"
                + " selected interval on repeated cycles. A busy Bluetooth link can skip it."
          },
          {
            "Phone Bluetooth",
            "Local adapter state, bonding, connection and discoverability events appear in Readings"
                + " → Phone Bluetooth. They describe this phone."
          },
          {
            "LoRa / USB",
            "Attach a supported Meshtastic receiver. Fresh RF packets, local packets, cached nodes,"
                + " hop metadata and receiver-link RSSI or SNR retain their classifications."
                + " Available receiver events are in Readings."
          },
          {
            "Receiver GPS",
            "Fix time, coordinates, accuracy and other fields reported by Android. These place the"
                + " receiving handset. A missing fix leaves the observation unlocated."
          },
          {
            "Additional handset hardware",
            "NFC needs a deliberate close-range interaction. Cellular APIs can describe the modem’s"
                + " serving and reported neighboring cells. Cameras, motion and environmental"
                + " sensors describe the receiving phone or its surroundings. These sources are"
                + " outside this recording cycle."
          }
        }) {
      RegistryForms.text(f, row[0]);
      RegistryForms.text(f, row[1]);
    }
    new AlertDialog.Builder(this)
        .setTitle("What each receiver measures")
        .setView(RegistryForms.scroll(this, f))
        .setPositiveButton("Done", (d, w) -> finish())
        .setOnCancelListener(d -> finish())
        .show();
  }

  private void message(String text) {
    new AlertDialog.Builder(this)
        .setTitle("Pocket Sweep")
        .setMessage(text)
        .setPositiveButton("Done", (d, w) -> finish())
        .setOnCancelListener(d -> finish())
        .show();
  }

  private void withoutUsb(String reason) {
    new AlertDialog.Builder(this)
        .setTitle("LoRa unavailable")
        .setMessage(reason + " You can still use the other receivers for this survey.")
        .setPositiveButton("Continue without LoRa", (d, w) -> {
          skipUsb = true;
          prepare();
        })
        .setNegativeButton("Cancel", (d, w) -> finish())
        .setOnCancelListener(d -> finish())
        .show();
  }

  private void permissions() {
    List<String> needed = new ArrayList<>();
    for (String p :
        new String[] {
          Manifest.permission.BLUETOOTH_SCAN,
          Manifest.permission.BLUETOOTH_CONNECT,
          Manifest.permission.ACCESS_FINE_LOCATION
        }) if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) needed.add(p);
    if (needed.contains(Manifest.permission.ACCESS_FINE_LOCATION))
      needed.add(Manifest.permission.ACCESS_COARSE_LOCATION);
    if (needed.isEmpty()) prepare();
    else requestPermissions(needed.toArray(new String[0]), 1);
  }

  @Override
  public void onRequestPermissionsResult(int n, String[] p, int[] grants) {
    super.onRequestPermissionsResult(n, p, grants);
    if (n == 1
        && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
            == PackageManager.PERMISSION_GRANTED
        && checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN)
            == PackageManager.PERMISSION_GRANTED
        && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
            == PackageManager.PERMISSION_GRANTED) prepare();
    else
      message(
          "Pocket needs Nearby devices and precise location for its Android Wi-Fi and Bluetooth"
              + " recorders. You can grant these in Pocket’s app settings.");
  }

  private String profile() {
    return settings.getString("plan", "dual");
  }

  private boolean rootRequested() {
    // Keep saved choices. New receivers may have no native backend or recovery tooling.
    return settings.getBoolean("root", "LE2115".equals(android.os.Build.MODEL));
  }

  private String description() {
    BeaconPlan plan = BeaconPlan.fromId(profile());
    return plan == null ? CustomBeaconPlan.parse(profile()).summary() : plan.label;
  }

  private void options() {
    LinearLayout f = RegistryForms.form(this);
    SurveyLocation location = new SurveyLocation(this, f);
    CheckBox root = choice(f, "Root Wi-Fi beacon listening", rootRequested());
    if (!"LE2115".equals(android.os.Build.MODEL))
      RegistryForms.text(f, "Leave root off on Android-only phones. Native listening requires"
          + " a validated driver, backend and recovery path.");
    TextView plan = RegistryForms.text(f, description());
    // Keep the draft local until the whole settings form is saved.
    String[] draft = {profile()};
    Button timing = new Button(this);
    timing.setText("Set seconds per channel");
    f.addView(timing);
    timing.setOnClickListener(
        v ->
            new ChannelDwellEditor(
                this,
                draft[0].startsWith("custom-") ? draft[0] : settings.getString("custom", CustomBeaconPlan.DEFAULT),
                p -> {
                  draft[0] = p.profile;
                  plan.setText(p.summary());
                }));
    CheckBox classic =
        choice(
            f,
            "Bluetooth Classic inquiry when Bluetooth is free",
            settings.getBoolean("classic", false));
    CheckBox gps = choice(f, "Receiver GPS fixes", settings.getBoolean("gps", true));
    CheckBox originals = choice(f, GnssEvidence.LABEL, GnssEvidence.selected(this));
    RegistryForms.text(f,GnssEvidence.NOTICE);
    CheckBox usb =
        choice(
            f, "LoRa when an authorized USB radio is attached", settings.getBoolean("usb", true));
    CheckBox repeat =
        choice(f, "Repeat until stopped", settings.getBoolean("repeat", false));
    RegistryForms.text(f,"Recording cycle when repeating");
    Spinner cycle = RegistryForms.options(f, "Repeating recording cycle",
            "20 minutes", "40 minutes", "60 minutes");
    cycle.setSelection(Rotation.choice(Rotation.REPEAT_MINUTES, settings.getInt("repeatCycle",20)));
    RegistryForms.text(f, "Stop and save when repeating");
    Spinner stop = RegistryForms.options(f, "Stop and save when repeating", SweepLimit.LABELS);
    stop.setSelection(Rotation.choice(SweepLimit.MINUTES, settings.getInt(SweepLimit.CHOICE,0)));
    int[] clock = {settings.getInt(SweepLimit.AT, 7 * 60)};
    Button time = new Button(this);
    f.addView(time);
    TextView budget = RegistryForms.text(f,"");
    RegistryForms.text(f,"Custom tuning requests the full time per channel. Review measured dwell and any gaps after capture. Groups reserve one managed Wi-Fi minute after verified recovery. Android can decline a scan.");
    RegistryForms.text(f,"Root channels per group");
    Spinner groups = RegistryForms.options(f,"Custom root channels per group",
            "Whole plan","1 channel","3 channels","6 channels");
    groups.setSelection(Rotation.choice(Rotation.GROUPS,settings.getInt("groupSize",3)));
    RegistryForms.text(f, "Optional Classic discovery transmits inquiries and pauses BLE. Leave it off for continuous BLE listening.");
    RegistryForms.text(f,"Classic inquiry interval");
    Spinner inquiry = RegistryForms.options(f,"Classic inquiry when Bluetooth is free",
            "Last 30 seconds only","Every minute","Every 2 minutes","Every 5 minutes");
    inquiry.setSelection(Rotation.choice(Rotation.CLASSIC,settings.getInt("classicMinutes",2)));
    CheckBox balanced = choice(f, BleWindow.OPTION, settings.getBoolean(BleWindow.BALANCED, false));
    RegistryForms.text(f, BleWindow.EXPLAIN);
    CheckBox motion = choice(f, ReceiverContext.LABEL, settings.getBoolean(ReceiverContext.OPTION, false));
    RegistryForms.text(f, ReceiverContext.EXPLAIN);
    CheckBox meshFilter = choice(f, BleWindow.MESH_LABEL, settings.getBoolean(BleWindow.MESH, false));
    RegistryForms.text(f, BleWindow.MESH_NOTE);
    Runnable describe = () -> {
      boolean repeats = repeat.isChecked();
      boolean grouped = repeats && root.isChecked() && draft[0].startsWith("custom-");
      cycle.setEnabled(repeats);
      groups.setEnabled(grouped);
      inquiry.setEnabled(repeats && classic.isChecked());
      int requested = Rotation.REPEAT_MINUTES[Math.max(0,cycle.getSelectedItemPosition())];
      int batch = grouped ? Rotation.GROUPS[Math.max(0,groups.getSelectedItemPosition())] : 0;
      int effective = repeats ? Rotation.repeatMinutes(root.isChecked(),draft[0],batch,requested)
          : root.isChecked() ? Rotation.cycleMinutes(draft[0],0) : 10;
      stop.setEnabled(repeats);
      int choice = repeats ? SweepLimit.MINUTES[Math.max(0,stop.getSelectedItemPosition())] : 0;
      time.setVisibility(choice == SweepLimit.CLOCK ? android.view.View.VISIBLE : android.view.View.GONE);
      time.setText(String.format(java.util.Locale.US,"Choose local stop · %02d:%02d",clock[0]/60,clock[0]%60));
      String limit = "";
      if (choice != 0) {
        long wall = System.currentTimeMillis();
        try {
          long span = SweepLimit.length(choice, clock[0], wall, java.time.ZoneId.systemDefault());
          limit = "\nIf started now, save " + SweepLimit.when(wall + span);
          if (root.isChecked()) limit += SweepBudget.timedWarning(draft[0],batch,span);
        } catch (IllegalArgumentException invalid) {
          limit = "\n" + invalid.getMessage();
        }
        limit += "\n" + SweepLimit.RULE;
      }
      budget.setText((repeats ? "Repeat · " : "Single pass · ") + effective + " min"
          + (repeats && effective != requested ? " · longer cycle required for selected dwell and recovery" : "")
          + (root.isChecked() ? "\n"+SweepBudget.describe(draft[0],batch) : "") + limit);
    };
    AdapterView.OnItemSelectedListener changed = new AdapterView.OnItemSelectedListener() {
      public void onItemSelected(AdapterView<?> v, android.view.View row, int index, long id) {
        describe.run();
      }
      public void onNothingSelected(AdapterView<?> v) {}
    };
    stop.setOnItemSelectedListener(changed);
    time.setOnClickListener(view -> new TimePickerDialog(this, (picker,h,m) -> {
      clock[0] = h * 60 + m;
      describe.run();
    },clock[0]/60,clock[0]%60,true).show());
    cycle.setOnItemSelectedListener(changed);
    groups.setOnItemSelectedListener(changed);
    for (CheckBox option : new CheckBox[]{repeat,classic,root})
      option.setOnCheckedChangeListener((v,checked)->describe.run());
    plan.addTextChangedListener(new android.text.TextWatcher() {
      public void beforeTextChanged(CharSequence v,int a,int b,int c) {}
      public void onTextChanged(CharSequence v,int a,int b,int c) {}
      public void afterTextChanged(android.text.Editable text) { describe.run(); }
    });
    describe.run();
    RegistryForms.text(f, "Repeat ends at your timed stop, a manual stop or a safety stop. A single pass saves automatically.");
    new AlertDialog.Builder(this)
        .setTitle("Receiver settings")
        .setNeutralButton("Station", (d,w) -> {startActivity(new Intent(this,StationSettings.class));finish();})
        .setView(RegistryForms.scroll(this, f))
        .setPositiveButton(
            "Save",
            (d, w) -> {
              SharedPreferences.Editor edit = settings.edit();
              if (draft[0].startsWith("custom-"))
                edit.putString("custom", draft[0]).putString("plan", draft[0]);
              edit.putBoolean("root", root.isChecked())
                  .putBoolean("gps", gps.isChecked())
                  .putBoolean(GnssEvidence.KEY, originals.isChecked())
                  .putBoolean("usb", usb.isChecked())
                  .putBoolean("repeat", repeat.isChecked())
                  .putInt(SweepLimit.CHOICE,SweepLimit.MINUTES[stop.getSelectedItemPosition()])
                  .putInt(SweepLimit.AT, clock[0])
                  .putInt("repeatCycle",Rotation.REPEAT_MINUTES[cycle.getSelectedItemPosition()])
                  .putInt("groupSize",Rotation.GROUPS[groups.getSelectedItemPosition()])
                  .putInt("classicMinutes",Rotation.CLASSIC[inquiry.getSelectedItemPosition()])
                  .putBoolean("classic", classic.isChecked())
                  .putBoolean(BleWindow.BALANCED, balanced.isChecked())
                  .putBoolean(ReceiverContext.OPTION, motion.isChecked())
                  .putBoolean(BleWindow.MESH, meshFilter.isChecked())
                  .putString("location", location.token())
                  .apply();
              finish();
            })
        .setOnCancelListener(d -> finish())
        .show();
  }

  private CheckBox choice(LinearLayout f, String title, boolean on) {
    CheckBox b = new CheckBox(this);
    b.setText(title);
    b.setChecked(on);
    f.addView(b);
    return b;
  }

  private void prepare() {
    if (!starting) return;
    if (Rounds.active(this)) {
      message("Pocket already has a cycle running. Its readings are available in Sweep.");
      return;
    }
    if ("station".equals(getIntent().getStringExtra("operation"))) {
      starting=false;
      if (!StationMode.valid(StationMode.target(this))) {
        startActivity(new Intent(this,StationSettings.class)); finish(); return;
      }
      String hold=StationMode.preflight(this);
      if (!hold.isEmpty()) {message(hold+" · station did not start"); return;}
      if (RoundNative.busy(this)) {message("Finish native Wi-Fi recovery before starting the station.");return;}
      try {startForegroundService(StationMode.request(this));finish();}
      catch(RuntimeException failure){message("Android declined station recording.");}
      return;
    }
    boolean root = rootRequested();
    boolean repeat = settings.getBoolean("repeat", false);
    new RoundNative(this).refreshForSweep(root);
    ReceiverUsb usb = new ReceiverUsb(this);
    List<UsbDevice> devices = usb.radios;
    boolean wantUsb = settings.getBoolean("usb", true) && !skipUsb;
    if (wantUsb && radioId >= 0 && usb.find(radioId) == null) {
      withoutUsb("Selected receiver disconnected. " + usb.status());
      return;
    }
    if (wantUsb && devices.size() > 1 && radioId < 0) {
      String[] names =
          devices.stream()
              .map(d -> "USB " + d.getDeviceId() + " · " + d.getProductName())
              .toArray(String[]::new);
      new AlertDialog.Builder(this)
          .setTitle("Choose the receiving radio")
          .setItems(
              names,
              (d, n) -> {
                radioId = devices.get(n).getDeviceId();
                prepare();
              })
          .setOnCancelListener(d -> finish())
          .show();
      return;
    }
    UsbDevice selected = null;
    if (wantUsb)
      for (UsbDevice device : devices)
        if (devices.size() == 1 || device.getDeviceId() == radioId) selected = device;
    if (selected != null && !usb.hasGrant(selected)) {
      radioId = awaitingUsb = selected.getDeviceId();
      grantDeadline = SystemClock.elapsedRealtime() + HomeReceiver.WAIT_MS;
      attempt = UUID.randomUUID().toString();
      consent.edit().putString("pending", attempt).remove("returned").apply();
      waiting();
      try {
        UsbGrant.request(this, usb.manager, selected, UsbGrant.CYCLE, attempt);
        getWindow().getDecorView().postDelayed(checkGrant, 400);
      } catch (RuntimeException failure) {
        clearGrant();
        withoutUsb("Android could not request USB permission. " + new ReceiverUsb(this).status());
      }
      return;
    }
    int groupSize=repeat && root && profile().startsWith("custom-") ? settings.getInt("groupSize",3) : 0;
    int classicMinutes=repeat && settings.getBoolean("classic",false) ? settings.getInt("classicMinutes",2) : 0;
    int selectedCycle = Rotation.selected(settings.getInt("repeatCycle",20));
    int stopChoice = repeat ? settings.getInt(SweepLimit.CHOICE, 0) : 0;
    long wall = System.currentTimeMillis(), span;
    try {
      span = SweepLimit.length(stopChoice, settings.getInt(SweepLimit.AT, 7*60),
          wall, java.time.ZoneId.systemDefault());
    } catch (IllegalArgumentException invalid) {
      message(invalid.getMessage());
      return;
    }
    long cutoff = stopChoice == SweepLimit.CLOCK ? SystemClock.elapsedRealtime()+span : 0;
    Intent request =
        new Intent(this, FieldCaptureService.class)
            .putExtra(SweepLimit.CHOICE, stopChoice)
            .setAction(Rounds.ACTION)
            .putExtra("cycle", 10)
            .putExtra("repeatCycle", selectedCycle)
            .putExtra("minutes", 0)
            .putExtra("sweep", true)
            .putExtra(BleWindow.BALANCED, settings.getBoolean(BleWindow.BALANCED, false))
            .putExtra(ReceiverContext.OPTION, settings.getBoolean(ReceiverContext.OPTION, false))
            .putExtra(BleWindow.MESH, settings.getBoolean(BleWindow.MESH, false))
            .putExtra("onePass", !repeat)
            .putExtra("groupSize",groupSize).putExtra("classicMinutes",classicMinutes)
            .putExtra("root", root)
            .putExtra("localRoot", root)
            .putExtra("rootProfile", profile())
            .putExtra("locationChoice", settings.getString("location", ""))
            .putExtra("classic", settings.getBoolean("classic", false))
            .putExtra("gps", settings.getBoolean("gps", true))
            .putExtra("usbUnavailable", settings.getBoolean("usb", true) && selected == null)
            .putExtra("device", selected == null ? -1 : selected.getDeviceId())
            .putExtra("radio", selected != null)
            .putExtra(
                "antenna",
                getSharedPreferences("command-center", 0).getString("antenna", "mobile"));
    Runnable go =
        () -> {
          starting = false;
          try {
            if (span > 0) {
              String problem = SweepLimit.preflight(this,request.getBooleanExtra(SweepLimit.SUPERVISE,false));
              if (!problem.isEmpty()) { message(problem + " · timed repeat did not start."); return; }
              long tick = SystemClock.elapsedRealtime();
              long end = cutoff == 0 ? tick + span : cutoff;
              if (end - tick < Rounds.MINUTE) { message("Stop time too close. Choose a new time."); return; }
              request.putExtra(SweepLimit.END, end);
            }
            startForegroundService(request);
            finish();
          } catch (RuntimeException e) {
            message("Android declined collection: " + e.getMessage());
          }
        };
    String timed = span == 0 ? "" : "Auto-save " + SweepLimit.when(wall + span)
        + " if started now. " + SweepLimit.RULE;
    int supervisedMinutes = Math.min(60, Rotation.repeatMinutes(root,profile(),groupSize,selectedCycle));
    Runnable supervise = () -> new AlertDialog.Builder(this)
        .setTitle("Supervise the first cycle?")
        .setMessage("Stay with the phone. Only for this run’s first "+supervisedMinutes
            +" minutes or until the earlier timed stop, the Pocket stop changes from 39°C to 40°C. "
            +"Stop and save if the phone gets hot. Android thermal warnings, battery health, missing readings, "
            +"loss of power and all Wi-Fi recovery checks still apply. The 39°C stop returns at rollover. "
            +"A pass may span cycles. This choice is never saved as a preference.")
        .setPositiveButton("Start supervised cycle",(d,w) -> {
          request.putExtra(SweepLimit.SUPERVISE,true);
          go.run();
        })
        .setNegativeButton("Cancel",(d,w) -> finish()).setOnCancelListener(d -> finish()).show();
    if (!root) {
      if (span == 0) go.run();
      else new AlertDialog.Builder(this).setTitle("Start timed repeat?")
          .setMessage(timed).setPositiveButton("Start timed collection", (d,w) -> go.run())
          .setNeutralButton("Supervise…",(d,w) -> supervise.run())
          .setNegativeButton("Cancel",(d,w) -> finish()).setOnCancelListener(d -> finish()).show();
      return;
    }
    String extra =
        FieldDashboard.linkedTree(this) == null
            ? "\n\n"
                + "Native originals will stay in Termux. Link DD-Pocket-Reports in Pocket"
                + " integration to display them here and include them in your ZIP."
            : "";
    int minutes = repeat ? Rotation.repeatMinutes(true,profile(),groupSize,selectedCycle)
            : Rotation.cycleMinutes(profile(),0);
    String schedule = repeat
        ? (span == 0 ? "Repeat until stopped" : timed) + " · "+minutes+" min recording cycles. Stop and save creates the ZIP."
          +(minutes!=selectedCycle?"\nExtended from "+selectedCycle+" min to keep the complete dwell and recovery window.":"")
          +(groupSize>0?"\nRotate in groups of up to "+groupSize+" channels. Reserve one managed Wi-Fi minute after each recovery. Android can decline scans. A pass may span cycles.":"")
        : "One " + minutes + " min pass. Pocket saves the readings and builds the ZIP automatically.";
    String queue = RoundNative.busy(this)
        ? "\n\nPocket checks the previous Wi-Fi recovery first. Other receivers can start"
            + " while Wi-Fi waits for verification and a safe time slot."
        : "";
    AlertDialog.Builder startDialog = new AlertDialog.Builder(this)
        .setTitle("Start collection?")
        .setMessage(
            schedule + "\n" + SweepBudget.describe(profile(), groupSize)
                + SweepBudget.timedWarning(profile(),groupSize,span) + queue + "\n\nRoot Wi-Fi · " + description()
                + ". Managed Wi-Fi pauses during the slot. During powered screen-off recovery,"
                + " Android may run a due scan after managed mode returns. Managed recording"
                + " waits for verified recovery. The local watchdog remains active."
                + (settings.getBoolean("classic", false)
                    ? (classicMinutes>0?" Classic every "+classicMinutes+" min when free. BLE resumes after inquiry.":" Bluetooth Classic runs last if Bluetooth is free.") : "")
                + extra)
        .setPositiveButton("Start authorized collection", (d, w) -> go.run());
    if (span > 0) startDialog.setNeutralButton("Supervise…",(d,w) -> supervise.run());
    startDialog
        .setNegativeButton("Cancel", (d, w) -> finish())
        .setOnCancelListener(d -> finish())
        .show();
  }

  private void identity(String mode) {
    String src = getIntent().getStringExtra("src"), key = getIntent().getStringExtra("key");
    if (src == null || key == null) {
      finish();
      return;
    }
    worker.execute(
        () -> {
          try (Cursor cur =
              ledger
                  .getReadableDatabase()
                  .rawQuery(
                      "SELECT row FROM observation WHERE src=? AND k=?", new String[] {src, key})) {
            if (!cur.moveToFirst())
              throw new IllegalArgumentException(
                  "This reading has not reached the saved journal yet.");
            JSONObject row = new JSONObject(cur.getString(0));
            runOnUiThread(
                () -> {
                  if (isFinishing()) return;
                  if ("baseline".equals(mode)) {
                    BaselineManager.open(this, row);
                    finish();
                  } else if ("bssid-history".equals(mode) && "wifi".equals(AssetRegistry.protocol(src))) {
                    SavedResultsActivity.bssid(this,row.optString("addr"));
                    finish();
                  } else if ("ap-clients".equals(mode)) {
                    NetworkReviewActivity.forRadio(this,row);
                    finish();
                  } else if ("signal-trend".equals(mode)) {
                    if (!SignalTrend.fresh(row)) { message("Select an individual measured signal."); return; }
                    SignalReviewActivity.open(this,row);
                    finish();
                  } else if ("raw".equals(mode)) {
                    ObservationGuide.original(this, row, this::finish);
                  } else if ("fields".equals(mode)) {
                    ObservationGuide.show(this, row, this::finish);
                  } else
                    RegistryForms.assign(
                        this,
                        ledger,
                        worker,
                        AssetRegistry.protocol(src),
                        row.optString("addr"),
                        row,
                        this::finish);
                });
          } catch (Exception e) {
            runOnUiThread(() -> message(e.getMessage()));
          }
        });
  }

  @Override
  protected void onDestroy() {
    if (isFinishing() && awaitingUsb >= 0) clearGrant();
    worker.execute(ledger::close);
    worker.shutdown();
    super.onDestroy();
  }
}
