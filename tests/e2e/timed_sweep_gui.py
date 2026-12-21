"""Synthetic, disposable API 33 AVD. Verify timed stop on power, heat and an actual rollover."""

import hashlib
import io
import json
import re
import sys
import time
import xml.etree.ElementTree as ET
import zipfile

import uiautomator2 as u2
from mesh_filter_gui import cast
from sweep_gui import COMP, PKG, SERIAL, adb, await_value, shell, sql


def state():
    data = ET.fromstring(shell("run-as", PKG, "cat", "shared_prefs/nearby-rounds.xml"))
    return {n.get("name"): n.get("value", n.text) for n in data}


def archive(run):
    for folder in shell("run-as", PKG, "ls", "files/sweeps").splitlines()[-4:]:
        if not re.fullmatch("Survey-[0-9]+", folder):
            continue
        base = "files/sweeps/" + folder + "/"
        meta = json.loads(shell("run-as", PKG, "cat", base + "session.json"))
        if meta.get("run") == run and meta.get("sha256"):
            data = adb("exec-out", "run-as", PKG, "cat", base + "evidence.zip")
            assert hashlib.sha256(data).hexdigest() == meta["sha256"]
            with zipfile.ZipFile(io.BytesIO(data)) as z:
                assert z.testzip() is None
                saved = json.loads(z.read("manifest.json"))
                assert saved["run"] == run and saved["powered_guard"]
                assert saved["planned_duration_ms"] in range(1_790_000, 1_800_001)
                assert (
                    saved["stop_basis"] == "elapsed"
                    and saved["planned_stop_ms"] > saved["started"]
                )
                assert not saved["gps_requested"] and not saved["root_requested"]
                assert not saved["classic_requested"]
                return (saved, len(z.read("observations.jsonl").splitlines()))
    return None


def main(natural=False):
    assert re.fullmatch(r"emulator-[0-9]+", SERIAL)
    assert shell("getprop", "ro.kernel.qemu") == "1"
    assert shell("getprop", "ro.build.version.sdk") == "33" and PKG.endswith(".debug")
    for permission in (
        "ACCESS_COARSE_LOCATION",
        "ACCESS_FINE_LOCATION",
        "BLUETOOTH_CONNECT",
        "BLUETOOTH_SCAN",
        "POST_NOTIFICATIONS",
    ):
        shell("pm", "grant", PKG, "android.permission." + permission)
    ui = u2.connect(SERIAL)
    ui.screen_on()
    ui.press("menu")
    shell("am", "start", "-W", "-n", COMP)

    def find(**selector):
        if not ui(**selector).wait(timeout=1) and ui(scrollable=True).exists:
            ui(scrollable=True).scroll.to(**selector)
        assert ui(**selector).wait(timeout=9), list(selector)
        return ui(**selector)

    def press(title):
        find(textMatches="(?i)^" + re.escape(title) + "$").click()

    def battery(action, *args):
        shell("dumpsys", "battery", action, *args)

    try:
        battery("set", "ac", "1")
        battery("set", "temp", "325")
        press("Settings")
        for label, on in [
            ("Root Wi-Fi beacon listening", False),
            ("Receiver GPS fixes", False),
            ("LoRa when an authorized USB radio is attached", False),
            ("Repeat until stopped", True),
        ]:
            box = find(text=label)
            if box.info["checked"] != on:
                box.click()
        control = {"description": "Stop and save when repeating"}
        find(**control).click()
        press("At a local time")
        find(textMatches="(?i)^Choose local stop.*").click()
        assert ui(resourceId="android:id/timePicker").wait(timeout=4)
        press("Cancel")
        find(**control).click()
        press("After 30 minutes")
        assert find(textContains="Timed repeat requires external power")
        press("Save")
        with cast("C2:00:5E:00:53:8B", "03032818"):
            for condition in ["heat", "supervised", "ceiling", "power"] + (["clock"] if natural else []):
                battery("set", "ac", "1")
                battery("set", "temp", "325")
                press("Start collection")
                if condition in ("supervised","ceiling"):
                    press("Supervise…")
                    press("Start supervised cycle")
                else:
                    press("Start timed collection")
                assert ui(text="Stop and save").wait(timeout=12)
                assert ui(textContains="Auto-save").wait(timeout=8)
                s = state()
                run = s["id"]
                assert s["continuous"] == "true" and s["cycle"] == "20"
                assert int(s["sweepStopElapsed"]) > int(s["end"])
                await_value(
                    lambda: (
                        sql("SELECT count(*) FROM field_run WHERE ended IS NULL") == "2"
                    )
                )
                if condition == "heat":
                    battery("set", "temp", "390")
                    expected = "39°C"
                elif condition in ("supervised","ceiling"):
                    assert s["supervisedUntilElapsed"] == s["end"]
                    battery("set", "temp", "394")
                    time.sleep(9)
                    assert state().get("id") == run
                    assert ui(textContains="Supervised · 40°C").exists
                    if condition == "ceiling":
                        battery("set", "temp", "400")
                        expected = "40°C"
                    else:
                        battery("unplug")
                        expected = "External power lost"
                elif condition == "power":
                    assert int(s["supervisedUntilElapsed"]) == 0
                    battery("unplug")
                    expected = "External power lost"
                else:
                    shell("input", "keyevent", "KEYCODE_SLEEP")
                    expected = "timed stop"
                    time.sleep(1206)
                    renewed = state()
                    assert (
                        renewed["id"] == run and renewed["end"] == s["sweepStopElapsed"]
                    )
                    assert renewed["sweepStopElapsed"] == s["sweepStopElapsed"]
                    print("Second cycle bounded by the original deadline", flush=True)
                await_value(
                    lambda: not state().get("id"), 630 if condition == "clock" else 20
                )
                saved, rows = await_value(lambda run=run: archive(run), 60)
                assert expected in saved["outcome"]
                if condition!="clock":
                    assert saved["guard_battery_deci_c"] == {"heat":390,"supervised":394,"ceiling":400,"power":325}[condition]
                    assert saved["guard_elapsed_ms"] <= saved["elapsed_duration_ms"]
                if condition in ("supervised","ceiling"):
                    assert saved["thermal_policy"] == "supervised_first_cycle"
                    assert saved["supervised_ms"] == 1200000
                    assert saved["supervised_limit_deci_c"] == 400
                else:
                    assert saved["thermal_policy"] == "standard" and saved["supervised_ms"] == 0
                assert sql("SELECT count(*) FROM field_run WHERE ended IS NULL") == "0"
                elapsed = saved["elapsed_duration_ms"]
                if condition != "clock":
                    press("Saved")
                    row = find(textStartsWith=saved["folder"]).info["text"]
                    assert expected in row and "Planned save" in row and "Ended" in row
                    press("Live")
                if condition == "clock":
                    assert 1_790_000 <= elapsed <= 1_810_000 and rows > 0
                print(
                    "PASS", condition, elapsed, "ms", rows, "observations", flush=True
                )
    finally:
        battery("reset")


if __name__ == "__main__":
    main("--rollover" in sys.argv)
