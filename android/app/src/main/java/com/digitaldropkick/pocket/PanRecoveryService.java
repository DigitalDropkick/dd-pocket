package com.digitaldropkick.pocket;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

import java.net.Inet4Address;

/** Holds only the operator's already-connected Bluetooth IP transport; never binds the app's default route. */
public final class PanRecoveryService extends Service {
    private static final String CHANNEL = "advanced_wifi_pan";
    private static final int NOTIFICATION = 51;
    // Allows the five-minute collector deadline, its independent guard and staged restoration.
    static final long MAX_MS = 16 * 60_000L;
    // All callbacks, control methods and the advanced activity use the Android main thread.
    private static PanRecoveryService current;
    private static String status = "Optional · no Bluetooth network request.";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private ConnectivityManager connectivity;
    private ConnectivityManager.NetworkCallback callback;
    private Object requestToken;
    private Network network;
    private long deadline;
    private boolean ipv4;
    private String cycleOwner = "";
    private final Runnable onDeadline = () -> end("Bluetooth recovery request reached its time limit.");

    static boolean held() { return current != null && current.callback != null; }
    // This opaque identity cannot retain the service or be reused by a replacement request.
    static Object holdToken() { return held() ? current.requestToken : null; }
    static boolean hasIpv4() { return held() && current.ipv4; }
    static String status() { return status; }

    static void request(Context context) {
        context.startForegroundService(new Intent(context, PanRecoveryService.class));
    }

    static void requestForCycle(Context context,String owner) {
        context.startForegroundService(new Intent(context,PanRecoveryService.class).putExtra("cycleOwner",owner));
    }

    static void releaseForCycle(String owner) {
        if(!owner.isEmpty() && current!=null && owner.equals(current.cycleOwner))
            current.end("Scheduled Bluetooth recovery request released.");
    }

    static long remaining() {
        return held() ? Math.max(0, current.deadline - SystemClock.elapsedRealtime()) : 0;
    }

    static boolean renewHeld() {
        if (!held()) return false;
        current.deadline=SystemClock.elapsedRealtime()+MAX_MS;
        current.handler.removeCallbacks(current.onDeadline);
        current.handler.postDelayed(current.onDeadline,MAX_MS);
        return true;
    }

    static void release(String reason) {
        if (current != null) current.end(reason);
    }

    private void update(String message) {
        status = message;
        Intent destination = new Intent(this, AdvancedWifiActivity.class);
        PendingIntent open = PendingIntent.getActivity(this, 51, destination, PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentTitle("DD Pocket · Bluetooth recovery link")
                .setContentText(message).setContentIntent(open)
                .setOnlyAlertOnce(true).setOngoing(true).build();
        startForeground(NOTIFICATION, n, Build.VERSION.SDK_INT >= 34
                ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE : 0);
    }

    @Override public void onCreate() {
        super.onCreate();
        current = this;
        connectivity = getSystemService(ConnectivityManager.class);
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, "Advanced Wi-Fi recovery link", NotificationManager.IMPORTANCE_LOW));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (callback != null) return START_NOT_STICKY;
        cycleOwner=intent==null || !intent.hasExtra("cycleOwner")?"":intent.getStringExtra("cycleOwner");
        if(cycleOwner==null)cycleOwner="";
        update("Requesting the paired Bluetooth IP network…");
        if(!cycleOwner.isEmpty() && (!Rounds.active(this) || !cycleOwner.equals(Rounds.prefs(this).getString("id","")))){
            end("The requesting coverage cycle ended.");return START_NOT_STICKY;
        }
        deadline = SystemClock.elapsedRealtime() + MAX_MS;
        requestToken = new Object();
        callback = new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network found) {
                if (callback != this) return;
                network = found;
                ipv4 = false;
                update("Bluetooth transport available · waiting for IPv4.");
            }
            @Override public void onLinkPropertiesChanged(Network found, LinkProperties links) {
                if (callback != this || !found.equals(network)) return;
                boolean address = false;
                for (LinkAddress a : links.getLinkAddresses()) {
                    if (a.getAddress() instanceof Inet4Address && !a.getAddress().isLinkLocalAddress()) address = true;
                }
                if (ipv4 == address) return;
                ipv4 = address;
                update(address ? "Bluetooth IPv4 available · verify the owned peer." :
                        "Bluetooth IPv4 lost · alternate path needs verification.");
            }
            @Override public void onLost(Network lost) {
                if (callback != this || !lost.equals(network)) return;
                network = null;
                ipv4 = false;
                update("Bluetooth link lost · waiting for the paired network.");
            }
            @Override public void onUnavailable() {
                if (callback != this) return;
                end("Android could not supply a Bluetooth IP network. Check the paired iPhone and retry.");
            }
        };
        try {
            NetworkRequest r = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_BLUETOOTH).build();
            connectivity.requestNetwork(r, callback, handler, 45_000);
            handler.postDelayed(onDeadline, MAX_MS);
        } catch (RuntimeException refused) {
            end("Android rejected the Bluetooth network request. Check tethering and retry.");
        }
        return START_NOT_STICKY;
    }

    private void end(String reason) {
        status = reason;
        clearRequest();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void clearRequest() {
        handler.removeCallbacksAndMessages(null);
        ConnectivityManager.NetworkCallback previous = callback;
        callback = null;
        network = null;
        ipv4 = false;
        if (previous != null) {
            try { connectivity.unregisterNetworkCallback(previous); }
            catch (IllegalArgumentException alreadyRemoved) { /* Android timed out the request. */ }
        }
    }

    @Override public void onDestroy() {
        if (callback != null) status = "Bluetooth recovery request interrupted. Recheck the alternate path.";
        clearRequest();
        if (current == this) current = null;
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
