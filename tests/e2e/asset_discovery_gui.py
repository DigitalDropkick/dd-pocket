"""Exercise a synthetic inventory through SAF, registry, site, export and undo on a disposable AVD."""

import json
import re
import sys
import time
import uuid
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from asset_registry_emulator import choose_file, conflict_fixture, saved_document, wait_for
from live_radar_emulator import adb, enable_live_ui, launch, pkg, shell, sql


def run(apk):
    assert (
        pkg.endswith(".debug")
        and shell("getprop", "ro.kernel.qemu") == "1"
        and shell("getprop", "ro.build.version.sdk") == "33"
    )
    ui = enable_live_ui()
    assert "Success" in adb("install", "-r", apk)
    assert shell("pm", "clear", pkg) == "Success"
    shell("input", "keyevent", "KEYCODE_WAKEUP")
    shell("wm", "dismiss-keyguard")
    launch()

    def tap(text):
        sel = {"textMatches": "(?i)" + re.escape(text)}
        if not ui(**sel).wait(timeout=1.5):
            if ui(scrollable=True).wait(timeout=4):
                ui(scrollable=True).scroll.to(**sel)
        ui(**sel).click(timeout=7)

    def open_coverage():
        assert ui(description="Home tab").wait(timeout=10)
        ui(description="Home tab").click()
        tap("Asset coverage")
        assert ui(text="Review inventory file").wait(timeout=8)

    def back():
        shell("input", "keyevent", "KEYCODE_BACK")

    key = str(uuid.uuid4())
    asset = "Test keyboard"
    addr = "02:11:22:33:44:50"
    ctrl = "02:11:22:33:44:60"
    member = lambda role, a: dict(
        protocol=role,
        address=a,
        confidence="verified",
        hostname="",
        evidence=dict(confirmed_at=1770000000000, note="Owned synthetic bench record"),
    )
    data = dict(
        schema="dd-pocket-asset-inventory-v1",
        run_id="synthetic-1",
        collected_at="2026-02-02T10:00:00Z",
        sources=[dict(host="bench", state="unavailable", reason="offline")],
        conflicts=[
            dict(
                asset_id=key,
                role="ble",
                address=addr,
                reason="Synthetic wrong-asset assignment",
            )
        ],
        candidates=[],
        site_visits={
            "Archived bench": {"ble|" + addr: 2},
            "Other Bluetooth survey": {"ble|02:11:22:33:44:74": 1},
            "Wi-Fi only survey": {"wifi|" + addr: 1},
        },
        assets=[
            dict(
                id=key,
                name=asset,
                identities=[member("ble", addr), member("bt_controller", ctrl)],
            )
        ],
    )
    fname = "inventory-bench-" + str(time.time_ns()) + ".json"
    conflict_fixture(fname, data)
    open_coverage()
    tap("Review inventory file")
    choose_file(fname)
    assert ui(textContains=ctrl).wait(timeout=8)
    search = ui(description="Filter by device, interface or address")
    # set_text can return before the list publishes its new accessibility tree.
    # Require both the desired row and removal of the other assignment.
    for target, excluded in ((addr, ctrl), (ctrl, addr)):
        search.set_text(target)
        assert search.get_text() == target
        row = ui(className="android.widget.CheckedTextView", textContains=target)
        other = ui(className="android.widget.CheckedTextView", textContains=excluded)
        assert other.wait_gone(timeout=5), "A filtered assignment remained visible"
        assert row.wait(timeout=5) and not other.exists, "Filter did not isolate the selected assignment"
        row.click(timeout=5)
    search.clear_text()
    if ui.info.get("currentPackageName") == pkg and "mInputShown=true" in shell("dumpsys", "input_method"):
        back()
    tap("Review selection")
    assert ui(textContains="2 selected assignments").wait(timeout=5)
    tap("Save reviewed")
    count = lambda: sql(
        "SELECT count(*) FROM asset_identity WHERE asset_id='" + key + "'"
    )
    wait_for(lambda: count() == "2")
    tap(asset + " · 2 identities")
    assert ui(textContains="Owned synthetic bench record").wait(timeout=5)
    tap("Done")
    tap("Review inventory file")
    choose_file(fname)
    assert ui(textContains="2 already saved").wait(timeout=7)
    assert not ui(className="android.widget.CheckedTextView").exists
    tap("Cancel")
    tap("Evidence and conflicts")
    assert ui(textContains="offline").wait(timeout=5)
    ui(textContains="Synthetic wrong-asset assignment").click(timeout=7)
    tap("Retire assignment")
    wait_for(lambda: count() == "1")
    tap("Undo last import")
    tap("Undo change")
    wait_for(lambda: count() == "2")
    shell("am", "force-stop", pkg)
    launch()
    open_coverage()
    assert ui(textContains="1 registered assets").wait(timeout=8)
    # Older code retained the source receipt without a compact dispute index.
    sql("DELETE FROM receipt WHERE name GLOB 'inventory-dispute/*' OR name='inventory-disputes-index'")
    shell("am", "force-stop", pkg)
    launch()
    open_coverage()
    wait_for(lambda: sql("SELECT count(*) FROM receipt WHERE name GLOB 'inventory-dispute/*'") == "1")
    # A real debug database and the shared environment projection, synthetic receipts only.
    assert sql("SELECT count(*) FROM site_reference WHERE origin='canonical' AND site='car'") == "1"
    tap("Choose site")
    ui(text="Car").click(timeout=7)
    now = int(shell("date", "+%s%3N"))
    for n, cat in [(addr, "advertisement"), ("02:11:22:33:44:51", "platform_cache")]:
        source = "Bluetooth LE" if cat == "advertisement" else "Android Wi-Fi"
        row = dict(
            src=source,
            addr=n,
            key=uuid.uuid4().hex,
            at=now,
            samples=1,
            rssi=-50,
            **{"class": cat},
        )
        vals = [
            source,
            row["key"],
            source + "|" + n + "||0",
            now,
            json.dumps(row),
            cat,
            -50,
            n,
        ]
        sql(
            "INSERT INTO observation(src,k,identity,t,row,category,signal,radio_addr) VALUES("
            + ",".join("'" + str(v).replace("'", "''") + "'" for v in vals)
            + ")"
        )
    time.sleep(2)
    tap("Compare current signals with this place")
    assert ui(textContains="1 without comparable site history").wait(timeout=6)
    assert ui(textContains="0 new to saved visits").exists
    tap("Close")
    tap(asset + " · 2 identities")
    assert ui(textContains="1 RSSI values").wait(timeout=6)
    assert ui(textContains="-50.0 to -50.0 dBm").exists
    tap("Done")
    for history, expected in [
        ("Other Bluetooth survey", "1 new to saved visits"),
        ("Wi-Fi only survey", "1 without comparable site history"),
    ]:
        tap("Choose imported survey history for this site")
        tap(history)
        tap("Compare current signals with this place")
        assert ui(textContains=expected).wait(timeout=6)
        tap("Close")
    tap("Choose imported survey history for this site")
    tap("Archived bench")
    tap("Compare current signals with this place")
    assert ui(textContains="1 previously seen").wait(timeout=6)
    tap("Close")
    tap("Choose imported survey history for this site")
    tap("Use matching site name")
    tap("Save current visit")
    tap("Save visit")
    wait_for(
        lambda: (
            sql("SELECT count(*) FROM receipt WHERE name LIKE 'inventory-visit/%'")
            == "1"
        )
    )
    s = json.loads(sql("SELECT row FROM receipt WHERE name LIKE 'inventory-visit/%'"))
    assert (
        list(s["identities"]) == ["ble|" + addr]
        and s["identities"]["ble|" + addr]["visits"] == 1
    )
    tap("Compare current signals with this place")
    assert ui(textContains="1 previously seen").wait(timeout=6)
    tap("Close")
    tap("Site sightings")
    assert ui(textContains=addr).wait(timeout=7)
    tap("Done")
    assert ui(text="Site sightings").wait(timeout=5)
    ui(textMatches=".*Back").click(timeout=6)
    assert ui(description="Home tab").wait(timeout=8)
    tap("Known equipment")
    assert ui(text="Known equipment").wait(timeout=6)
    tap("Export registry JSON")
    new_file = ui(className="android.widget.EditText").get_text()
    assert re.fullmatch(r"dd-pocket-registry-\d+\.json", new_file)
    ui(textMatches="(?i)save").click(timeout=8)
    # Files remembers the last SAF directory, including a subfolder. Verify the
    # exact generated name and the contents at the destination the system used.
    path = saved_document(new_file)
    report = json.loads(shell("cat", path))
    assert report["schema"] == "dd-pocket-personal-registry-v3"
    assert {
        i["protocol"]
        for a in report["assets"]
        if a["id"] == key
        for i in a["identities"]
    } == {"ble", "bt_controller"}
    tap("Asset coverage and site sightings")
    tap("Undo last import")
    tap("Undo change")
    wait_for(lambda: count() == "0")
    assert (
        sql("SELECT count(*) FROM observation WHERE radio_addr='" + addr + "'") == "1"
    )
    assert (
        sql("SELECT count(*) FROM receipt WHERE name LIKE 'inventory-visit/%'") == "1"
    )
    back()
    tap("Identify an Easy-Switch slot")
    tap("Create a new asset")
    name_field = ui(description="Owned accessory name")
    assert name_field.wait(timeout=6)
    name_field.set_text("Bench slot test")
    assert name_field.get_text() == "Bench slot test"
    if "mInputShown=true" in shell("dumpsys", "input_method"):
        back()
    assert ui(text="Name your accessory").wait(timeout=6)
    ui(className="android.widget.Button", textMatches="(?i)choose slot").click(timeout=6)
    assert ui(text="Which Easy-Switch slot are you testing?").wait(timeout=8)
    ui(text="2").click(timeout=6)
    assert ui(textContains="Use the existing pairing on slot 2").wait(timeout=8)
    tap("Capture selected slot · 30 s")
    tap("Cancel current window")
    assert ui(textContains="Window interrupted").wait(timeout=5)
    assert sql("SELECT count(*) FROM asset WHERE name='Bench slot test'") == "0"
    print(
        "PASS Easy-Switch selection and cancellation, SAF review, two typed assignments, coverage, cold restart, exact-site visit, cached exclusion, registry export and reversible undo",
        flush=True,
    )


if __name__ == "__main__":
    run(str(Path(sys.argv[1]).resolve()))
