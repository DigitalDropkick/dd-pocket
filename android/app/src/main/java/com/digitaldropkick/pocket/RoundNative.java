package com.digitaldropkick.pocket;

import android.content.*;
import android.net.*;
import android.os.SystemClock;
import java.util.*;
import org.json.*;

/**
 * Guarded beacon slots. Only a verified recovery can release a rotating group.
 */
final class RoundNative {
  static final long SLOT_OFFSET = 90_000L;
  static final long RETRY_MS = 15_000L;
  // Every survey profile shares the same 300 s stop deadline. Keep the final Classic window free.
  static final long RESERVED_MS = 300_000L + Rounds.CLASSIC_WINDOW;
  final Context context;
  final SharedPreferences p, bridge;

  RoundNative(Context c) {
    context = c;
    p = Rounds.prefs(c);
    bridge = MonitorBridge.prefs(c);
  }

  static boolean busy(Context c) {
    return !Rounds.prefs(c).getString("nativeId", "").isEmpty();
  }

  static boolean ready(JSONObject r, boolean requestedPan, boolean ipv4, long lease) {
    JSONArray configured = r.optJSONArray("configured");
    boolean usesPan = configured != null && configured.optString(0).matches("bt-pan|bnep[0-9]+");
    return r.optBoolean("ready")
        && r.optBoolean("peer_verified")
        && r.optBoolean("restore")
        && !r.optBoolean("guard_present", true)
        && (!requestedPan || !usesPan || (ipv4 && lease >= 660000));
  }

  static boolean recovered(JSONObject r, String id) {
    JSONObject proof = r.optJSONObject("recovery");
    return !id.isEmpty()
        && id.equals(r.optString("id"))
        && proof != null
        && "verified".equals(proof.optString("outcome"));
  }

  static boolean verified(String action, JSONObject result, String id, long began) {
    if (id.isEmpty()) return false;
    if ("restore".equals(action)) return began > 0 && manualAfter(result, began);
    // Only terminal states emitted by dd-pocket-monitor can release the radio.
    if (!Arrays.asList("complete", "partial", "cancelled", "interrupted", "insufficient_observations")
        .contains(result.optString("state"))) return false;
    return ("start".equals(action) || "session".equals(action) || "stop".equals(action))
        && recovered(result, id);
  }

  // Recheck durable results too. A callback can arrive before finishRounds clears the run,
  // or the process can stop between saving the receipt and releasing the reservation.
  private JSONObject recoveryReceipt() {
    String id = p.getString("nativeId", "");
    if (id.isEmpty()) return null;
    for (String action : new String[] {"start", "session", "stop", "restore"}) {
      JSONObject result = MonitorBridge.result(bridge, action);
      if (verified(action, result, id, p.getLong("nativeBegan", Long.MAX_VALUE))) return result;
    }
    return null;
  }

  static boolean owns(String run, String reservedBy) {
    return !run.isEmpty() && run.equals(reservedBy);
  }

  private boolean owned() {
    return owns(p.getString("id", ""), p.getString("nativeOwner", ""));
  }

  private SharedPreferences.Editor releaseEdit() {
    return p.edit().remove("nativeId").remove("nativeOwner").remove("nativeWasSweep")
        .remove("nativeOp").remove("nativeRequest")
        .remove("priorNative").remove("recoveryRetryAt").remove("stopSent");
  }

  private void releaseReservation() {
    releaseEdit().apply();
  }

  static boolean archiveCandidate(boolean sweep, String owner, String id, JSONObject receipt) {
    return sweep && !owner.isEmpty() && id.matches("[a-f0-9]{32}")
        && receipt != null && !receipt.optBoolean("restored")
        && (verified("session", receipt, id, 0) || recoveryBlocked(id, receipt));
  }

  // The guard has a final failure receipt. It is evidence, never permission to release a lease.
  static boolean recoveryBlocked(String id, JSONObject receipt) {
    JSONObject proof = receipt.optJSONObject("recovery");
    return !id.isEmpty() && id.equals(receipt.optString("id"))
        && "recovery_unverified".equals(receipt.optString("state"))
        && proof != null && "unverified".equals(proof.optString("outcome"));
  }

