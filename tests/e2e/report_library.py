"""Import and inspect two local historical BLE formats through the Android document picker."""
import json
from pathlib import Path
import subprocess
import sys
import uuid

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from asset_registry_emulator import choose_file, local_document, wait_for
from live_radar_emulator import enable_live_ui, launch, pkg, serial, shell, sql


def run():
    ui = enable_live_ui()
    assert shell("getprop", "ro.build.version.sdk") == "33" and pkg.endswith(".debug")
    assert sql("SELECT count(*) FROM field_run WHERE ended IS NULL") == "0"
    token = uuid.uuid4().hex[:8]

    def button(name):
        obj = ui(text=name)
        if not obj.wait(timeout=1):
            ui(scrollable=True).scroll.to(text=name)
        obj.click(timeout=8)

    def archive():
        shell("am", "force-stop", pkg)
        shell("input", "keyevent", "KEYCODE_WAKEUP")
        shell("wm", "dismiss-keyguard")
        launch()
        assert ui(description="Home tab").wait(timeout=10)
        button("BLE report")
        button("Browse or import BLE reports")
        assert ui(text="Import BLE report").wait(timeout=8)

    def import_report(filename):
        archive()
        button("Import BLE report")
        assert ui(descriptionMatches="(?i)show roots|open navigation drawer").wait(timeout=8)
        choose_file(filename)
        assert ui(text="Export JSON").wait(timeout=9)

    for version in (1, 2):
        label = "Archived bench " + token + str(version)
        prefix = "02:" + ":".join(token[i:i+2].upper() for i in range(0, 8, 2))
        addr = f"{prefix}:{version:02X}"
        start, end = "2026-01-02T15:10:00Z", "2026-01-02T15:10:30Z"
        dated = dict(address=addr, name=label, samples=11, rssi_min=-69, rssi_avg=-66.0, rssi_max=-59,
                     first_seen_utc=start, last_seen_utc=end)
        if version == 2:
            dated.update(local_bond_state=10, incomplete_data_samples=0)
        undated = dict(address=prefix + ":FE", name="Intermittent bench", samples=3,
                       rssi_min=-78, rssi_avg=-74.5, rssi_max=-71)
        report = dict(schema="dd-pocket-ble-v" + str(version), outcome="completed", truncated=False,
                      started_utc=start, ended_utc=end, observations=[dated, undated])
        filename = f"ddp-history-{token}-{version}.json"
        local_document(filename, json.dumps(report).encode(), "application/json")
        import_report(filename)
        where = " FROM observation WHERE radio_addr='" + addr + "'"
        wait_for(lambda: sql("SELECT count(*)" + where) == "1")
        evidence = json.loads(sql("SELECT row" + where))
        assert evidence["class"] == "historical_import" and evidence["samples"] == 11
        assert evidence["at"] == 1767366630000 and "fix" not in evidence
        assert evidence["min"] == -69 and evidence["max"] == -59
        assert sql("SELECT count(*) FROM observation WHERE radio_addr='" + undated["address"] + "' AND sid='" + evidence["session"] + "'") == "0"
        receipt = json.loads(sql("SELECT row FROM receipt WHERE name='archive-index/" + evidence["session"] + "'"))
        assert (receipt["addresses"], receipt["samples"], receipt["dated_rows"], receipt["undated_rows"]) == (2, 14, 1, 1)
        ref = evidence["raw_ref"].split("#")[0]
        private = "files/ble-surveys/" + ref
        raw = subprocess.check_output(["adb", "-s", serial, "exec-out", "run-as", pkg, "cat", private])
        assert json.loads(raw) == report
        search = ui(description="Search observations")
        if not search.exists:
            ui(scrollable=True).scroll.to(description="Search observations")
        search.set_text(label)
        assert ui(text="1–1 of 1 records").wait(timeout=5)
        button("Show details")
        assert ui(textContains="RSSI min / mean / max").wait(timeout=5)
        assert ui(textContains=addr).exists
        button("Export JSON")
        target = "ddp-reviewed-" + token + "-" + str(version) + ".json"
        ui(className="android.widget.EditText").set_text(target)
        ui(textMatches="(?i)save").click(timeout=6)
        if not ui(text="Report exported.").wait(timeout=2):
            ui(scrollable=True).scroll.to(text="Report exported.")
        assert ui(text="Report exported.").exists
        path = shell("find", "/sdcard/Download", "-name", target)
        assert path.startswith("/sdcard/Download/") and "\n" not in path
        assert subprocess.check_output(["adb", "-s", serial, "exec-out", "cat", path]) == raw
        import_report(filename)
        assert sql("SELECT count(*)" + where) == "1"
        assert sql("SELECT count(*) FROM receipt WHERE name='archive-index/" + evidence["session"] + "'") == "1"
    print("v1 and v2 archived reports opened, filtered and exported. Dated aggregates, missing times, stable index receipts and exact local export bytes survived cold re-import.")


if __name__ == "__main__":
    run()
