package com.digitaldropkick.pocket;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.*;
import android.os.*;

import org.json.*;

import java.util.*;

@SuppressLint("MissingPermission")
final class PhoneBluetooth {
    static final String PHONE = "Phone Bluetooth", CLASSIC = "Bluetooth Classic";

    static boolean panClear(Context c, BluetoothAdapter adapter) {
        if (adapter == null
                || !adapter.isEnabled()
                || c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                        != PackageManager.PERMISSION_GRANTED) return false;
        try {
            ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
            for (Network n : cm.getAllNetworks()) {
                NetworkCapabilities caps = cm.getNetworkCapabilities(n);
                if (caps == null || caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH))
                    return false;
            }
            for (int profile :
                    new int[] {
                        BluetoothProfile.HEADSET,
                        BluetoothProfile.A2DP,
                        BluetoothProfile.GATT,
                        BluetoothProfile.GATT_SERVER
                    })
                if (adapter.getProfileConnectionState(profile)
                        != BluetoothAdapter.STATE_DISCONNECTED) return false;
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    final FieldCaptureService service;
    final String sid;
    BluetoothAdapter adapter;
    BroadcastReceiver receiver;
    boolean ownsDiscovery;

    PhoneBluetooth(FieldCaptureService service, String sid) {
        this.service = service;
        this.sid = sid;
    }

    void start(boolean classic) throws Exception {
        adapter = service.getSystemService(BluetoothManager.class).getAdapter();
        if (adapter == null || !adapter.isEnabled()) throw new IllegalStateException();
        IntentFilter f = new IntentFilter();
        for (String a :
                new String[] {
                    BluetoothDevice.ACTION_PAIRING_REQUEST,
                    BluetoothDevice.ACTION_BOND_STATE_CHANGED,
                    BluetoothDevice.ACTION_ACL_CONNECTED,
                    BluetoothDevice.ACTION_ACL_DISCONNECTED,
                    BluetoothAdapter.ACTION_SCAN_MODE_CHANGED,
                    BluetoothAdapter.ACTION_STATE_CHANGED,
                    BluetoothAdapter.ACTION_DISCOVERY_FINISHED,
                    BluetoothDevice.ACTION_FOUND
                }) f.addAction(a);
        receiver =
                new BroadcastReceiver() {
                    public void onReceive(Context c, Intent i) {
                        if (service.phone != PhoneBluetooth.this) return;
                        try {
                            String action = i.getAction();
                            if (action == null) return;
                            BluetoothDevice d = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                            String addr = d == null ? "adapter" : d.getAddress();
                            if (BluetoothAdapter.ACTION_DISCOVERY_FINISHED.equals(action)) {
                                if (ownsDiscovery) {
                                    ownsDiscovery = false;
                                    service.classicEnded(PhoneBluetooth.this);
                                }
                                return;
                            }
                            if (BluetoothDevice.ACTION_FOUND.equals(action)) {
                                if (!ownsDiscovery || d == null) return;
                                long received = System.currentTimeMillis();
                                service.classicResponse(PhoneBluetooth.this, received);
                                short signal =
                                        i.getShortExtra(
                                                BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE);
                                JSONObject response = RfEvidence.event(
                                                        CLASSIC,
                                                        UUID.randomUUID().toString(),
                                                        addr,
                                                        "Classic discovery response",
                                                        received,
                                                        "classic_response",
                                                        signal,
                                                        1)
                                                .put("session", sid)
                                                .put("timestamp_source", "Android ACTION_FOUND receipt")
                                                .put("callback_ms", received)
                                                .put("byte_state", "framework_summary")
                                                .put("platform_rssi", signal == Short.MIN_VALUE ? null : signal);
                                try {
                                    response.put("reported_name", i.getStringExtra(BluetoothDevice.EXTRA_NAME));
                                    BluetoothClass type=i.getParcelableExtra(BluetoothDevice.EXTRA_CLASS);
                                    if (type != null) response.put("device_class", type.getDeviceClass())
                                            .put("major_device_class", type.getMajorDeviceClass());
                                } catch (RuntimeException unavailable) {
                                    response.put("platform_details_incomplete", true);
                                }
                                service.record(response);
                                return;
                            }
                            String event = action.substring(action.lastIndexOf('.') + 1);
                            JSONObject v = new JSONObject().put("event", event);
                            if (action.equals(BluetoothDevice.ACTION_BOND_STATE_CHANGED))
                                v.put(
                                                "previous_bond",
                                                i.getIntExtra(
                                                        BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE,
                                                        -1))
                                        .put(
                                                "bond",
                                                i.getIntExtra(
                                                        BluetoothDevice.EXTRA_BOND_STATE, -1));
                            if (action.equals(BluetoothAdapter.ACTION_SCAN_MODE_CHANGED))
                                v.put(
                                        "scan_mode",
                                        i.getIntExtra(BluetoothAdapter.EXTRA_SCAN_MODE, -1));
                            if (action.equals(BluetoothAdapter.ACTION_STATE_CHANGED))
                                v.put(
                                        "adapter_state",
                                        i.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1));
                            local(addr, event, v);
                        } catch (Exception e) {
                            service.mark(
                                    PhoneBluetooth.PHONE, "unavailable", "Phone event unavailable");
                        }
                    }
                };
        if (Build.VERSION.SDK_INT >= 33)
            service.registerReceiver(
                    receiver,
                    f,
                    Manifest.permission.BLUETOOTH_PRIVILEGED,
                    null,
                    Context.RECEIVER_EXPORTED);
        else service.registerReceiver(receiver, f, Manifest.permission.BLUETOOTH_PRIVILEGED, null);
        local(
                "adapter",
                "Local adapter state",
                new JSONObject()
                        .put("scan_mode", adapter.getScanMode())
                        .put(
                                "discoverable",
                                adapter.getScanMode()
                                        == BluetoothAdapter.SCAN_MODE_CONNECTABLE_DISCOVERABLE));
        try {
            for (BluetoothDevice d : adapter.getBondedDevices())
                local(d.getAddress(), "Bond present at survey start", new JSONObject());
            BluetoothManager m = service.getSystemService(BluetoothManager.class);
            for (int profile : new int[] {BluetoothProfile.GATT, BluetoothProfile.GATT_SERVER})
                for (BluetoothDevice d : m.getConnectedDevices(profile))
                    local(
                            d.getAddress(),
                            "Local GATT profile connected",
                            new JSONObject().put("profile", profile));
        } catch (SecurityException unavailable) {
            local("adapter", "Local profile inventory unavailable", new JSONObject());
        }
        if (classic && service.phone == this) {
            if (!panClear(service, adapter) || adapter.isDiscovering())
                throw new IllegalStateException("Bluetooth connection or discovery in use");
            ownsDiscovery = adapter.startDiscovery();
            if (!ownsDiscovery)
                throw new IllegalStateException("Android declined Classic discovery");
        }
    }

    private void local(String addr, String name, JSONObject extra) throws JSONException {
        if (service.phone != this) return; // A full writer queue can end the lease during startup.
        service.record(
                RfEvidence.event(
                                PHONE,
                                UUID.randomUUID().toString(),
                                addr,
                                name,
                                System.currentTimeMillis(),
                                "local_event",
                                Double.NaN,
                                1)
                        .put("session", sid)
                        .put("detail", extra));
    }

    void close() {
        if (ownsDiscovery)
            try {
                adapter.cancelDiscovery();
            } catch (RuntimeException ignored) {
            }
        ownsDiscovery = false;
        if (receiver != null) {
            try {
                service.unregisterReceiver(receiver);
            } catch (RuntimeException ignored) {
            }
            receiver = null;
        }
    }
}
