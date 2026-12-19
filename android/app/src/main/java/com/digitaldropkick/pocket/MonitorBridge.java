package com.digitaldropkick.pocket;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.UUID;

/**
 * Explicit Termux component, exact executable, one-use result per action and bounded local results.
 */
public final class MonitorBridge extends BroadcastReceiver {
    static final String PERMISSION = "com.termux.permission.RUN_COMMAND";
    static final String SCHEMA = "dd-pocket-advanced-wifi-v1";
    static final String PREF = "advanced-wifi-bridge";
    private static final String[] ACTIONS = {
        "bridge",
        "inspect",
        "configure",
        "verify-link",
        "start",
        "session",
        "stop",
        "restore",
        "export",
        "catalog",
        "detail",
        "bundle",
        "assign-site", "bssid-history", "bssid-frames"
    };

    // A selected historical session can change while a command is in flight. Bind the actual
    // peer-mode start to this process's held request. Local handset operations need no PAN.
    static final class PanReservation {
        final String session;
        final Object token;

        PanReservation(String[] args, JSONObject inspect, Object token) {
            JSONArray pair = inspect.optJSONArray("configured");
            session = args.length >= 2 && args[0].matches("[a-f0-9]{32}")
                    && BeaconPlan.fromId(args[1]) != null && inspect.optBoolean("peer_verified")
                    && pair != null && pair.optString(0).matches("bt-pan|bnep[0-9]+") ? args[0] : "";
            this.token = token;
        }

        boolean releases(String action, String requested, JSONObject result, Object current) {
            return token != null && token == current && !session.isEmpty() && session.equals(requested)
                    && "peer".equals(result.optString("recovery_mode"))
                    && RoundNative.verified(action, result, session, 0);
        }
    }

    private static PanReservation pan;

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    static boolean pending(SharedPreferences p, String action) {
        if (!p.contains("id." + action)) return false;
        long age = SystemClock.elapsedRealtime() - p.getLong("at." + action, 0);
        return age >= 0 && age < ("start".equals(action) ? startTimeout(p.getString("start-profile","")) : timeout(action));
    }

    static long startTimeout(String profile) {
        if(profile != null && profile.startsWith("sweep@")) profile="handset@"+profile.substring(6);
        if(profile != null && profile.startsWith("handset@custom-")){
            try { return (CustomBeaconPlan.parse(profile.substring(8)).deadlineSeconds()+240L)*1000; }
            catch (IllegalArgumentException invalid) { /* Old or invalid request uses the short timeout. */ }
        }
        return timeout("start");
    }

    static long timeout(String action) {
        if (action.equals("bundle") || action.equals("bssid-history")) return 900000;
        if (action.equals("detail") || action.equals("bssid-frames")) return 120000;
        return action.equals("start") ? 540000 : action.equals("restore") ? 120000 : 50000;
    }

    static JSONObject result(SharedPreferences p, String action) {
        try {
            return new JSONObject(p.getString("result." + action, "{}"));
        } catch (Exception invalid) {
            return new JSONObject();
        }
    }

