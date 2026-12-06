"""Exercise a single bounded inquiry with an idle virtual adapter on Android 13."""
import json
from pathlib import Path
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from asset_registry_emulator import wait_for
from live_radar_emulator import enable_live_ui, launch, pkg, shell, sql


def run():
    ui = enable_live_ui()
    assert shell("getprop", "ro.build.version.sdk") == "33" and pkg.endswith(".debug")
    assert sql("SELECT count(*) FROM field_run WHERE ended IS NULL") == "0"
    for permission in ("BLUETOOTH_CONNECT", "BLUETOOTH_SCAN", "ACCESS_COARSE_LOCATION", "ACCESS_FINE_LOCATION", "POST_NOTIFICATIONS"):
        shell("pm", "grant", pkg, "android.permission." + permission)
    shell("am", "force-stop", pkg)
    shell("input", "keyevent", "KEYCODE_WAKEUP")
    shell("wm", "dismiss-keyguard")
    launch()
    assert ui(description="Home tab").wait(timeout=8)
    previous = set(sql("SELECT id FROM field_run WHERE sources='Bluetooth Classic'").splitlines())
    target = {"text": "Bluetooth Classic"}
    if not ui(**target).wait(timeout=2):
        ui(scrollable=True).scroll.to(**target)
    ui(**target).click(timeout=8)
    assert ui(text="Bluetooth Classic survey").wait(timeout=6)
    assert ui(textContains="other Bluetooth connections are idle").exists
    ui(textMatches="(?i)PAN idle · discover").click(timeout=6)
    def new_sessions():
        return set(sql("SELECT id FROM field_run WHERE sources='Bluetooth Classic'").splitlines()) - previous
    wait_for(new_sessions, 8)
    sessions = new_sessions()
    assert len(sessions) == 1
    sid = sessions.pop()
    events = " FROM observation WHERE sid='" + sid + "'"
    session = " FROM field_run WHERE id='" + sid + "'"
    ui(description="Inventory tab").click(timeout=6)
    wait_for(lambda: bool(sql("SELECT ended" + session)), 40)
    results = [json.loads(s) for s in sql("SELECT row" + events).splitlines()]
    local = [r for r in results if r["class"] == "local_event"]
    discovery = [r for r in results if r["class"] == "classic_response"]
    assert any(r["name"] == "Local adapter state" and r["addr"] == "adapter"
               and "discoverable" in r["detail"] and r["src"] == "Phone Bluetooth"
               for r in local)
    assert all("rssi" not in r and r["session"] == sid for r in local)
    state, measured = sql("SELECT state,measured" + session).split("|")
    assert int(measured) == len(discovery)
    assert state == ("complete" if discovery else "insufficient")
    assert sql("SELECT count(*) FROM field_run WHERE ended IS NULL") == "0"
    shell("am", "force-stop", pkg)
    launch()
    assert ui(description="Home tab").wait(timeout=8)
    ui(text="Open last result").click(timeout=8)
    assert ui(textContains="Bluetooth Classic").wait(timeout=8)
    assert sql("SELECT count(*)" + events) == str(len(results))
    print(f"Classic inquiry sealed {state} with {len(discovery)} measured responses and {len(local)} separate local adapter events; reopened after process restart.")


if __name__ == "__main__":
    run()
