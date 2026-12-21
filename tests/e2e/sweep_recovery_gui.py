"""Only on a disposable API 33 emulator with debug Pocket and Sweep. No radio backend."""
import hashlib
import io
import json
import re
import shlex
import xml.etree.ElementTree as ET
import zipfile

import uiautomator2 as u2

from sweep_gui import COMP, PKG, SERIAL, SWEEP, adb, await_value, shell, sql


def main():
    if (not SERIAL.startswith("emulator-") or shell("getprop", "ro.kernel.qemu") != "1"
            or shell("getprop", "ro.build.version.sdk") != "33"
            or not all(p.endswith(".debug") for p in (PKG, SWEEP))
            or shell("pm", "list", "packages", "com.termux")):
        raise RuntimeError("Requires a disposable Android 13 debug emulator without Termux")
    for permission in ["ACCESS_COARSE_LOCATION", "ACCESS_FINE_LOCATION", "BLUETOOTH_SCAN",
                       "BLUETOOTH_CONNECT", "POST_NOTIFICATIONS"]:
        shell("pm", "grant", PKG, "android.permission." + permission)
    d = u2.connect(SERIAL)
    d.screen_on()
    d.press("menu")
    sid = "a" * 32

    def click(label):
        d(textMatches="(?i)^" + re.escape(label) + "$").click(timeout=16)

    def preferences(name, fields, append=False):
        doc = (ET.fromstring(shell("run-as", PKG, "cat", "shared_prefs/" + name + ".xml"))
               if append else ET.Element("map"))
        assert not set(fields).intersection(n.get("name") for n in doc)
        for key, value in fields.items():
            if isinstance(value, str):
                ET.SubElement(doc, "string", name=key).text = value
            else:
                kind = ("boolean" if isinstance(value, bool) else
                        "int" if key in ("groupSize","repeatCycle") else "long")
                ET.SubElement(doc, kind, name=key, value=str(value).lower())
        adb("shell", "run-as", PKG, "sh", "-c",
            shlex.quote("cat > shared_prefs/" + name + ".xml"), data=ET.tostring(doc))

    def read_round():
        root = ET.fromstring(shell("run-as", PKG, "cat", "shared_prefs/nearby-rounds.xml"))
        return {n.get("name"): n.get("value", n.text) for n in root}

    # Ended pass with a terminal unverified guard. Opening help must not issue
    # any restore, clear the reservation or dispatch another native operation.
    for pkg in (SWEEP, PKG):
        shell("am", "force-stop", pkg)
    shell("run-as", PKG, "mkdir", "-p", "shared_prefs")
    preferences("nearby-rounds", {"nativeId": sid, "sweep": True, "nativeBegan": 2000})
    preferences("advanced-wifi-bridge", {
        "result.session": json.dumps({"id": sid, "state": "recovery_unverified",
            "recovery": {"outcome": "unverified", "driver": "verified",
                         "android_wifi": "verified", "association": "unverified"}})})
    shell("am", "start", "-n", COMP)
    click("Review Wi-Fi recovery")
    assert d(textContains="could not verify association").wait(timeout=8)
    assert read_round()["nativeId"] == sid
    bridge = shell("run-as", PKG, "cat", "shared_prefs/advanced-wifi-bridge.xml")
    assert "restore" not in bridge and "request." not in bridge
    print("PASS terminal recovery review without dispatch")
    prior_pause = None
    # Default grouped repeat, longer selection, oversized whole plan and unchanged one-pass.
    for matching, grouped, request, minutes in (
            (False, True, 0, 20), (False, True, 40, 40),
            (False, False, 20, 60), (True, False, 0, 43)):

        for pkg in (SWEEP, PKG):
            shell("am", "force-stop", pkg)
        shell("run-as", PKG, "mkdir", "-p", "shared_prefs")
        if prior_pause is not None:
            # Simulate a failed interval write, then restart again with the same unacknowledged
            # receipt. The database may already contain the first successful write.
            prior_session, event = prior_pause
            pending = f"pendingCoverage/{prior_session}/{event['at']}-{event['receipt_id']}"
            preferences("rf-runtime", {pending: json.dumps(event)}, append=True)
        options = {"root": True, "gps": False, "usb": False,
                   "repeat": not matching, "plan": "custom" + "-180" * 12}
        if request:
            options["repeatCycle"] = request
        if not matching and not grouped:
            options["groupSize"] = 0
        preferences("sweep-options", options)
        preferences("nearby-rounds", {"nativeId": sid, "nativeOp": "start", "sweep": True,
                    "nativeBegan": 2000, "stopSent": False, "outcome": "Low battery"})
        preferences("advanced-wifi-bridge", {
            "result.session": json.dumps({"id": "b" * 32 if grouped else sid,
                "state": "interrupted" if matching or grouped else "listening",
                "recovery": {"outcome": "verified"}}),
            "result.restore": json.dumps({"restored": True, "recovery": {
                "outcome": "verified", "ended_utc": "1970-01-01T00:00:01Z"}})})
        shell("am", "start", "-n", COMP)
        assert d(text="Start collection").wait(timeout=8)
        assert not d(text="Review Wi-Fi recovery").exists
        click("Start collection")
        assert d(textContains="One 43 min pass" if matching else
                 f"{minutes} min recording cycles").wait(timeout=10)
        if grouped:
            assert d(textContains="groups of up to 3 channels").exists
        click("Start authorized collection")
        assert d(text="Stop and save").wait(timeout=15)
        state = await_value(lambda: read_round() if read_round().get("id") else None)
        assert state["continuous"] == ("false" if matching else "true")
        assert int(state["end"]) - int(state["start"]) == minutes * 60000
        assert int(state["groupSize"]) == (3 if grouped else 0)
        assert state["classic"] == "false" and state["classicMinutes"] == "0"
        if matching:
            assert "nativeId" not in state
        else:
            assert state["nativeId"] == state["priorNative"] == sid
            await_value(lambda: "Wi-Fi paused" in (read_round().get("nativeNote") or ""))
        await_value(lambda: sql("SELECT count(*) FROM field_run WHERE state='collecting' "
                                "AND sources='Bluetooth LE'") == "1")
        recording = sql("SELECT id FROM field_run WHERE state='collecting' AND sources='Bluetooth LE'")
        assert re.fullmatch("[0-9a-f-]{36}", recording)
        if prior_pause is not None:
            await_value(lambda: pending not in shell("run-as", PKG, "cat", "shared_prefs/rf-runtime.xml"))
            count = sql("SELECT count(*) FROM session_event WHERE kind='receipt' "
                        f"AND sid='{prior_session}' AND instr(row,'{event['receipt_id']}')>0")
            assert count == "1", count
        assert sql("SELECT count(*) FROM receipt WHERE name LIKE 'coverage-owner/"
                   + state["id"] + "/" + sid + "'") == "0"
        click("Stop and save")
        await_value(lambda: not read_round().get("id"))
        if not matching:
            assert read_round()["nativeId"] == sid and read_round()["stopSent"] == "false"
        folder = shell("run-as", PKG, "ls", "files/sweeps").splitlines()[-1]
        path = "files/sweeps/" + folder + "/"

        def saved():
            meta = json.loads(shell("run-as", PKG, "cat", path + "session.json"))
            return meta if meta.get("sha256") else None

        meta = await_value(saved, 75)
        assert meta["run"] == state["id"] and meta["status"] == "saved with gaps"
        summary = json.loads(sql("SELECT row FROM session_event WHERE kind='receipt' "
                                 f"AND sid='{recording}' AND instr(row,'capture_summary-')>0"))
        captured = summary["capture"]
        assert captured["session"] == recording and not captured["listener_registered"]
        assert captured["state"] == sql(f"SELECT state FROM field_run WHERE id='{recording}'")
        assert captured["rf_loss"] == "unknown" and captured["version"] == 1
        if prior_pause is None:
            prior_pause = recording, {"receipt_id": "fixture-pause-" + recording, "state": "coverage",
                                      "at": summary["at"] - 1, "elapsed_ms": 5000,
                                      "source": "Bluetooth LE", "detail": "Fixture pause"}
        data = adb("exec-out", "run-as", PKG, "cat", path + "evidence.zip")
        assert hashlib.sha256(data).hexdigest() == meta["sha256"]
        with zipfile.ZipFile(io.BytesIO(data)) as archive:
            assert archive.testzip() is None
            assert not any(sid in n for n in archive.namelist())
            for row in archive.read("SHA256SUMS").decode().splitlines():
                digest, member = row.split("  ", 1)
                assert hashlib.sha256(archive.read(member)).hexdigest() == digest
        print("PASS", folder, minutes, "min", "verified prior recovery" if matching
              else "prior owner preserved")


if __name__ == "__main__":
    main()
