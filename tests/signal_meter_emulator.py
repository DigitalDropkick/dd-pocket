"""Exercise the signal locator with virtual BLE and Wi-Fi on a disposable API 33 emulator."""

import argparse
import re
import selectors
import subprocess
import sys
from pathlib import Path

from live_radar_emulator import adb, enable_live_ui, launch, pkg, serial, shell, tap
from unified_live_emulator import BLE, find, hit, point


def open_locator(radio, address):
    hit(radio, address)
    tap("Open signal locator")
    find(
        lambda node: node.get("class") == "android.widget.ProgressBar"
        and node.get("content-desc") == "Received signal strength"
    )
    reading = find(lambda node: re.fullmatch(r"-?\d+\.\d dBm", node.get("text", "")))
    return float(reading.get("text").split()[0])

def check_optional_camera(ui):
    """Exercise the actual camera route on a fixture image without the AR service."""
    assert not shell("pm", "list", "packages", "com.google.ar.core")
    tap("Camera locator")
    deny = ui(resourceId="com.android.permissioncontroller:id/permission_deny_button")
    assert deny.wait(timeout=8)
    deny.click()
    assert ui(textStartsWith="Camera access is off").wait(timeout=6)
    assert ui(text="Signal locator").exists
    tap("Camera locator")
    allow = ui(resourceId="com.android.permissioncontroller:id/permission_allow_foreground_only_button")
    assert allow.wait(timeout=8)
    allow.click()
    assert ui(textStartsWith="Camera locator · experimental").wait(timeout=12)
    assert ui(text="Retry camera").wait(timeout=20)
    assert not ui(text="Sampled spots").info["enabled"]
    assert ui(text="Classify device").exists and ui(text="Site baseline").exists
    tap("Classify device")
    assert ui(description="Relationship").wait(timeout=5)
    ui.press("back")
    assert ui(textStartsWith="Camera locator · experimental").wait(timeout=6)
    tap("Done")
    assert ui(text="Signal locator").wait(timeout=5)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("apk", type=Path)
    parser.add_argument("--screenshot", type=Path)
    parser.add_argument("--camera-fallback", action="store_true")
    args = parser.parse_args()
    assert shell("getprop", "ro.kernel.qemu") == "1"
    assert shell("getprop", "ro.build.version.sdk") == "33"
    assert "Success" in adb("install", "-r", args.apk.resolve())
    ui = enable_live_ui()
    # AOSP's optional keyboard contacts prompt can overlay the classification dialog.
    shell("pm", "set-permission-flags", "com.android.inputmethod.latin",
          "android.permission.READ_CONTACTS", "user-set", "user-fixed")
    for permission in ("BLUETOOTH_SCAN", "BLUETOOTH_CONNECT", "ACCESS_COARSE_LOCATION", "ACCESS_FINE_LOCATION"):
        shell("pm", "grant", pkg, "android.permission." + permission)
    shell("settings", "put", "system", "user_rotation", "0")
    if args.camera_fallback:
        shell("pm", "revoke", pkg, "android.permission.CAMERA")
        shell("pm", "clear-permission-flags", pkg, "android.permission.CAMERA", "user-set", "user-fixed")
    shell("am", "force-stop", pkg)
    launch()
    find(lambda node: node.get("content-desc") == "Live tab")
    tap("Live tab")
    ui(scrollable=True).scroll.to(text="View options")
    ui(text="View options").click()
    mode = ui(textStartsWith="Bluetooth listen only")
    assert mode.wait(timeout=4)
    if mode.info["checked"]:
        mode.click()
    tap("Apply")
    shell("input", "swipe", 500, 650, 500, 1850, 220)
    shell("cmd", "wifi", "start-scan")  # Request a new platform callback from the virtual AP.

    wifi = point("Android Wi-Fi").get("content-desc").split(" · ")[2]
    assert open_locator("Android Wi-Fi", wifi) < 0
    assert not ui(text="Camera locator").exists
    checkbox = ui(text="Vibrate when the signal strengthens")
    assert checkbox.info["enabled"] and not checkbox.info["checked"]
    if args.screenshot:
        args.screenshot.parent.mkdir(parents=True, exist_ok=True)
        args.screenshot.write_bytes(subprocess.check_output(["adb", "-s", serial, "exec-out", "screencap", "-p"]))
    tap("Done")

    fixture = Path(__file__).with_name("guided_beacon_emulator.py")
    with subprocess.Popen(
        [sys.executable, str(fixture), "--emulator-transmitter", BLE],
        stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True
    ) as tx:
        def acknowledgement(expected):
            with selectors.DefaultSelector() as selector:
                selector.register(tx.stdout, selectors.EVENT_READ)
                assert selector.select(12) and tx.stdout.readline().strip() == expected

        def command(word):
            tx.stdin.write(word + "\n")
            tx.stdin.flush()
            acknowledgement(word)

        try:
            acknowledgement("ready")
            command("on")
            open_locator("Bluetooth LE", BLE)
            assert checkbox.info["enabled"] and not checkbox.info["checked"]
            if args.camera_fallback:
                check_optional_camera(ui)
            tap("Classify device")
            ui(description="Relationship").click()
            ui(text="Device I manage").click()
            ui(description="Private label (optional)", className="android.widget.EditText").set_text("Bench beacon")
            tap("Save classification")
            assert ui(textContains="Device I manage · Bench beacon").wait(timeout=5)
            assert ui(text="Signal locator").exists
            checkbox.click()
            assert checkbox.info["checked"]
            command("off")
            find(lambda node: node.get("text") == "No fresh reading", 44)
            assert not checkbox.info["enabled"]
            tap("Classify device")
            tap("Clear classification", scroll=True)
            tap("Clear classification")
            assert ui(textContains="Unclassified").wait(timeout=5)
            tap("Done")
        finally:
            tx.stdin.write("exit\n")
            tx.stdin.flush()
            tx.wait(timeout=10)
    print("PASS measured Wi-Fi and BLE locators, exact managed BLE label, reversible after signal loss, and opt-in feedback.")


if __name__ == "__main__":
    main()