  // A saved failure is evidence about the last recovery attempt, never a live link test.
  static String recoverySummary(String id, JSONObject receipt) {
    if (!recoveryBlocked(id, receipt)) return "";
    JSONObject stages = receipt.optJSONObject("recovery");
    String missing = "final check";
    for (String stage : new String[] {"driver", "android_wifi", "association", "global_ip"}) {
      if ("verified".equals(stages.optString(stage))) continue;
      missing = "android_wifi".equals(stage) ? "Android Wi-Fi"
          : "global_ip".equals(stage) ? "IP address" : stage;
      break;
    }
    return "Last recovery could not verify " + missing + ". Wi-Fi may have reconnected since."
        + " The native reservation stays in place until Pocket verifies recovery.";
  }

  String recoveryReview() {
    String id = p.getString("nativeId", "");
    if (id.isEmpty() || !p.getString("id", "").isEmpty() || recoveryReceipt() != null) return "";
    for (String action : new String[] {"session", "stop", "start"}) {
      String note = recoverySummary(id, MonitorBridge.result(bridge, action));
      if (!note.isEmpty()) return note;
    }
    return "";
  }

  private boolean blocked(String id) {
    for (String action : new String[] {"start", "session", "stop"}) {
      if (recoveryBlocked(id, MonitorBridge.result(bridge, action))) return true;
    }
    return false;
  }

  // Stopping the recording clears id before the monitor finishes restoring Wi-Fi. Its terminal
  // receipt must stay attached to the reservation's original Sweep, even during a later run.
  private boolean preserve(JSONObject receipt) {
    String owner = p.getString("nativeOwner", ""), id = p.getString("nativeId", "");
    if (!archiveCandidate(p.getBoolean("nativeWasSweep", false), owner, id, receipt)) return true;
    try {
      SweepSessions.nativeReceipt(context, owner, id, receipt);
      return true;
    } catch (RuntimeException unavailable) {
      return false;
    }
  }

  private void closeIdle(JSONObject receipt) {
    boolean saved = preserve(receipt);
    releaseReservation();
    note("Managed Wi-Fi recovery verified · cycle stopped"
        + (saved ? "" : " · native receipt unavailable"), !saved);
  }

  void reconcileIdle() {
    if (!p.getString("id", "").isEmpty()) return;
    JSONObject receipt = recoveryReceipt();
    if (receipt != null) closeIdle(receipt);
  }

  void refreshForSweep(boolean root) {
    if (!p.getString("id", "").isEmpty()) return;
    reconcileIdle();
    if (root && busy(context)) requestRecoveryStatus();
  }

  private boolean requestRecoveryStatus() {
    if (MonitorBridge.pending(bridge, "session")) return true;
    String id = p.getString("nativeId", "");
    if (!id.matches("[0-9a-f]{32}")) return false;
    try {
      MonitorBridge.send(context, "session", id);
      return true;
    } catch (RuntimeException unavailable) {
      return false;
    }
  }

  boolean waitingForRecovery() {
    String id = p.getString("priorNative", "");
    return !id.isEmpty() && id.equals(p.getString("nativeId", ""));
  }

  // A prior session is never a child of this Sweep. Only read its status. In particular,
  // do not stop it, republish its observations or resume a previous start request.
  void checkRecovery(long now) {
    if (!waitingForRecovery()) return;
    boolean root = p.getBoolean("root", false);
    JSONObject receipt = recoveryReceipt();
    if (receipt != null) {
      settle(receipt, now);
      return;
    }
    long retry = p.getLong("recoveryRetryAt", 0);
    if (now < retry && retry - now <= RETRY_MS) return;
    p.edit().putLong("recoveryRetryAt", now + RETRY_MS).apply();
    if (blocked(p.getString("nativeId", ""))) {
      note("Wi-Fi paused · recovery unverified. Stop and save, then use Advanced Wi-Fi"
          + " → Emergency Wi-Fi restoration. Other receivers continue.", true);
      return;
    }
    String status = "Wi-Fi paused · checking previous recovery every 15 s";
    if (!root) {
      status = "Wi-Fi paused · check previous recovery in Advanced Wi-Fi";
    } else if (!requestRecoveryStatus()) {
      status = "Wi-Fi paused · check Termux access and recovery in Advanced Wi-Fi";
    }
    note(status + " · other receivers continue", false);
  }

