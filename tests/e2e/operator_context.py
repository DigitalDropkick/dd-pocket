"""Exercise Home cycle and operator notes through Android UI on a disposable API 33 emulator."""
import json
from pathlib import Path
import re
import sys
import tempfile
import time
import uuid

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from live_radar_emulator import adb, enable_live_ui, launch, pkg, shell, sql
from root_cycle_retry import preferences

FIXTURE = Path(__file__).resolve().parents[1] / "fixtures" / "operator-context.json"


def run(apk):
    assert pkg.endswith(".debug") and shell("getprop", "ro.kernel.qemu") == "1"
    assert shell("getprop", "ro.build.version.sdk") == "33"
    assert "Success" in adb("install", "-r", str(Path(apk).resolve()))
    assert shell("pm", "clear", pkg) == "Success"
    for permission in ("ACCESS_COARSE_LOCATION", "ACCESS_FINE_LOCATION", "BLUETOOTH_SCAN",
                       "BLUETOOTH_CONNECT", "POST_NOTIFICATIONS"):
        shell("pm", "grant", pkg, "android.permission." + permission)
    shell("input", "keyevent", "KEYCODE_WAKEUP")
    shell("wm", "dismiss-keyguard")
    launch()
    ui = enable_live_ui()
    assert ui(description="Home tab").wait(timeout=12)

    def control(**selector):
        item = ui(**selector)
        if not item.wait(timeout=.5):
            scroll = ui(scrollable=True, className="android.widget.ScrollView")
            if scroll.exists:
                scroll.scroll.to(**selector)
        assert item.wait(timeout=5), (selector, ui.app_current())
        return item

    def tap(label):
        control(textMatches="(?i)^" + re.escape(label) + "$").click(timeout=8)

    def save_annotation(name):
        field = control(description="Equipment or experiment name")
        field.set_text(name)
        assert field.get_text() == name
        # On shorter screens the keyboard covers the dialog's action row.
        if "mInputShown=true" in shell("dumpsys", "input_method"):
            ui.press("back")
        save = ui(resourceId="android:id/button1", textMatches="(?i)^Save annotation$")
        assert save.wait(timeout=8), "Missing Save in the annotation dialog after text entry"
        save.click(timeout=8)
        wait_text("Annotation saved")

    def wait_text(prefix):
        assert ui(textStartsWith=prefix).wait(timeout=12), (prefix, ui.app_current())

    def read_notes():
        return json.loads(shell("run-as", pkg, "cat", "files/operator-context-v1.json"))["entries"]

    def picker(name):
        tap("Import context")
        assert ui(packageName="com.android.documentsui").wait(timeout=8)
        target = {"resourceId":"android:id/title", "text":name + ".json"}
        if not ui(**target).wait(timeout=3):
            ui(descriptionMatches="(?i)search").click(timeout=8)
            ui(resourceId="com.android.documentsui:id/search_src_text").set_text(name)
            shell("input", "keyevent", "KEYCODE_ENTER")
        file_row = ui(**target)
        file_row.click(timeout=12)
        # The picker can rebind its file list after navigation. Do not ask Pocket
        # to confirm an import until the picker has actually returned the file.
        provider = ui(packageName="com.android.documentsui")
        if not provider.wait_gone(timeout=12):
            assert file_row.exists, ("Selected fixture no longer visible", ui.app_current())
            file_row.click(timeout=5)
            assert provider.wait_gone(timeout=12), ("File picker did not return", ui.app_current())

    # An ordinary operator setting up a cycle must not silently start a temporary Live scanner.
    tap("Start collection cycle")
    wait_text("No coverage cycle running")
    assert ui.app_current()["activity"].endswith("CommandActivity")
    tap("Select all interfaces")
    wait_text("All-interface preset applied. USB LoRa unavailable")
    for label in ("Include Bluetooth Classic inquiry", "Record receiver GPS",
                  "Include guarded root Wi-Fi beacons each cycle"):
        assert control(text=label).info["checked"], label
    tap("Cancel")
    assert sql("SELECT count(*) FROM field_run") == "0"

    bundle = json.loads(FIXTURE.read_text())
    candidate = next(n for n in bundle["entries"] if n["kind"] == "candidate")
    sql("INSERT INTO asset(id,name) VALUES('" + candidate["asset_id"] + "','Test lab radio')")
    tap("Operator context")
    tap("Add annotation")
    save_annotation("Lab beacon")
    original = read_notes()
    assert len(original) == 1 and original[0]["precision"] == "event"
    assert original[0]["state"] == "present" and original[0]["provenance"] == "owner-reported"

    with tempfile.TemporaryDirectory() as root:
        name = "ctx-" + uuid.uuid4().hex[:10]

        def deliver(doc, base):
            path = Path(root) / (base + ".json")
            path.write_text(json.dumps(doc))
            folder = "/sdcard/Download/DD-Pocket-Context"
            shell("mkdir", "-p", folder)
            remote = folder + "/" + path.name
            adb("push", path, remote)
            shell("am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE",
                  "-d", "file://" + remote)

        deliver(bundle, name)
        picker(name)
        wait_text("Import preview · 2 new · 0 already saved")
        assert read_notes() == original
        tap("Cancel import")
        assert read_notes() == original
        picker(name)
        wait_text("Import preview · 2 new · 0 already saved")
        tap("Import reviewed entries")
        wait_text("2 new context entries saved")
        committed = read_notes()
        assert len(committed) == 3
        assert sql("SELECT count(*) FROM asset_identity") == "0"
        assert sql("SELECT count(*) FROM observation") == "0"
        picker(name)
        wait_text("Import preview · 0 new · 2 already saved")
        tap("Import reviewed entries")
        wait_text("0 new context entries saved")
        assert read_notes() == committed
        conflict = json.loads(FIXTURE.read_text())
        conflict["entries"][0]["note"] = "Contradictory revision to an existing ID"
        conflict_name = name + "-conflict"
        deliver(conflict, conflict_name)
        picker(conflict_name)
        wait_text("Could not complete this action")
        assert read_notes() == committed

    shell("am", "force-stop", pkg)
    launch()
    tap("Operator context")
    tap("Show candidate associations")
    control(textContains=candidate["address"]).click()
    assert ui(textContains="Referenced registry equipment · Test lab radio").wait(timeout=8)
    assert ui(textContains="Owner-nominated hypothesis").exists
    tap("Close")
    assert read_notes() == committed

    # Bounded start from context; store and reopen the exact configuration and same session.
    # The handset radio profile and guard are exercised separately by root_cycle_retry.py.
    tap("Start collection cycle")
    control(description="Cycle interval").click()
    tap("15 minutes")
    tap("Select all interfaces")
    for label in ("Include guarded root Wi-Fi beacons each cycle", "Record receiver GPS"):
        control(text=label).click()
    tap("Start cycle")
    wait_text("Manage collection cycle")
    current = preferences()
    assert current["cycle"] == "15" and current["roundMinutes"] == "15"
    assert current["classic"] == "true" and current["roundRadio"] == current["root"] == "false"
    assert current["wantCycleUsb"] == "true" and current["roundGps"] == "false" and "unavailable" in current["usbNote"]
    run_id = current["id"]
    shell("input", "keyevent", "KEYCODE_BACK")
    tap("Manage collection cycle")
    assert preferences()["id"] == run_id
    wait_text("USB LoRa unavailable at setup")
    tap("Cycle evidence")
    tap("Current or last cycle")
    assert ui(textContains="USB LoRa unavailable at setup").wait(timeout=8)
    tap("Close")
    tap("Stop and save")
    wait_text("Start collection cycle")
    ended = preferences()
    assert not ended.get("id") and ended["lastRun"] == run_id and ended["outcome"].startswith("Stopped")
    assert "partial coverage" in ended["outcome"] and read_notes() == committed
    tap("Start collection cycle")
    assert control(description="LoRa receiver").child(textContains="no USB receiver").exists
    tap("Review last cycle")
    tap("Current or last cycle")
    assert ui(textContains="USB LoRa unavailable at setup").wait(timeout=8)
    tap("Operator context")
    wait_text("Context overlapping this collection interval")
    tap("Add annotation")
    save_annotation("Lab cycle marker")
    marker = next(n for n in read_notes() if n["subject"] == "Lab cycle marker")
    assert marker["precision"] == "interval" and marker["from_ms"] == int(ended["wallStart"])
    assert marker["to_ms"] == int(ended["wallEnd"]) + 1
    owned = (" JOIN receipt r ON r.name='coverage-owner/" + run_id + "/'||f.id ")
    query = "SELECT f.sources FROM field_run f" + owned + "WHERE f.ended IS NOT NULL ORDER BY f.sources"
    deadline = time.monotonic() + 8
    while time.monotonic() < deadline and sql(query).splitlines() != ["Android Wi-Fi", "Bluetooth LE"]:
        time.sleep(.2)
    assert sql(query).splitlines() == ["Android Wi-Fi", "Bluetooth LE"]
    print("PASS · settings-only Home shortcut, all-interface selection, 15-minute foreground cycle,"
          " same-run stop/save, USB unavailability, owner notes, SAF preview/cancel/duplicate/conflict,"
          " exact asset reference and cold readback on API 33.", flush=True)


if __name__ == "__main__":
    run(sys.argv[1])
