"""Verify Home capture routes and exact locator classifications on a disposable Android 13 device."""

import argparse
import hashlib
import subprocess
from pathlib import Path

from live_radar_emulator import (
    adb,
    enable_live_ui,
    launch,
    pkg,
    serial,
    shell,
    sql,
    tap,
)
from unified_live_emulator import expect_value, hit, point


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument(
        "--previous-apk", type=Path, help="Schema 6, 7 or 9 debug APK signed by the same test certificate"
    )
    parser.add_argument("--screens", type=Path)
    args = parser.parse_args()
    assert (
        shell("getprop", "ro.kernel.qemu") == "1"
        and shell("getprop", "ro.build.version.sdk") == "33"
    )
    if args.previous_apk:
        if "package:" + pkg in shell("pm", "list", "packages", pkg).splitlines():
            assert "Success" in adb("uninstall", pkg)
        assert "Success" in adb("install", args.previous_apk.resolve())
        launch()
        enable_live_ui()
        old_version = sql("pragma user_version")
        assert old_version in ("6", "7", "9"), old_version
        sql("INSERT INTO familiar_identity(protocol,addr) VALUES('ble','02:00:5E:00:53:30')")
        evidence = '{"src":"Bluetooth LE","addr":"02:00:5E:00:53:30","samples":1}'
        sql("INSERT INTO observation(src,k,identity,t,row) VALUES('Bluetooth LE','upgrade',"
            "'Bluetooth LE|02:00:5E:00:53:30||',1,'" + evidence + "')")
        if old_version == "9":
            sql("UPDATE observation SET radio_addr='02:00:5E:00:53:30' WHERE k='upgrade'")
        sql("INSERT INTO field_run VALUES('rc49bench',1,30,'Synthetic receiver','complete',31,13)")
        sql("INSERT INTO site_reference VALUES(992,'Bench','Other reference','local')")
        sql("INSERT INTO site_expectation VALUES(992,'ble','02:00:5E:00:53:42',1,1)")
        archive = "files/ble-surveys/rc49-test.json"
        shell("run-as", pkg, "mkdir", "-p", "files/ble-surveys")
        data = b'{"schema":"dd-pocket-ble-v2","observations":[]}\n'
        subprocess.run(
            ["adb", "-s", serial, "shell", "-T", "run-as", pkg, "tee", archive],
            input=data,
            stdout=subprocess.DEVNULL,
            check=True,
        )
    assert "Success" in adb("install", "-r", args.apk.resolve())
    ui = enable_live_ui()
    for permission in (
        "BLUETOOTH_SCAN",
        "BLUETOOTH_CONNECT",
        "ACCESS_COARSE_LOCATION",
        "ACCESS_FINE_LOCATION",
    ):
        shell("pm", "grant", pkg, "android.permission." + permission)
    shell("input", "keyevent", "KEYCODE_WAKEUP")
    shell("wm", "dismiss-keyguard")
    shell("am", "force-stop", pkg)
    launch()
    assert ui(description="Home tab").wait(timeout=10)
    expect_value("pragma user_version", "13")
    if args.previous_apk:
        expect_value(
            "select relationship||'/'||label from familiar_identity where addr='02:00:5E:00:53:30'",
            "Familiar/",
        )
        expect_value("select measured from field_run where id='rc49bench'", "13")
        expect_value("select observed from site_expectation where ref=992", "1")
        expect_value("select radio_addr||' '||row from observation where k='upgrade'",
                     "02:00:5E:00:53:30 " + evidence)
        expect_value("pragma integrity_check", "ok")
        after = subprocess.check_output(
            ["adb", "-s", serial, "exec-out", "run-as", pkg, "cat", archive]
        )
        assert hashlib.sha256(after).digest() == hashlib.sha256(data).digest()
        print(
            f"PASS schema {old_version} to 13 with retained identity, raw observation, site, survey and archive.",
            flush=True,
        )

    def screenshot(name):
        if args.screens:
            args.screens.mkdir(parents=True, exist_ok=True)
            (args.screens / (name + ".png")).write_bytes(
                subprocess.check_output(["adb", "-s", serial, "exec-out", "screencap", "-p"])
            )

    screenshot("capture-home")
    for button, title in (
        ("Bluetooth LE", "Bluetooth LE survey"),
        ("Managed Wi-Fi", "Android Wi-Fi survey"),
        ("LoRa USB", "New LoRa survey"),
        ("GPS route", "Independent GPS survey"),
        ("BLE + Wi-Fi", "Android observation session"),
        ("BLE report", "Bluetooth"),
        ("Root Wi-Fi preflight", "Advanced Wi-Fi"),
        ("Saved results", "All saved results"),
        ("Export all", "Export all saved results?"),
    ):
        tap(button, scroll=True)
        assert ui(text=title).wait(timeout=8), button
        if button == "Root Wi-Fi preflight":
            assert not ui(text="Start beacon survey").info["enabled"]
        if button == "Export all":
            assert not ui(text="Include original PCAP files").info["checked"]
            screenshot("export")
            ui(textMatches="(?i)cancel").click()
            assert ui(text="Export all saved results?").wait_gone(timeout=4)
            assert ui(text="All saved results").wait(timeout=4)
        shell("input", "keyevent", "KEYCODE_BACK")
        assert ui(description="Home tab").wait(timeout=6), button
    tap("Bluetooth Classic", scroll=True)
    # Android can withhold profile state. The existing PAN guard must refuse an ambiguous start.
    if ui(text="Bluetooth Classic survey").wait(timeout=2):
        tap("Cancel")
    else:
        assert ui(textContains="Classic discovery unavailable").exists
    print(
        "PASS one-tap routes to individual, combined and root capture controls and export.",
        flush=True,
    )

    # Use existing fixture baseline storage. Both rows are isolated from personal equipment.
    sql(
        "INSERT OR IGNORE INTO site_reference(site,name,origin) VALUES('Bench','Locator reference','local'),('Bench','Other reference','local')"
    )
    sql(
        "INSERT OR IGNORE INTO site_expectation SELECT id,'ble','02:00:5E:00:53:42',1,1 FROM site_reference WHERE name='Other reference'"
    )
    tap("Live tab")
    shell("cmd", "wifi", "start-scan")
    wifi = point("Android Wi-Fi").get("content-desc").split(" · ")[2]
    assert ":" in wifi
    hit("Android Wi-Fi", wifi)
    tap("Open signal locator")
    tap("Classify device")
    assert ui(textMatches="(?i)save classification").wait(timeout=5)
    ui(description="Relationship").click()
    ui(text="Family device").click()
    ui(description="Private label (optional)", className="android.widget.EditText").set_text(
        "Bench tablet"
    )
    tap("Save classification")
    assert ui(textContains="Family device · Bench tablet").wait(timeout=5)
    assert ui(text="Signal locator").exists
    tap("Site baseline")
    if ui(text="Choose site baseline").wait(timeout=2):
        tap("Bench / Locator reference", prefix=True)
    elif not ui(textContains="Bench / Locator reference").exists:
        tap("Change site")
        tap("Bench / Locator reference", prefix=True)
    tap("Add to baseline")
    assert ui(textContains="Expected at Bench / Locator reference").wait(timeout=5)
    screenshot("locator")
    tap("Done")
    description = point("Android Wi-Fi", wifi).get("content-desc")
    assert "Bench tablet" in description and "expected here" in description, description
    shell("am", "force-stop", pkg)
    launch()
    assert ui(description="Live tab").wait(timeout=10)
    tap("Live tab")
    shell("cmd", "wifi", "start-scan")
    description = point("Android Wi-Fi", wifi).get("content-desc")
    assert (
        "Bench tablet" in description
        and "Family device" in description
        and "expected here" in description
    )
    hit("Android Wi-Fi", wifi)
    tap("Open signal locator")
    tap("Classify device")
    tap("Clear classification", scroll=True)
    tap("Clear classification")
    assert ui(textContains="Unclassified").wait(timeout=5)
    assert ui(textContains="Expected at Bench / Locator reference").exists
    tap("Site baseline")
    tap("Remove from baseline")
    assert ui(textContains="Outside expectation list").wait(timeout=5)
    expect_value("select count(*) from site_expectation where addr='02:00:5E:00:53:42'", "1")
    expect_value(
        "select count(*) from asset_identity where protocol='wifi' and addr='" + wifi + "'", "0"
    )
    print(
        "PASS exact locator label and site membership, radar readback, cold relaunch and independent undo.",
        flush=True,
    )


if __name__ == "__main__":
    main()
