package com.digitaldropkick.pocket;

import android.content.*;

/**
 * Android delivers its one-shot consent result here. The owner rechecks UsbManager.hasPermission.
 */
public final class UsbGrant extends BroadcastReceiver {
    static void request(Context context, android.hardware.usb.UsbManager usb, android.hardware.usb.UsbDevice radio) {
        android.app.PendingIntent result = android.app.PendingIntent.getBroadcast(context,82,
                new Intent(context,UsbGrant.class),android.app.PendingIntent.FLAG_IMMUTABLE);
        usb.requestPermission(radio,result);
    }

    @Override
    public void onReceive(Context c, Intent i) {
        if (HomeReceiver.ACTION.equals(i.getAction()) && i.getData()!=null)
            HomeReceiver.granted(c,i.getData().getLastPathSegment());
    }
}
