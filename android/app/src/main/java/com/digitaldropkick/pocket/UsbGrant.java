package com.digitaldropkick.pocket;

import android.content.*;

/**
 * Android delivers its one-shot consent result here. The owner rechecks UsbManager.hasPermission.
 */
public final class UsbGrant extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {}
}