  static String outcome(JSONObject r) {
    String s = r.optString("state");
    if ("complete".equals(s)) return "Collected · managed Wi-Fi recovery verified";
    if ("insufficient_observations".equals(s))
      return "Listening finished · no valid beacons · recovery verified";
    return "Partial · " + s + " · managed Wi-Fi recovery verified";
  }

  private String placeProblem() {
    if (local() && p.getString("rootSite", "").isEmpty()) return "";
    ReceiverPlace site = ReceiverPlace.read(context, p.getString("rootSite", ""));
    return site == null ? "Choose an authorized receiver place" : site.gateProblem(context);
  }

  static boolean mayPreflight(
      long elapsed, long period, long target, long consumed, long remaining) {
    return fits(elapsed, period, target, consumed, remaining, SLOT_OFFSET, RESERVED_MS);
  }

  static boolean fits(long elapsed, long period, long target, long consumed, long remaining,
                      long offset, long reserve) {
    return elapsed >= 0 && period > reserve && target == elapsed / period && target > consumed
        && elapsed % period >= offset && elapsed % period <= period - reserve && remaining >= reserve;
  }

  private boolean local() { return p.getBoolean("localRoot", false); }

  private String pendingProfile() {
    return Rotation.group(p.getString("rootProfile","quick"),p.getInt("groupSize",0),
        p.getInt("nextGroup",0));
  }

  static boolean completedGroup(String state) {
    return "complete".equals(state) || "insufficient_observations".equals(state);
  }

  // A terminal state proves recovery independently of whether each requested channel got its time.
  static boolean measuredPlan(String profile, JSONObject receipt) {
    if (!profile.equals(receipt.optString("profile"))) return false;
    if (!profile.startsWith("custom-"))
      return BeaconPlan.fromId(profile) != null && !receipt.has("channel_plan");
    CustomBeaconPlan plan;
    try { plan = CustomBeaconPlan.parse(profile); }
    catch (IllegalArgumentException bad) { return false; }
    JSONArray times = receipt.optJSONArray("channel_plan");
    if (times == null || times.length() != plan.count) return false;
    Set<Integer> seen = new HashSet<>();
    for (int n = 0; n < times.length(); n++) {
      JSONObject channel = times.optJSONObject(n);
      if (channel == null || !"complete".equals(channel.optString("state"))) return false;
      int mhz = channel.optInt("frequency_mhz");
      int i = Arrays.binarySearch(CustomBeaconPlan.MHZ, mhz);
      if (i < 0 || !seen.add(mhz) || plan.seconds[i] <= 0
          || channel.optInt("requested_seconds") != plan.seconds[i]
          || channel.optLong("listening_ms", -1) < plan.seconds[i] * 1000L) return false;
    }
    return true;
  }

  // A late receipt follows the same ownership, rotation and managed-window rules as a reply.
  private void settle(JSONObject receipt, long now) {
    String id = p.getString("nativeId", "");
    boolean own = owned();
    boolean evidence = own && verified("session", receipt, id, 0);
    boolean saved = preserve(receipt);
    String state = receipt.optString("state");
    boolean shortDwell = evidence && completedGroup(state) && !measuredPlan(pendingProfile(), receipt);
    String detail = !own ? "Previous Wi-Fi recovery verified"
        : evidence ? outcome(receipt) : "Operator restoration verified · capture partial";
    if (shortDwell) detail = "Recovery verified · short or unverified channel timing";
    if (!saved) detail += " · could not save the native receipt";
    boolean gap = own && (shortDwell || !saved || !evidence || !"complete".equals(state));
    int size = p.getInt("groupSize",0);
    SharedPreferences.Editor edit = releaseEdit();
    if (size > 0) {
      edit.putLong("managedUntil", now + ManagedWifi.SURVEY_INTERVAL);
      detail += " · 60 s reserved for managed Wi-Fi";
      if (evidence && completedGroup(state) && !shortDwell) advanceGroup(edit, now, size);
    }
    edit.apply();
    note(detail, gap);
  }

