"""Exercise the no-Termux safety boundary on an isolated API 33 emulator."""
import argparse
import re
from pathlib import Path
import subprocess

from live_radar_emulator import adb, enable_live_ui, launch, pkg, serial, shell, tap


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("apk", type=Path)
    parser.add_argument("--screenshot", type=Path)
    args = parser.parse_args()
    assert shell("getprop", "ro.kernel.qemu") == "1"
    assert shell("getprop", "ro.build.version.sdk") == "33"
    assert not shell("pm", "list", "packages", "com.termux")
    assert "Success" in adb("install", "-r", args.apk.resolve())
    ui = enable_live_ui()
    shell("input", "keyevent", "KEYCODE_WAKEUP")
    shell("wm", "dismiss-keyguard")
    shell("am", "force-stop", pkg)
    launch()
    assert ui(description="Home tab").wait(timeout=8)

    def tap_text(text):
        control = ui(text=text)
        if not control.wait(timeout=2):
            ui(scrollable=True).scroll.to(text=text)
        control.click(timeout=3)

    tap_text("System health")
    tap_text("Advanced Wi-Fi monitor")
    assert ui(text="Check backend and root").wait(timeout=4)
    code = re.search(r"versionCode=(\d+)", shell("dumpsys","package",pkg))[1]
    assert ui(textContains="code "+code).exists
    tap_text("Show connection and recovery setup")
    tap_text("Request paired iPhone network")
    assert ui(text="Request the paired Bluetooth network?").wait(timeout=4)
    tap("Cancel")
    tap_text("Request paired iPhone network")
    tap("Request network")
    pending = ui(textContains="Request expires in")
    terminal = ui(textContains="Android could not supply")
    assert pending.wait(timeout=4) or terminal.exists
    if pending.exists:
        shell("input", "keyevent", "KEYCODE_HOME")
        assert "PanRecoveryService" in shell("dumpsys", "activity", "services", pkg)
        launch()
        if not (ui(text="Release Bluetooth recovery link").wait(timeout=2) or ui(text="Advanced Wi-Fi").exists or ui(text="Show connection and recovery setup").exists):
            tap_text("System health")
            tap_text("Advanced Wi-Fi monitor")
        if ui(text="Show connection and recovery setup").exists:
            tap_text("Show connection and recovery setup")
        tap_text("Release Bluetooth recovery link")
        assert ui(textContains="released by operator").wait(timeout=4)
        assert "PanRecoveryService" not in shell("dumpsys", "activity", "services", pkg)
    tap_text("Bluetooth PAN setup")
    assert ui(textContains="Personal Hotspot").wait(timeout=4)
    tap("Back")
    tap_text("Check backend and root")
    assert ui(text="Allow Termux commands?").wait(timeout=4)
    tap("Cancel")
    if args.screenshot:
        args.screenshot.write_bytes(
            subprocess.check_output(["adb", "-s", serial, "exec-out", "screencap", "-p"])
        )
    assert not ui(text="Start beacon survey").info["enabled"]
    ui(scrollable=True).scroll.to(text="Emergency Wi-Fi restoration")
    assert not ui(text="Emergency Wi-Fi restoration").info["enabled"]
    shell("input", "keyevent", "KEYCODE_BACK")
    assert ui(text="Advanced Wi-Fi monitor").wait(timeout=4)
    print("PASS Home navigation, build identity, PAN help, optional permission and blocked start without Termux")


if __name__ == "__main__":
    main()
