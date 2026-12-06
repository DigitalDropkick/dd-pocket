"""Inspect an unnamed virtual advertiser through the real Android scan service and Inventory."""
import json
from pathlib import Path
import selectors
import subprocess
import sys
import uuid

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from asset_registry_emulator import wait_for
from live_radar_emulator import enable_live_ui, launch, pkg, shell, sql, tap


def run():
    ui = enable_live_ui()
    assert shell("getprop", "ro.build.version.sdk") == "33" and pkg.endswith(".debug")
    assert sql("SELECT count(*) FROM field_run WHERE ended IS NULL") == "0"
    token = uuid.uuid4().hex[:6].upper()
    addr = "C2:00:5E:" + ":".join(token[k:k+2] for k in (0,2,4))
    label = "Bench " + token
    # Flags, Heart Rate service and two synthetic company data bytes, no name or TX power.
    payload = "02010603030d1805ff4c000102"
    target = "Bluetooth LE|" + addr + "||0"
    field = "SELECT count(*) FROM field_run WHERE ended IS NULL"
    recent = " FROM observation WHERE src='Bluetooth LE' AND radio_addr='" + addr + "'"
    owned = " FROM identity_note WHERE identity='" + target + "'"
    boundary = " FROM proximity WHERE identity='" + target + "' AND metres=15"
    for perm in ("BLUETOOTH_SCAN","BLUETOOTH_CONNECT","ACCESS_FINE_LOCATION","ACCESS_COARSE_LOCATION","POST_NOTIFICATIONS"):
        shell("pm", "grant", pkg, "android.permission." + perm)
    shell("am", "force-stop", pkg)
    shell("input", "keyevent", "KEYCODE_WAKEUP")
    shell("wm", "dismiss-keyguard")
    launch()
    assert ui(description="Home tab").wait(timeout=10)
    program = Path(__file__).resolve().parents[1] / "guided_beacon_emulator.py"
    with subprocess.Popen([sys.executable,str(program),"--emulator-advertisement",payload,addr],
                          stdin=subprocess.PIPE,stdout=subprocess.PIPE,text=True) as radio:
        def emitted(word):
            if word != "ready":
                radio.stdin.write(word + "\n")
                radio.stdin.flush()
            with selectors.DefaultSelector() as pipe:
                pipe.register(radio.stdout, selectors.EVENT_READ)
                assert pipe.select(12) and radio.stdout.readline().strip() == word
        def identity(title):
            # Local labels can replace the row's title without changing its address.
            selector = ui(text=title)
            if not selector.wait(timeout=2):
                ui(scrollable=True).scroll.to(text=title)
            selector.click(timeout=8)
            assert ui(resourceId="android:id/button1", textMatches="(?i)done").wait(timeout=6)
            assert ui(text=addr).exists
        def detail_action(title):
            selector = {"textMatches":"(?i)" + title}
            if not ui(**selector).wait(timeout=2):
                ui(scrollable=True).scroll.to(**selector)
            ui(**selector).click(timeout=6)
        try:
            emitted("ready")
            emitted("on")
            tap("Bluetooth LE", scroll=True)
            assert ui(text="Bluetooth LE survey").wait(timeout=6)
            ui(description="Duration").click()
            ui(text="5 minutes").click()
            ui(textMatches="(?i)start collection").click()
            wait_for(lambda: int(sql("SELECT count(*)"+recent)) >= 8)
            raw = json.loads(sql("SELECT row"+recent+" ORDER BY t DESC LIMIT 1"))
            metadata = raw["metadata"]
            assert raw["addr"] == addr and raw["name"] == "BLE advertisement"
            assert raw["rssi"] == metadata["platform_rssi"] and metadata["connectable"] is False
            # A controller may zero-pad an advertisement to its transport buffer size.
            data = bytes.fromhex(metadata["raw_hex"])
            expected = bytes.fromhex(payload)
            assert data[:len(expected)] == expected and not any(data[len(expected):])
            assert [(c["id"],c["company"]) for c in metadata["companies"]] == [(76,"Apple, Inc.")]
            assert [s["signature"] for s in metadata["services"]] == ["Heart Rate"]
            assert "advertised_tx_dbm" not in metadata and "observer_gps" not in raw
            assert sql("SELECT count(*) FROM asset_identity WHERE addr='"+addr+"'") == "0"
            tap("Inventory tab")
            assert ui(text="Search measurements and identity evidence").wait(timeout=8)
            detail_action("All sources")
            ui(text="Bluetooth LE").click(timeout=6)
            detail_action("Target perimeter.*")
            ui(text="15 m").click(timeout=6)
            assert ui(textContains="Target perimeter · 15 m").wait(timeout=6)
            detail_action("Search inventory")
            ui(className="android.widget.EditText").set_text(addr)
            ui(resourceId="android:id/button1").click()
            assert ui(text=addr).wait(timeout=8)
            identity("BLE advertisement")
            detail_action("Calibrate boundary")
            assert sql("SELECT count(*)"+boundary) == "0"
            detail_action("Label identity")
            ui(className="android.widget.EditText").set_text(label)
            ui(resourceId="android:id/button1").click()
            wait_for(lambda: sql("SELECT label"+owned) == label)
            if ui(resourceId="android:id/button1", textMatches="(?i)done").exists:
                ui(resourceId="android:id/button1").click()
            identity(label)
            detail_action("Calibrate boundary")
            assert ui(text="Save 15 m calibration?").wait(timeout=6)
            ui(textMatches="(?i)save measured boundary").click()
            wait_for(lambda: sql("SELECT count(*)"+boundary) == "1")
            dbm, spread, n = sql("SELECT rssi,spread,n"+boundary).split("|")
            assert float(dbm) == raw["rssi"] and float(spread) >= 0 and int(n) >= 5
            assert sql("SELECT count(*) FROM asset_identity WHERE addr='"+addr+"'") == "0"
            detail_action("Technical evidence")
            assert ui(text="Observation evidence").wait(timeout=6)
            assert ui(textContains="Heart Rate").exists and ui(textContains="Apple, Inc.").exists
            ui(resourceId="android:id/button1").click()
        finally:
            if radio.poll() is None:
                radio.stdin.write("exit\n")
                radio.stdin.flush()
                radio.wait(timeout=10)
            if sql(field) != "0":
                # The recorder persists independently of this screen.
                shell("am","start","-a","android.intent.action.MAIN","-c","android.intent.category.LAUNCHER",
                      "-n",pkg+"/com.digitaldropkick.pocket.DashboardActivity")
                if not ui(text="Portable environmental monitoring").wait(timeout=3):
                    for _ in range(5):
                        if ui(description="Home tab").exists: break
                        ui.press("back")
                    tap("Home tab")
                tap("Stop and save",scroll=True)
                assert ui(text="Stop and save these recordings?").wait(timeout=6)
                ui(resourceId="android:id/button1").click()
                wait_for(lambda: sql(field) == "0")
    assert int(sql("SELECT count(*)"+recent)) >= 8
    print("Unnamed nonconnectable advertisements, local company and service clues, raw bytes, RSSI and operator labeling checked. Synthetic 15 m boundary saved only after explicit labeling; physical range untested.")


if __name__ == "__main__":
    run()