  private void advanceGroup(SharedPreferences.Editor edit, long now, int size) {
    long period = p.getInt("cycle", 10) * Rounds.MINUTE;
    long index = (now - p.getLong("start", now)) / period;
    long remaining = SweepLimit.available(p.getLong("end", now) - now + (rolling() ? period : 0),
        now, p.getLong(SweepLimit.END, 0));
    int next=p.getInt("nextGroup",0)+1;
    String profile=Rotation.group(p.getString("rootProfile","quick"),size,next);
    edit.putInt("nextGroup",next);
    // Allow another independent, preflighted dispatch only while its full guard fits.
    if(Rotation.fitsNext(remaining,reserve(profile))) {
      edit.putLong("lastRecoveredIndex",index);
      edit.putLong("nativeIndex",index-1).putLong("nativePreIndex",-1);
    }
  }

  private boolean window(long elapsed, long period, long target, long consumed, long remaining) {
    // Continuous Sweep rolls the Android recording file at the boundary.
    // The independently bounded native lease may finish in the next file.
    if (rolling()) return Rotation.leaseFits(elapsed,period,target,consumed,remaining,
        reserve(pendingProfile()));
    return fits(elapsed, period, target, consumed, remaining, local() ? 10_000L : SLOT_OFFSET,
        local() ? reserve(pendingProfile()) : RESERVED_MS);
  }

  private boolean rolling() {
    return local() && p.getBoolean("continuous",false) && p.getBoolean("sweep",false)
        && p.getInt("groupSize",0)>0;
  }

  static long reserve(String profile) {
    if (profile != null && profile.startsWith("custom-"))
      return CustomBeaconPlan.parse(profile).deadlineSeconds() * 1000L + Rounds.CLASSIC_WINDOW;
    return RESERVED_MS;
  }

  static int cycleMinutes(int requested, String profile) {
    return Math.max(requested, (int)((reserve(profile) + 60_000L + 59_999L) / 60_000L));
  }

  static String readinessProblem(JSONObject r, boolean held, boolean ipv4, long lease) {
    if (!r.has("ready")) return r.optString("note", "No usable backend readiness receipt");
    if (!r.optBoolean("root")) return "Termux root readiness unverified";
    if (!r.optBoolean("restore")) return "Independent managed Wi-Fi restoration unavailable";
    if (!r.optBoolean("tools")) return "Required capture or recovery utility unavailable";
    if (r.optBoolean("guard_present", true)) return "Another recovery guard is active";
    if (!r.optBoolean("peer_verified"))
      return r.optString("peer_note", "Alternate recovery peer unverified");
    JSONObject managed = r.optJSONObject("managed");
    for (String stage : new String[] {"driver", "android_wifi", "association", "global_ip"})
      if (managed == null || !"verified".equals(managed.optString(stage)))
        return "Managed Wi-Fi preflight needs " + stage.replace('_', ' ');
    JSONArray pair = r.optJSONArray("configured");
    if (pair == null || pair.length() < 2)
      return "Select an alternate interface and an owned IPv4 recovery peer";
    if (!ready(r, held, ipv4, lease))
      return "Alternate path or remaining Bluetooth PAN lease unverified";
    return "";
  }

  static boolean needsSavedPan(JSONObject receipt) {
    JSONArray pair=receipt.optJSONArray("configured");
    return pair!=null && pair.length()==2 && pair.optString(0).matches("bt-pan|bnep[0-9]+")
        && receipt.optBoolean("root") && receipt.optBoolean("restore") && receipt.optBoolean("tools")
        && !receipt.optBoolean("guard_present",true) && !receipt.optBoolean("peer_verified");
  }

