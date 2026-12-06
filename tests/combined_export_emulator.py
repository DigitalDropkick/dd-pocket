"""Exercise Home's full ZIP via Termux's real service and DocumentsProvider on a disposable emulator.

Only the synthetic backend replies are replayed. The installed backend on the host produces the
catalog, actual metadata/original ZIPs and their hashes. The Android export path runs unmodified.
"""

import argparse
import hashlib
import json
import shlex
import struct
import subprocess
import zipfile
from io import BytesIO
from pathlib import Path

from live_radar_emulator import adb, enable_live_ui, launch, pkg, serial, shell, sql
from saved_results import SavedResults


def stage():
    fixture = SavedResults()
    fixture.setUp()
    try:
        fixture.survey(1, "quiet-fixture")
        captures = fixture.home / "fieldcaptures"
        captures.mkdir()
        original = struct.pack("<IHHIIII", 0xA1B2C3D4, 2, 4, 0, 0, 65535, 127)
        (captures / "bench.pcap").write_bytes(original)
        home = "files/home"
        shell(
            "run-as",
            "com.termux",
            "mkdir",
            "-p",
            "files/usr/bin",
            home + "/.termux",
            home + "/DD-Pocket-Reports",
        )

        def put(path, data):
            subprocess.run(
                ["adb", "-s", serial, "shell", "-T", "run-as", "com.termux", "tee", path],
                input=data,
                stdout=subprocess.DEVNULL,
                check=True,
            )

        lines = ["#!/system/bin/sh", 'case "$*" in']
        for args in (("catalog",), ("bundle", "all", "metadata"), ("bundle", "all", "originals")):
            receipt = fixture.request(*args)
            name = receipt["file"]
            put(home + "/DD-Pocket-Reports/" + name, (fixture.published / name).read_bytes())
            command = " ".join(("results", fixture.fingerprint, *args))
            lines.append(shlex.quote(command) + ") echo " + shlex.quote(json.dumps(receipt)) + ";;")
        lines.extend(["*) exit 2;;", "esac", ""])
        put("files/usr/bin/dd-pocket-backend", "\n".join(lines).encode())
        shell("run-as", "com.termux", "chmod", "700", "files/usr/bin/dd-pocket-backend")
        put(home + "/.termux/termux.properties", b"allow-external-apps = true\n")
        journal = "lora-" + "a" * 32 + ".jsonl"
        put(home + "/DD-Pocket-Reports/" + journal, b'{"source":"synthetic receiver"}\n')
        return original, journal
    finally:
        fixture.doCleanups()


