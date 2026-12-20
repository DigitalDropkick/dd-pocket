"""Exercise the real foreground cycle with an unsatisfied GPS gate on an isolated Android 13 AVD."""
from pathlib import Path
import re
from subprocess import CalledProcessError
import sys
import time
import xml.etree.ElementTree as ET

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from live_radar_emulator import adb, enable_live_ui, launch, pkg, shell, sql


def preferences():
    # SharedPreferences can briefly have only its backup, or a partial new XML,
    # while the foreground service commits its stop receipt.
    deadline = time.monotonic() + 3
    while True:
        try:
            root = ET.fromstring(shell("run-as", pkg, "cat", "shared_prefs/nearby-rounds.xml"))
            break
        except (ET.ParseError, CalledProcessError):
            if time.monotonic() >= deadline:
                raise
            time.sleep(.1)
    return {item.get("name"): item.get("value", item.text or "") for item in root}


def run(apk):
    assert pkg.endswith(".debug") and shell("getprop", "ro.kernel.qemu") == "1"
    assert shell("getprop", "ro.build.version.sdk") == "33"
    assert "Success" in adb("install", "-r", str(Path(apk).resolve()))
    assert shell("pm", "clear", pkg) == "Success"
    for permission in ("ACCESS_COARSE_LOCATION", "ACCESS_FINE_LOCATION", "BLUETOOTH_SCAN",
                       "BLUETOOTH_CONNECT", "POST_NOTIFICATIONS"):
        shell("pm", "grant", pkg, "android.permission." + permission)
    # Text entry can otherwise trigger AOSP Keyboard's unrelated contacts prompt.
    # Keep contacts denied in the disposable Android 13 test environment.
    keyboard = shell("settings", "get", "secure", "default_input_method").split("/")[0]
    if keyboard == "com.android.inputmethod.latin":
        shell("pm", "revoke", "--user", "0", keyboard, "android.permission.READ_CONTACTS")
        shell("pm", "set-permission-flags", "--user", "0", keyboard,
              "android.permission.READ_CONTACTS", "user-fixed")
    shell("input", "keyevent", "KEYCODE_WAKEUP")
    shell("wm", "dismiss-keyguard")
    launch()
    ui = enable_live_ui()
    ui(description="Home tab").wait(timeout=10)

    def tap(label):
        selector = {"textMatches": "(?i)^" + re.escape(label) + "$"}
        if not ui(**selector).wait(timeout=1):
            ui(scrollable=True, className="android.widget.ScrollView").scroll.to(**selector)
        ui(**selector).click(timeout=8)

    def cycle_checkbox(label):
        # The Live tab remains visible while the new dialog is attaching.
        assert ui(resourceId="android:id/button1", textMatches="(?i)^Start cycle$").wait(timeout=10)
        selector = {"className": "android.widget.CheckBox", "text": label}
        control = ui(**selector)
        if not control.wait(timeout=1):
            ui(scrollable=True, className="android.widget.ScrollView").scroll.to(**selector)
        assert control.wait(timeout=6), label
        return control

    def choose(description, text, hold_open=False):
        control = {"description": description, "className": "android.widget.Spinner"}
        if not ui(**control).exists:
            ui(scrollable=True, className="android.widget.ScrollView").scroll.to(**control)
        ui(**control).click(timeout=6)
        option = ui(text=text)
        if not option.wait(timeout=3):
            ui(className="android.widget.ListView",scrollable=True).scroll.to(text=text)
        if hold_open:
            time.sleep(13)  # Cross the 10-second Home presentation refresh.
            assert option.exists, "Home replaced the duration picker during a health refresh"
        option.click(timeout=3)

    def enter_dwell(label, seconds):
        field = ui(description=label)
        if not field.wait(timeout=1):
            ui(scrollable=True, className="android.widget.ScrollView").scroll.to(description=label)
        field.set_text(seconds)
        assert field.get_text() == seconds
        if "mInputShown=true" in shell("dumpsys", "input_method"):
            ui.press("back")

    choose("Root Wi-Fi listening time", "Custom · set time per channel")
    tap("Start Root Wi-Fi survey")
    assert ui(text="Custom channel listening time").wait(timeout=5)
    assert ui(textContains="36 min of listening across 12 channels").wait(timeout=5)
    enter_dwell("Seconds for all channels", "0")
    tap("Apply to all channels")
    assert ui(text="Select at least one channel.").wait(timeout=5)
    enter_dwell("Ch 1 · 2412 MHz", "185")
    assert ui(textContains="3 min 5 s of listening across 1 channel").wait(timeout=5)
    enter_dwell("Seconds for all channels", "180")
    tap("Apply to all channels")
    enter_dwell("Ch 1 · 2412 MHz", "0")
    assert ui(textContains="33 min of listening across 11 channels").wait(timeout=5)
    tap("Review sweep")
    assert ui(textContains="33 min of listening across 11 channels").wait(timeout=3)
    tap("Cancel")
    longer = "3 minutes · twelve channels, dual band"
    choose("Root Wi-Fi listening time", longer, hold_open=True)
    time.sleep(13)
    tap("Start Root Wi-Fi survey")
    assert ui(textContains="15 seconds per channel").wait(timeout=4)
    assert ui(textContains="No hotspot, tether or internet is needed.").exists
    tap("Cancel")
    tap("Start Root Wi-Fi survey")
    tap("Verify and start")
    public_status = ui(textMatches="(?is).*(grant the Termux|could not reach Termux|install or open Termux|Termux command permission).*")
    assert public_status.wait(timeout=20), "The standalone Home path should report a missing bridge locally"
    tap("Root Wi-Fi preflight")
    choose("Beacon survey profile", "2 minutes · twelve channels, dual band")
    tap("Show connection and recovery setup")
    tap("Open USB tethering settings")
    assert ui(packageName="com.android.settings").wait(timeout=6)
    shell("input","keyevent","KEYCODE_BACK")
    assert ui(text="Choose and verify owned peer").exists or ui(scrollable=True).scroll.to(text="Choose and verify owned peer")
    shell("input","keyevent","KEYCODE_BACK")
    assert ui(description="Home tab").wait(timeout=6)
    ui(description="Live tab").click(timeout=20)
    tap("Coverage cycle")
    tap("Choose receiver place")
    tap("Home · Set GPS footprint")
    ui(description="Centre latitude").set_text("1")
    ui(description="Centre longitude").set_text("1")
    ui(description="Centre uncertainty in metres").set_text("7")
    if "mInputShown=true" in shell("dumpsys", "input_method"):
        ui.press("back")
    ui(resourceId="android:id/button1", textMatches="(?i)^Save place$").click(timeout=6)
    assert ui(text="Define receiver place").wait_gone(timeout=8), "Place editor did not save"
    root_label = "Include guarded root Wi-Fi beacons each cycle"
    box = cycle_checkbox(root_label)
    if not box.info["checked"]:
        box.click()
    choose("Root Wi-Fi listening time per cycle", longer)
    tap("Restrict root listening to my GPS footprint")
    tap("Start cycle")
    assert ui(textContains="Start recurring offline beacon listening").wait(timeout=5)
    assert ui(textContains=longer).exists
    tap("Authorize this run")
    tap("Coverage cycle")
    first_retry = 0
    deadline = time.monotonic() + 150
    while time.monotonic() < deadline:
        state = preferences()
        assert state.get("nativeId", "") == "" and state.get("nativeIndex") == "-1"
        retry = int(state.get("nativeRetryAt", "0"))
        if retry and not first_retry:
            first_retry = retry
        if first_retry and retry > first_retry:
            break
        time.sleep(2)
    else:
        raise AssertionError("The same cycle did not retry its blocked GPS gate")
    assert state["root"] == state["localRoot"] == state["restrictFootprint"] == "true"
    assert state["roundGps"] == "false", "Selecting a gate must not silently enable GPS recording"
    assert state["rootProfile"] == "dual-15"
    assert "Native Wi-Fi waiting" in state["nativeNote"]
    assert any(term in state["nativeNote"] for term in ("GPS", "outside"))
    assert ui(textStartsWith="Native Wi-Fi waiting").wait(timeout=6)
    tap("Cycle evidence")
    tap("Current or last cycle")
    assert ui(textContains="Native Wi-Fi waiting").wait(timeout=8)
    assert "Native Wi-Fi\nNo saved measurements" in ui(textContains="Native Wi-Fi waiting").get_text()
    tap("Close")
    tap("Stop and save")
    deadline = time.monotonic() + 12
    while preferences().get("id") and time.monotonic() < deadline:
        time.sleep(.25)
    ended = preferences()
    assert not ended.get("id") and "did not start" in ended["nativeNote"]
    assert sql("SELECT count(*) FROM observation WHERE src='Native Wi-Fi'") == "0"
    shell("am", "force-stop", pkg)
    launch()
    ui(description="Live tab").click(timeout=15)
    tap("Coverage cycle")
    saved = preferences()
    assert saved["root"] == "true" and saved["roundGps"] == "false"
    assert saved["rootProfile"] == "dual-15"
    assert cycle_checkbox("Record receiver GPS").info["checked"] is False
    assert cycle_checkbox(root_label).info["checked"] is True
    tap("Cancel")
    print("PASS actual AVD foreground cycle · separate run approval, two GPS checks, visible per-cycle evidence, zero fabricated native rows, stop and preference readback.", flush=True)


if __name__ == "__main__":
    run(sys.argv[1])