  static boolean needsLeaseRenewal(JSONObject r,boolean held,boolean ipv4,long lease) {
    JSONArray pair=r.optJSONArray("configured");
    return held && ipv4 && lease<660000 && r.optBoolean("ready") && r.optBoolean("peer_verified")
        && !r.optBoolean("guard_present",true) && pair!=null && pair.length()==2
        && pair.optString(0).matches("bt-pan|bnep[0-9]+");
  }

  static String report(SharedPreferences prefs, String run, long index) {
    String key = "nativeSlot." + Math.floorMod(index, 8) + ".";
    if (run.isEmpty()
        || !run.equals(prefs.getString(key + "run", ""))
        || index != prefs.getLong(key + "index", -1)) return "";
    return prefs.getString(key + "note", "");
  }

  private void note(String message, boolean gap) {
    SharedPreferences.Editor e = p.edit().putString("nativeNote", message);
    long index = p.getLong("nativeStatusIndex", -1);
    if (index >= 0) {
      String key = "nativeSlot." + Math.floorMod(index, 8) + ".";
      e.putString(key + "run", p.getString("lastRun", ""))
          .putLong(key + "index", index)
          .putString(key + "note", message);
    }
    if (gap) e.putBoolean("gap", true);
    e.apply();
  }

  private void waitFor(long now, String reason) {
    p.edit().putLong("nativeRetryAt", now + RETRY_MS).putString("nativeProblem", reason).apply();
    note("Native Wi-Fi waiting · " + reason + " · checks again in 15 s", false);
  }

  private void miss(long index) {
    PanRecoveryService.releaseForCycle(p.getString("id",""));
    String problem = p.getString("nativeProblem", "");
    p.edit().putLong("nativeStatusIndex", index).putLong("nativeIndex", index).apply();
    note(
        "Native Wi-Fi window ended · "
            + (problem.isEmpty() ? "no completed preflight before the recovery reserve" : problem),
        true);
  }

  private void request(String op, String... args) {
    String token = MonitorBridge.send(context, op, args);
    p.edit()
        .putString("nativeOp", op)
        .putString("nativeRequest", token)
        .putLong("nativeAt", SystemClock.elapsedRealtime())
        .apply();
  }

  private void idle() {
    p.edit().remove("nativeOp").remove("nativeRequest").apply();
  }

  void cancel() {
    String id = p.getString("nativeId", "");
    if (id.isEmpty()) {
      PanRecoveryService.releaseForCycle(p.getString("id",""));
      if (!p.getString("id", "").isEmpty() && p.getBoolean("root", false)) {
        long index =
            Math.max(0, SystemClock.elapsedRealtime() - p.getLong("start", 0))
                / (p.getInt("cycle", 10) * Rounds.MINUTE);
        // A bounded run ending on the exact interval boundary has no next cycle.
        if (!p.getBoolean("continuous", false)) {
          long duration = p.getLong("end", 0) - p.getLong("start", 0);
          index =
              Math.min(index, Math.max(0, duration - 1) / (p.getInt("cycle", 10) * Rounds.MINUTE));
        }
        if (index > Math.max(p.getLong("nativeIndex", -1), p.getLong("lastRecoveredIndex",-1))) {
          p.edit().putLong("nativeStatusIndex", index).apply();
          String why = p.getString("nativeProblem", "");
          note(
              "Native Wi-Fi did not start before recording ended"
                  + (why.isEmpty() ? "" : " · " + why),
              true);
        }
      }
      idle();
      return;
    }
    if (!owned()) {
      note("Previous Wi-Fi survey still owns recovery · status checks only", true);
      return;
    }
    if (!p.getBoolean("stopSent", false)) {
      try {
        MonitorBridge.send(context, "stop", id);
        p.edit().putBoolean("stopSent", true).apply();
      } catch (RuntimeException ignored) {
        /* The independent backend deadline still owns recovery. */
      }
    }
    note("Stop requested · awaiting this survey’s managed Wi-Fi recovery receipt", true);
  }

