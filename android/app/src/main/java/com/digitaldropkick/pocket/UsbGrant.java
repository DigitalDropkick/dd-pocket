package com.digitaldropkick.pocket;

import android.app.PendingIntent;
import android.content.*;
import android.hardware.usb.*;
import android.net.Uri;

/** The receiver treats a callback as a wakeup and the current UsbManager grant as authoritative. */
public final class UsbGrant extends BroadcastReceiver {
  static final String CYCLE = "com.digitaldropkick.pocket.CYCLE_USB_GRANT";

  static void request(Context c, UsbManager usb, UsbDevice radio) {
    request(c, usb, radio, null, null);
  }

  static void request(Context c, UsbManager usb, UsbDevice radio, String action, String attempt) {
    Intent i = new Intent(c, UsbGrant.class).setAction(action);
    if (attempt != null)
      i.setData(
          new Uri.Builder()
              .scheme("dd-pocket")
              .authority("survey-usb")
              .appendPath(attempt)
              .build());
    usb.requestPermission(
        radio,
        PendingIntent.getBroadcast(
            c, radio.getDeviceId(), i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_ONE_SHOT));
  }

  @Override
  public void onReceive(Context c, Intent i) {
    if (i.getData() == null) return;
    String attempt = i.getData().getLastPathSegment();
    if (HomeReceiver.ACTION.equals(i.getAction())) HomeReceiver.granted(c, attempt);
    else if (CYCLE.equals(i.getAction()) && attempt != null) {
      SharedPreferences p = c.getSharedPreferences("sweep-usb-consent", 0);
      if (attempt.equals(p.getString("pending", "")))
        p.edit().putString("returned", attempt).apply();
    }
  }
}