    static String send(Context context, String action, String... args) {
        if (!Arrays.asList(ACTIONS).contains(action))
            throw new IllegalArgumentException("Unsupported action.");
        if (context.checkSelfPermission(PERMISSION) != PackageManager.PERMISSION_GRANTED)
            throw new IllegalStateException(
                    "Grant the Termux command permission in Android Settings first.");
        SharedPreferences p = prefs(context);
        if (pending(p, action))
            throw new IllegalStateException("A request is already in progress.");
        String id = UUID.randomUUID().toString();
        Intent callback =
                new Intent(context, MonitorBridge.class)
                        .setData(
                                new Uri.Builder()
                                        .scheme("dd-pocket-monitor")
                                        .authority("result")
                                        .appendPath(action)
                                        .appendPath(id)
                                        .build());
        PendingIntent receipt =
                PendingIntent.getBroadcast(
                        context,
                        0,
                        callback,
                        PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_MUTABLE);
        String[] argv;
        if (action.equals("bridge")) argv = new String[] {"status"};
        else {
            argv = new String[args.length + 3];
            argv[0] =
                    Arrays.asList("catalog", "detail", "bundle", "assign-site", "bssid-history", "bssid-frames").contains(action)
                            ? "results"
                            : "monitor";
            argv[1] = BuildConfig.BACKEND_ID;
            argv[2] = action;
            System.arraycopy(args, 0, argv, 3, args.length);
        }
        Intent command =
                new Intent("com.termux.RUN_COMMAND")
                        .setClassName("com.termux", "com.termux.app.RunCommandService");
        command.putExtra(
                "com.termux.RUN_COMMAND_PATH",
                "/data/data/com.termux/files/usr/bin/dd-pocket-backend");
        command.putExtra("com.termux.RUN_COMMAND_ARGUMENTS", argv);
        command.putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home");
        command.putExtra("com.termux.RUN_COMMAND_BACKGROUND", true);
        command.putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", receipt);
        SharedPreferences.Editor pending = p.edit();
        if ("start".equals(action)) pending.putString("start-profile",args.length > 1 ? args[1] : "");
        if (args.length > 0 && Arrays.asList("start", "session", "stop").contains(action))
            pending.putString("requested-session." + action, args[0]);
        pending.putString("id." + action, id)
                .putLong("at." + action, SystemClock.elapsedRealtime())
                .remove("result." + action)
                .apply();
        try {
            if (context.startService(command) == null)
                throw new IllegalStateException("Install or open Termux on the phone.");
            if ("start".equals(action))
                pan = new PanReservation(args, result(p, "inspect"), PanRecoveryService.holdToken());
        } catch (RuntimeException failure) {
            receipt.cancel();
            p.edit().remove("id." + action).remove("requested-session." + action).apply();
            throw new IllegalStateException(
                    "Android could not reach Termux. Open the installed Termux app and check its"
                            + " command permission.");
        }
        return id;
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        Uri uri = intent.getData();
        if (uri == null || uri.getPathSegments().size() != 2) return;
        String action = uri.getPathSegments().get(0), id = uri.getPathSegments().get(1);
        SharedPreferences p = prefs(context);
        if (!id.equals(p.getString("id." + action, "")) || !pending(p, action)) return;
        Bundle b = intent.getBundleExtra("result");
        JSONObject result = new JSONObject();
        try {
            String out = b == null ? "" : b.getString("stdout", "");
            int service = b == null ? 0 : b.getInt("err", 0),
                    exit = b == null ? -1 : b.getInt("exitCode", -1);
            if (action.equals("bridge")) {
                BackendCheck.Result reason =
                        BackendCheck.classify(
                                service,
                                exit,
                                out,
                                b == null
                                        ? ""
                                        : b.getString("errmsg", "")
                                                + " "
                                                + b.getString("stderr", ""));
                result.put("matched", reason == BackendCheck.Result.MATCH).put("note", reason.text);
            } else if (service == Activity.RESULT_OK && out != null && out.length() <= 32768) {
                JSONObject parsed = new JSONObject(out);
                if (!SCHEMA.equals(parsed.optString("schema")))
                    throw new IllegalArgumentException();
                if (exit != 0 && !parsed.has("error")) throw new IllegalArgumentException();
                result = parsed;
            } else throw new IllegalArgumentException();
        } catch (Exception invalid) {
            try {
                result.put(
                        "error",
                        "Termux did not return a valid result. Check the backend version,"
                                + " permission and external-command policy.");
            } catch (Exception ignored) {
            }
        }
        if (pan != null && pan.releases(action, p.getString("requested-session." + action, ""),
                result, PanRecoveryService.holdToken())) {
            pan = null;
            PanRecoveryService.release("Bluetooth recovery request released after verified managed Wi-Fi recovery.");
        }
        p.edit()
                .remove("id." + action).remove("requested-session." + action)
                .putString("completed_id." + action, id)
                .putString("result." + action, result.toString())
                .putLong("done." + action, SystemClock.elapsedRealtime())
                .apply();
        RoundNative.idleReceipt(context,action,result);
    }
}