  String tick(long now) {
    String id = p.getString("nativeId", ""), op = p.getString("nativeOp", "");
    long elapsed = now - p.getLong("start", now), period = p.getInt("cycle", 10) * Rounds.MINUTE;
    long index = elapsed / period, remaining = p.getLong("end", now) - now;
    if (rolling()) remaining += period;
    long deadline = p.getLong(SweepLimit.END, 0);
    remaining = SweepLimit.available(remaining, now, deadline);
    long consumed = p.getLong("nativeIndex", -1), preflight = p.getLong("nativePreIndex", -1);
    if (!op.isEmpty()) {
      if (("bridge".equals(op) || "inspect".equals(op))
          && !window(elapsed, period, preflight, consumed, remaining)) {
        idle();
        if (preflight > consumed && !(rolling() && preflight < index)) miss(preflight);
        return "";
      }
      String token = p.getString("nativeRequest", "");
      if (!token.equals(bridge.getString("completed_id." + op, ""))) {
        if (now >= p.getLong("nativeAt", 0)
            && now - p.getLong("nativeAt", 0) < ("start".equals(op) ? MonitorBridge.startTimeout(bridge.getString("start-profile","")) : MonitorBridge.timeout(op))) {
          if ("start".equals(op) && owned() && !p.getBoolean("stopSent", false)) {
            String hold = FieldPower.nativeHold(context);
            if (!hold.isEmpty() || !placeProblem().isEmpty()) {
              cancel();
              if (!hold.isEmpty()) note(hold + " · waiting for verified recovery", true);
            }
          }
          return "";
        }
        idle();
        if (id.isEmpty()) {
          if ("verify-link".equals(op))
            note(p.getString("nativeNote", "") + " · path check timed out", true);
          else waitFor(now, op + " preflight timed out");
          return "";
        }
        return recoverOrStop(id, "Native response timed out");
      }
      JSONObject r = MonitorBridge.result(bridge, op);
      idle();
      try {
        if ("start".equals(op) || "session".equals(op)) {
          if (!verified(op, r, id, p.getLong("nativeBegan", Long.MAX_VALUE)))
            return recoverOrStop(
                id, "Recovery unverified · " + r.optString("state", "receipt unavailable"));
          settle(r, now);
          if (local()) return "";
          try {
            checkLink(id);
          } catch (RuntimeException e) {
            note(p.getString("nativeNote", "") + " · path check unavailable", true);
          }
          return "";
        }
        if ("verify-link".equals(op)) {
          if (!p.getString("linkId", "").equals(r.optString("session"))) {
            note(
                p.getString("nativeNote", "Managed Wi-Fi recovery verified")
                    + " · path receipt unavailable",
                true);
            return "";
          }
          String gateway = r.optString("gateway", "unconfirmed");
          note(
              p.getString("nativeNote", "")
                  + " · gateway "
                  + gateway
                  + " · DNS "
                  + r.optString("dns", "unconfirmed")
                  + " · HTTPS "
                  + r.optString("https", "unconfirmed"),
              !"verified".equals(gateway));
          return "";
        }
        if (!p.getBoolean("root", false) || p.getString("id", "").isEmpty()) return "";
        String gate = placeProblem();
        if (!gate.isEmpty()) {
          waitFor(now, gate);
          return "";
        }
        if ("bridge".equals(op)) {
          if (!r.optBoolean("matched")) {
            waitFor(now, r.optString("note", "backend unavailable"));
            return "";
          }
          if (local()) request("inspect", "handset"); else request("inspect");
          note(local() ? "Checking local restoration and starting Wi-Fi state" : "Checking alternate link, root and restoration path", false);
        } else if ("inspect".equals(op)) {
          if (!local() && p.getBoolean("cyclePan",false) && p.getLong("nativePanIndex",-1)!=index
              && needsLeaseRenewal(r,PanRecoveryService.held(),PanRecoveryService.hasIpv4(),PanRecoveryService.remaining())) {
            p.edit().putLong("nativePanIndex",index).apply();
            PanRecoveryService.renewHeld();
            waitFor(now,"Renewed the existing bounded Bluetooth hold · rechecking the saved peer");
            return "";
          }
          if (!local() && p.getBoolean("cyclePan",false) && needsSavedPan(r)
              && p.getLong("nativePanIndex",-1)!=index && !PanRecoveryService.held()) {
            p.edit().putLong("nativePanIndex",index).apply();
            PanRecoveryService.requestForCycle(context,p.getString("id",""));
            waitFor(now,"Requesting the paired Bluetooth network for the saved recovery peer");
            return "";
          }
          String problem =
              local() ? HomeRootSurvey.handsetProblem(r) : readinessProblem(
                  r,
                  PanRecoveryService.held(),
                  PanRecoveryService.hasIpv4(),
                  PanRecoveryService.remaining());
          if (!problem.isEmpty()) {
            waitFor(now, problem);
            return "";
          }
          if (MonitorBridge.pending(bridge, "start")
              || MonitorBridge.pending(bridge, "configure")) {
            waitFor(now, "Another operator action is active");
            return "";
          }
          String hold = FieldPower.nativeHold(context);
          if (!hold.isEmpty()) {
            waitFor(now, hold);
            return "";
          }
          String profile = pendingProfile();
          BeaconPlan plan = BeaconPlan.fromId(profile);
          CustomBeaconPlan custom = local() && profile.startsWith("custom-") ? CustomBeaconPlan.parse(profile) : null;
          if (plan == null && custom == null) {
            p.edit().putString("nativeProblem", "Unsupported root survey profile").apply();
            miss(index);
            return "";
          }
          String next = UUID.randomUUID().toString().replace("-", "");
          // Save ownership before delivery. An interrupted dispatch must not authorize a repeat.
          if (!p.edit()
              .putString("nativeId", next)
              .putString("nativeOwner", p.getString("id", ""))
              .putBoolean("nativeWasSweep", p.getBoolean("sweep", false))
              .putLong("nativeIndex", index)
              .putLong("nativeBegan", System.currentTimeMillis())
              .putBoolean("stopSent", false)
              .commit()) {
            note("Native start blocked · could not persist recovery ownership", true);
            return "";
          }
          bridge.edit().putString("selected", next).apply();
          request("start", next, (local() ? (p.getBoolean("sweep",false) ? "sweep@" : "handset@") : "") + profile);
          note("Native beacon capture requested · " + (custom == null ? plan.label : custom.summary()) + " · managed discovery paused", false);
        }
      } catch (RuntimeException failure) {
        if (busy(context))
          return recoverOrStop(
              p.getString("nativeId", ""), "Monitor request could not be verified");
        waitFor(now, String.valueOf(failure.getMessage()));
      }
      return "";
    }
    if (!id.isEmpty()) {
      JSONObject receipt = recoveryReceipt();
      if (receipt != null) {
        settle(receipt, now);
        return "";
      }
      if (p.getBoolean("sweep", false)) {
        p.edit().putString("priorNative", id).remove("recoveryRetryAt").apply();
        note("Checking interrupted Wi-Fi session · other receivers continue", true);
        return "";
      }
      return "Native capture suspended · verify restoration in Advanced Wi-Fi";
    }
    if (!p.getBoolean("root", false) || !Rounds.active(context)) return "";
    if(now<p.getLong("managedUntil",0))return "";
    if (preflight >= 0 && preflight < index && preflight > consumed) {
      if (!rolling()) miss(preflight);
      else p.edit().putLong("nativePreIndex",-1).apply();
      return "";
    }
    if (elapsed < 0 || index <= consumed) return "";
    if (preflight != index) {
      p.edit()
          .putLong("nativePreIndex", index)
          .putLong("nativeStatusIndex", index)
          .remove("nativeProblem")
          .remove("nativeRetryAt")
          .apply();
      note("Native Wi-Fi scheduled · checking after the initial managed Wi-Fi window", false);
    }
    if (elapsed % period < (local() ? 10_000L : SLOT_OFFSET)) return "";
    if (deadline > 0 && remaining < reserve(pendingProfile())) {
      p.edit().putString("nativeProblem","timed stop leaves too little time for full dwell and recovery").apply();
    }
    if (!window(elapsed, period, index, consumed, remaining)) {
      miss(index);
      return "";
    }
    if (now < p.getLong("nativeRetryAt", 0)) return "";
    String hold = FieldPower.nativeHold(context);
    if (!hold.isEmpty()) {
      waitFor(now, hold);
      return "";
    }
    String gate = placeProblem();
    if (!gate.isEmpty()) {
      waitFor(now, gate);
      return "";
    }
    if (!local() && FieldDashboard.linkedTree(context) == null) {
      waitFor(now, "Link DD-Pocket-Reports in Advanced Wi-Fi");
      return "";
    }
    try {
      request("bridge");
      note("Checking the version-matched Termux backend", false);
    } catch (RuntimeException unavailable) {
      waitFor(now, String.valueOf(unavailable.getMessage()));
    }
    return "";
  }

