package com.digitaldropkick.pocket;

import android.content.Context;
import android.content.pm.PackageManager;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Current Android host enumeration. Previous attachments and pairing records never enter this list.
 */
final class ReceiverUsb {
  final List<UsbDevice> radios = new ArrayList<>();
  private final List<String> others = new ArrayList<>();
  final UsbManager manager;
  private final boolean hostFeature;
  private boolean unreadable;

  ReceiverUsb(Context context) {
    manager = context.getSystemService(UsbManager.class);
    hostFeature = context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_USB_HOST);
    try {
      if (manager != null)
        for (UsbDevice device : manager.getDeviceList().values()) {
          if (supported(device.getVendorId(), device.getProductId())) radios.add(device);
          else
            others.add(
                String.format(
                    Locale.ROOT, "%04x:%04x", device.getVendorId(), device.getProductId()));
        }
    } catch (RuntimeException unavailable) {
      radios.clear();
      others.clear();
      unreadable = true;
    }
    radios.sort(Comparator.comparingInt(UsbDevice::getDeviceId));
    others.sort(String::compareTo);
  }

  static boolean supported(int vendor, int product) {
    return vendor == ReceiverService.VID && product == ReceiverService.PID;
  }

  enum Step {
    WAIT,
    CHOOSE,
    ASK_USB,
    WAIT_FOR_GRANT,
    ASK_GPS,
    READY
  }

  static Step next(
      int count, boolean selected, boolean granted, boolean awaitingGrant, boolean needsGps) {
    if (count == 0) return Step.WAIT;
    if (!selected) return Step.CHOOSE;
    if (!granted) return awaitingGrant ? Step.WAIT_FOR_GRANT : Step.ASK_USB;
    return needsGps ? Step.ASK_GPS : Step.READY;
  }

  UsbDevice find(int id) {
    for (UsbDevice d : radios) if (d.getDeviceId() == id) return d;
    return null;
  }

  boolean hasGrant(UsbDevice d) {
    try {
      return manager != null && d != null && manager.hasPermission(d);
    } catch (RuntimeException unavailable) {
      return false;
    }
  }

  String status() {
    if (unreadable || manager == null)
      return "Android USB device list unavailable. Recheck USB below.";
    if (radios.size() > 1)
      return radios.size() + " supported USB radios detected. Select the receiver for this survey.";
    if (radios.size() == 1)
      return hasGrant(radios.get(0))
          ? "Supported USB radio detected · Android access granted"
          : "Supported USB radio detected · Android permission needed";
    if (!others.isEmpty())
      return "Android sees USB " + String.join(", ", others) + ". Expected DDM1 USB ID 239a:8029.";
    return "Android sees no external USB device. "
        + (hostFeature
            ? "Power on DDM1 and connect it directly with a data-capable cable or OTG adapter."
            : "This Android system does not advertise USB host support.");
  }
}