def checksums(z):
    verified = []
    for line in z.read("SHA256SUMS").decode().splitlines():
        digest, path = line.split("  ", 1)
        assert hashlib.sha256(z.read(path)).hexdigest() == digest, path
        verified.append(path)
    assert sorted(verified + ["SHA256SUMS"]) == sorted(z.namelist())


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("termux_apk", type=Path)
    parser.add_argument("--screens", type=Path)
    args = parser.parse_args()
    assert (
        shell("getprop", "ro.kernel.qemu") == "1"
        and shell("getprop", "ro.build.version.sdk") == "33"
    )
    assert "Success" in adb("install", "-r", args.apk.resolve())
    assert "Success" in adb("install", "-r", args.termux_apk.resolve())
    # Replacing executable/policy is permitted only in this dedicated, previously empty test install.
    state = shell(
        "run-as",
        "com.termux",
        "sh",
        "-c",
        "if test -f files/home/.ddp-replay-emulator; then echo fixture; "
        "elif test ! -e files/usr/bin/dd-pocket-backend && test ! -e files/home/.termux/termux.properties; then echo fresh; fi",
    )
    assert state in ("fresh", "fixture"), "Use a dedicated Termux fixture on the emulator"
    original, journal = stage()
    shell("run-as", "com.termux", "touch", "files/home/.ddp-replay-emulator")
    shell("am", "force-stop", "com.termux")
    shell("pm", "grant", pkg, "com.termux.permission.RUN_COMMAND")
    ui = enable_live_ui()
    if ui.app_current()["package"] == "com.android.documentsui":
        shell("input", "keyevent", "KEYCODE_BACK")
    shell("am", "force-stop", pkg)
    shell("input", "keyevent", "KEYCODE_WAKEUP")
    shell("wm", "dismiss-keyguard")
    launch()
    ui(text="Saved results").click(timeout=8)
    if ui(text="Connect saved Termux results").wait(timeout=3):
        ui(text="Connect saved Termux results").click()
        use = ui(textMatches="(?i)use this folder")
        if not use.wait(timeout=3) or not use.info["enabled"]:
            drawer = ui(descriptionMatches="(?i)show roots|open navigation drawer")
            if drawer.exists:
                drawer.click()
            ui(text="Termux").click(timeout=6)
            ui(text="DD-Pocket-Reports").click(timeout=6)
        use.click()
        ui(textMatches="(?i)allow").click(timeout=5)
    assert ui(textContains="Saved Termux results refreshed").wait(timeout=15)
    sql(
        "INSERT OR REPLACE INTO familiar_identity VALUES('ble','02:00:5E:00:53:21','Family device','Bench light')"
    )
    sql(
        "INSERT OR IGNORE INTO site_reference(site,name,origin) VALUES('Export fixture','Desk','local')"
    )
    sql(
        "INSERT OR IGNORE INTO site_expectation SELECT id,'ble','02:00:5E:00:53:21',1,1 FROM site_reference WHERE site='Export fixture'"
    )
    archived = "1700000000000-eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee.json"
    report = b'{"schema":"dd-pocket-ble-v2","observations":[]}\n'
    shell("run-as", pkg, "mkdir", "-p", "files/ble-surveys")
    subprocess.run(
        ["adb", "-s", serial, "shell", "-T", "run-as", pkg, "tee", "files/ble-surveys/" + archived],
        input=report,
        stdout=subprocess.DEVNULL,
        check=True,
    )
    edit = '[{"id":"ble|02:00:5E:00:53:21","before":false,"after":true}]'
    sql("INSERT INTO site_edit(ref,t,body) SELECT id,4,'" + edit
        + "' FROM site_reference WHERE site='Export fixture'")
    shell("input", "keyevent", "KEYCODE_BACK")
    for raw in (False, True):
        action = ui(text="Export all")
        if not action.wait(timeout=1):
            ui(scrollable=True).scroll.to(text="Export all")
        action.click(timeout=8)
        backend = ui(text="Include Termux results")
        assert backend.wait(timeout=8) and backend.info["checked"]
        toggle = ui(text="Include original PCAP files")
        assert toggle.info["enabled"] and not toggle.info["checked"]
        labels = ui(text="Include private device and site labels")
        assert not labels.info["checked"]
        if raw:
            toggle.click()
            labels.click()
        if args.screens and not raw:
            args.screens.mkdir(exist_ok=True, parents=True)
            (args.screens / "export.png").write_bytes(
                subprocess.check_output(["adb", "-s", serial, "exec-out", "screencap", "-p"])
            )
        ui(textMatches="(?i)create zip").click()
        save = ui(textMatches="(?i)save")
        assert save.wait(timeout=18)
        # Keep both test archives in Downloads even if the picker remembers the Termux tree.
        drawer = ui(descriptionMatches="(?i)show roots|open navigation drawer")
        if (
            not ui(resourceId="com.android.documentsui:id/breadcrumb_text", text="Downloads").exists
            and drawer.exists
        ):
            drawer.click()
            ui(textMatches="(?i)downloads").click(timeout=5)
        save.click()
        assert ui(textContains="Local export verified with SHA-256").wait(timeout=15)
        path = shell("sh", "-c", "ls -t /sdcard/Download/DD-Pocket-results-*.zip | head -1")
        assert path.startswith("/sdcard/Download/DD-Pocket-results-")
        archive = subprocess.check_output(["adb", "-s", serial, "exec-out", "cat", path])
        with zipfile.ZipFile(BytesIO(archive)) as outer:
            checksums(outer)
            manifest = json.loads(outer.read("manifest.json"))
            assert manifest["termux_results_included"] and manifest["linked_lora_journals"] >= 1
            assert manifest["private_device_and_site_labels_included"] is raw
            assert ("android/familiar_identity.jsonl" in outer.namelist()) is raw
            assert ("android/site_expectation.jsonl" in outer.namelist()) is raw
            if raw:
                family = [
                    json.loads(line)
                    for line in outer.read("android/familiar_identity.jsonl").splitlines()
                ]
                assert any(
                    m["label"] == "Bench light" and m["relationship"] == "Family device"
                    for m in family
                )
                assert b"02:00:5E:00:53:21" in outer.read("android/site_expectation.jsonl")
                edits = [json.loads(row)["body"] for row in outer.read("android/site_edit.jsonl").splitlines()]
                assert json.loads(edit) in edits
            assert ("android/site_edit.jsonl" in outer.namelist()) is raw
            assert ("android/site_survey.jsonl" in outer.namelist()) is raw
            assert "android/snapshot_member.jsonl" in outer.namelist()
            assert outer.read("reports/ble-surveys/" + archived) == report
            assert {
                "linked/" + journal,
                "android/observation.jsonl",
                "android/session_event.jsonl",
            } <= set(outer.namelist())
            with zipfile.ZipFile(BytesIO(outer.read("termux/results.zip"))) as inner:
                checksums(inner)
                selected = json.loads(inner.read("manifest.json"))
                assert selected["includes_original_pcaps"] is raw
                assert any(n.endswith("/recovery.json") for n in inner.namelist())
                pcaps = [n for n in inner.namelist() if n.endswith("/original.pcap")]
                assert len(pcaps) == int(raw)
                if raw:
                    assert inner.read(pcaps[0]) == original
        shell("input", "keyevent", "KEYCODE_BACK")
    print(
        "PASS combined local export, optional original PCAP, linked LoRa journal and both checksum manifests."
    )


if __name__ == "__main__":
    main()
