"""Verify reviewed location history across a reboot of a disposable Android 13 emulator."""

import hashlib
from pathlib import Path
import subprocess
import sys
import time

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from live_radar_emulator import adb, enable_live_ui, launch, pkg, serial, shell, sql


def evidence():
    rows = sql(
        "SELECT name||char(10)||row FROM receipt "
        "WHERE name LIKE 'inventory-location/v1/%' ORDER BY name"
    )
    assert rows
    return (
        hashlib.sha256(rows.encode()).hexdigest(),
        sql("SELECT count(*) FROM observation"),
        sql("PRAGMA user_version"),
    )


def run():
    assert pkg.endswith(".debug")
    assert shell("getprop", "ro.kernel.qemu") == "1"
    assert shell("getprop", "ro.build.version.sdk") == "33"
    before = evidence()
    adb("reboot")
    subprocess.run(["adb", "-s", serial, "wait-for-device"], timeout=120, check=True)
    for _ in range(120):
        if shell("getprop", "sys.boot_completed") == "1":
            break
        time.sleep(1)
    assert shell("getprop", "sys.boot_completed") == "1"
    shell("input", "keyevent", "KEYCODE_WAKEUP")
    shell("wm", "dismiss-keyguard")
    launch()
    ui = enable_live_ui()
    assert ui(description="Home tab").wait(timeout=30)
    ui(description="Home tab").click()
    ui(scrollable=True).scroll.to(text="Locations / Baselines")
    ui(text="Locations / Baselines").click(timeout=12)
    assert ui(text="Baseline integrity").wait(timeout=90)
    ui(text="Baseline integrity").click()
    assert ui(textContains="4 measured journal rows").wait(timeout=10)
    assert ui(textContains="1 additional retained-report aggregates").exists
    assert before == evidence()
    assert sql("PRAGMA integrity_check") == "ok"
    print("PASS · emulator reboot retained the revision digest, observation count, schema and dashboard totals.")


if __name__ == "__main__":
    run()
