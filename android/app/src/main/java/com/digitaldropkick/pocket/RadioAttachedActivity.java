package com.digitaldropkick.pocket;

import android.app.Activity;
import android.content.Intent;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Bundle;

/** Only Android's USB resolver may launch this entry point. Never forward its extras. */
public final class RadioAttachedActivity extends Activity {
  @Override
  protected void onCreate(Bundle state) {
    super.onCreate(state);
    try {
      if (state != null || !UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(getIntent().getAction()))
        return;
      UsbDevice notice = getIntent().getParcelableExtra(UsbManager.EXTRA_DEVICE);
      ReceiverUsb usb = new ReceiverUsb(this);
      if (notice == null || usb.radios.size() != 1) return;
      UsbDevice current = usb.find(notice.getDeviceId());
      if (!usb.hasGrant(current)) return;
      startActivity(new Intent(this, LoRaSurveyActivity.class)
          .putExtra("attachment", current.getDeviceId()).putExtra("gps", false));
    } finally {
      finish();
    }
  }
}