  static boolean manualAfter(JSONObject manual, long began) {
    JSONObject recovery = manual.optJSONObject("recovery");
    if (began <= 0 || !manual.optBoolean("restored")
        || recovery == null
        || !"verified".equals(recovery.optString("outcome"))) return false;
    try {
      long ended = java.time.Instant.parse(recovery.getString("ended_utc")).toEpochMilli();
      return ended >= began && ended <= System.currentTimeMillis();
    } catch (Exception incomplete) {
      return false;
    }
  }

  static void idleReceipt(Context c, String action, JSONObject receipt) {
    SharedPreferences p = Rounds.prefs(c);
    String id = p.getString("nativeId", "");
    if (id.isEmpty()) return;
    if (Arrays.asList("start", "session", "stop").contains(action) && recoveryBlocked(id, receipt)) {
      // Keep the failed recovery attached to the dispatching Sweep, even after Stop and save.
      new RoundNative(c).preserve(receipt);
      return;
    }
    if (!p.getString("id", "").isEmpty()) return;
    if (verified(action, receipt, id, p.getLong("nativeBegan", Long.MAX_VALUE))) {
      new RoundNative(c).closeIdle(receipt);
    }
  }

  private String recoverOrStop(String id, String reason) {
    if (!blocked(id)) cancel();
    if (p.getBoolean("sweep", false) && !id.isEmpty()) {
      p.edit().putString("priorNative", id).remove("recoveryRetryAt").apply();
      note(reason + " · Wi-Fi paused for recovery · other receivers continue", true);
      return "";
    }
    note(
        reason + " · automatic cycles suspended. Open Advanced Wi-Fi to verify restoration.", true);
    return reason;
  }

  private void checkLink(String id) {
    ConnectivityManager cm = context.getSystemService(ConnectivityManager.class);
    if (cm != null)
      for (Network network : cm.getAllNetworks()) {
        NetworkCapabilities cap = cm.getNetworkCapabilities(network);
        LinkProperties lp = cm.getLinkProperties(network);
        if (cap == null
            || lp == null
            || !cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            || !"wlan0".equals(lp.getInterfaceName())) continue;
        String gateway = "-";
        for (RouteInfo route : lp.getRoutes())
          if (route.isDefaultRoute() && route.getGateway() instanceof java.net.Inet4Address) {
            gateway = route.getGateway().getHostAddress();
            break;
          }
        p.edit().putString("linkId", id).apply();
        request(
            "verify-link",
            id,
            Long.toUnsignedString(network.getNetworkHandle()),
            gateway,
            bridge.getString("validation_host", ""));
        return;
      }
    note(p.getString("nativeNote", "") + " · Wi-Fi path unavailable for gateway check", true);
  }
}
