"""Record receiver fixes from the API 33 virtual GPS, then reopen and inspect the route."""
import json
from pathlib import Path
import sys
import time

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from asset_registry_emulator import wait_for
from live_radar_emulator import adb, enable_live_ui, launch, pkg, shell, sql, tap


def run():
    ui = enable_live_ui()
    assert shell("getprop", "ro.build.version.sdk") == "33" and pkg.endswith(".debug")
    assert sql("SELECT count(*) FROM receiver_run WHERE ended IS NULL") == "0"
    assert sql("SELECT count(*) FROM field_run WHERE ended IS NULL") == "0"
    for permission in ("ACCESS_COARSE_LOCATION", "ACCESS_FINE_LOCATION", "POST_NOTIFICATIONS"):
        shell("pm", "grant", pkg, "android.permission." + permission)
    old_wifi = shell("settings", "get", "global", "wifi_on")
    assert old_wifi in ("0", "1")
    shell("am", "force-stop", pkg)
    shell("input", "keyevent", "KEYCODE_WAKEUP")
    shell("wm", "dismiss-keyguard")
    launch()
    assert ui(description="Home tab").wait(timeout=10)
    tap("GPS route", scroll=True)
    assert ui(text="Independent GPS survey").wait(timeout=6)
    ui(description="Bounded duration").click()
    ui(text="30 seconds").click()
    assert ui(text="Record this receiver’s GPS").info["checked"]
    ui(textMatches="(?i)start survey").click()
    query = "SELECT id FROM receiver_run WHERE ended IS NULL"
    wait_for(lambda: bool(sql(query)), 8)
    sid = sql(query)
    where = " FROM session_event WHERE sid='" + sid + "' AND kind='fix'"
    try:
        shell("input", "keyevent", "KEYCODE_HOME")
        shell("input", "keyevent", "KEYCODE_SLEEP")
        shell("svc", "wifi", "disable")
        wait_for(lambda: shell("settings", "get", "global", "wifi_on") == "0", 6)
        for i in range(4):
            assert "OK" in adb("emu", "geo", "fix", str(0.01 + i * 0.001), "0.02")
            time.sleep(3.4)
        assert int(sql("SELECT count(*)" + where)) >= 2, "Missing virtual GPS fixes while screen off"
    finally:
        if old_wifi == "1":
            shell("svc", "wifi", "enable")
        shell("input", "keyevent", "KEYCODE_WAKEUP")
        shell("wm", "dismiss-keyguard")
    body_query = "SELECT body FROM receiver_run WHERE id='" + sid + "' AND ended IS NOT NULL"
    wait_for(lambda: bool(sql(body_query)), 40)
    body = json.loads(sql(body_query))
    assert body["state"] == "complete" and not body["radio"]
    def fixes():
        return [json.loads(row) for row in sql("SELECT row" + where + " ORDER BY t").splitlines()]
    recorded = fixes()
    matched = {round(f["lon"], 3) for f in recorded if abs(f["lat"] - 0.02) < 0.00005}
    assert len(matched.intersection({0.01, 0.011, 0.012, 0.013})) >= 2
    assert all(f["accuracy_m"] >= 0 and f["time"] > 0 for f in recorded)
    assert sql("SELECT count(*) FROM session_event WHERE kind='packet' AND sid='" + sid + "'") == "0"
    shell("am", "force-stop", pkg)
    launch()
    assert ui(description="Home tab").wait(timeout=10)
    tap("Receiver map", scroll=True)
    assert ui(text="Receiver positions and measured coverage").wait(timeout=8)
    ui(scrollable=True).scroll.to(text="Receiver fix")
    ui(text="Receiver fix").click(timeout=6)
    assert ui(text="Receiver position").wait(timeout=6)
    assert ui(textContains="Accuracy").exists
    assert fixes() == recorded
    print(f"{len(recorded)} GPS-only fixes retained across closed UI, Wi-Fi off, screen off and cold restart; receiver map opened measured positions with accuracy and zero RF packets.")


if __name__ == "__main__":
    run()
