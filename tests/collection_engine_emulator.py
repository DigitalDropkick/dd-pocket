"""Reconcile a GUI-started BLE and managed Wi-Fi recording on the disposable Android 13 netsim AVD."""
import argparse
import json
import os
from pathlib import Path
import re
import selectors
import statistics
import subprocess
import sys
import time

from live_radar_emulator import adb, enable_live_ui, launch, pkg, shell, sql, tap
from asset_registry_emulator import wait_for


def pss_kib():
    match = re.search(r"TOTAL PSS:\s*([\d,]+)", shell("dumpsys", "meminfo", pkg))
    if not match:
        raise AssertionError("No process memory sample")
    return int(match[1].replace(",", ""))


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--seconds", choices=[30, 120, 1800], default=1800, type=int)
    parser.add_argument("--screens", type=Path)
    args = parser.parse_args()
    assert shell("getprop", "ro.kernel.qemu") == "1"
    assert shell("getprop", "ro.build.version.sdk") == "33"
    assert "Success" in adb("install", "-r", args.apk.resolve())
    ui = enable_live_ui()
    for permission in ("BLUETOOTH_SCAN", "BLUETOOTH_CONNECT", "ACCESS_COARSE_LOCATION",
                       "ACCESS_FINE_LOCATION", "POST_NOTIFICATIONS"):
        shell("pm", "grant", pkg, "android.permission." + permission)
    shell("input", "keyevent", "KEYCODE_WAKEUP")
    shell("wm", "dismiss-keyguard")
    launch()
    assert ui(description="Home tab").wait(timeout=8)
    ui(description="Home tab").click()
    assert sql("SELECT count(*) FROM field_run WHERE state='collecting'") == "0"
    before = int(sql("SELECT coalesce(max(rowid),0) FROM field_run"))
    fixture = Path(__file__).with_name("guided_beacon_emulator.py")
    address = "C2:00:5E:00:53:42"

    def screenshot(name):
        if args.screens:
            args.screens.mkdir(exist_ok=True, parents=True)
            (args.screens / name).write_bytes(subprocess.check_output(
                ["adb", "-s", os.environ["ANDROID_SERIAL"], "exec-out", "screencap", "-p"]))

    with subprocess.Popen([sys.executable, str(fixture), "--emulator-transmitter", address],
                          stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True) as tx:
        def expect(word):
            with selectors.DefaultSelector() as ready:
                ready.register(tx.stdout, selectors.EVENT_READ)
                assert ready.select(12) and tx.stdout.readline().strip() == word
        try:
            expect("ready")
            tx.stdin.write("on\n")
            tx.stdin.flush()
            expect("on")
            tap("BLE + Wi-Fi")
            ui(description="Duration", className="android.widget.Spinner").click()
            tap({30:"30 seconds", 120:"2 minutes", 1800:"30 minutes"}[args.seconds])
            for caption in ("Bluetooth LE advertisements", "Managed Android Wi-Fi discovery"):
                if not ui(text=caption).info["checked"]:
                    ui(text=caption).click()
            tap("Start")
            cond = "rowid>" + str(before)
            wait_for(lambda: sql("SELECT count(*) FROM field_run WHERE " + cond + " AND state='collecting'") == "2")
            ids = sql("SELECT id FROM field_run WHERE " + cond).splitlines()
            assert len(ids) == 2 and all(re.fullmatch(r"[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}", sid) for sid in ids)
            scope = "sid IN ('" + "','".join(ids) + "')"
            started = time.monotonic()
            tap("Live tab")
            shell("cmd", "wifi", "start-scan")
            tap("Environmental overview")
            assert ui(textContains="current identities").wait(timeout=10), "Overview did not load real rows"
            screenshot("environment-overview.png")
            tap("Signal radar")
            screenshot("signal-radar.png")
            print("Both views opened during the same two service sessions.", flush=True)
            screen_off = False
            resumed = False
            memory = []
            while True:
                elapsed = time.monotonic() - started
                if args.seconds >= 120 and elapsed >= 30 and not screen_off and not resumed:
                    shell("input", "keyevent", "KEYCODE_SLEEP")
                    screen_off = True
                if screen_off and elapsed >= args.seconds * .55:
                    shell("input", "keyevent", "KEYCODE_WAKEUP")
                    shell("wm", "dismiss-keyguard")
                    screen_off = False
                    resumed = True
                    # Leave the frontend entirely. Both service sessions retain their deadlines.
                    shell("input", "keyevent", "KEYCODE_HOME")
                    launch()
                memory.append(pss_kib())
                status = sql("SELECT state||':'||sources FROM field_run WHERE " + cond)
                print(f"{elapsed:.0f}s PSS {memory[-1]} KiB; {status.splitlines()}", flush=True)
                if "collecting:" not in status:
                    break
                assert elapsed < args.seconds + 35, "Bounded recording did not finish"
                time.sleep(max(1, min(57, args.seconds - elapsed + 1)))
            q = ("SELECT sources,state,received,inserted,duplicates,failed,"
                 "(SELECT count(*) FROM observation o WHERE o.sid=f.id),measured,"
                 "(SELECT count(*) FROM observation o WHERE o.sid=f.id AND o.category IN "
                 "('advertisement','platform_update','classic_response')) "
                 "FROM field_run f JOIN write_health w ON w.sid=f.id WHERE f." + cond)
            records = [line.split("|") for line in sql(q).splitlines()]
            assert len(records) == 2, records
            for source, state, received, inserted, duplicates, failed, actual, measured, counted in records:
                assert state == "complete" and int(failed) == 0, records
                assert int(received) == int(inserted) + int(duplicates) and inserted == actual, records
                assert int(measured) > 0 and measured == counted, records
            assert int(sql("SELECT count(*) FROM observation WHERE " + scope
                           + " AND category='advertisement' AND upper(identity) LIKE 'BLUETOOTH LE|" + address + "|%'")) > 0
            assert sql("PRAGMA integrity_check") == "ok"
            print(json.dumps({"seconds": args.seconds, "reconciled": records,
                              "pss_kib": memory, "late_median_kib": statistics.median(memory[len(memory)//2:])}), flush=True)
        finally:
            if tx.poll() is None:
                tx.stdin.write("exit\n")
                tx.stdin.flush()
                tx.wait(timeout=10)
            shell("input", "keyevent", "KEYCODE_WAKEUP")
            shell("wm", "dismiss-keyguard")


if __name__ == "__main__":
    run()
