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

    def preferences(name, fields):
        doc = ET.Element("map")
        for key, value in fields.items():
            if isinstance(value, str):
                ET.SubElement(doc, "string", name=key).text = value
            else:
                kind = "boolean" if isinstance(value, bool) else "long"
                ET.SubElement(doc, kind, name=key, value=str(value).lower())
        adb("shell", "run-as", PKG, "sh", "-c",
            shlex.quote("cat > shared_prefs/" + name + ".xml"), data=ET.tostring(doc))

    def read_round():
        root = ET.fromstring(shell("run-as", PKG, "cat", "shared_prefs/nearby-rounds.xml"))
        return {n.get("name"): n.get("value", n.text) for n in root}

    for matching in (False, True):
        for pkg in (SWEEP, PKG):
            shell("am", "force-stop", pkg)
        shell("run-as", PKG, "mkdir", "-p", "shared_prefs")
        preferences("sweep-options", {"root": True, "gps": False, "usb": False,
                    "repeat": not matching, "plan": "custom" + "-180" * 12})
        preferences("nearby-rounds", {"nativeId": sid, "nativeOp": "start", "sweep": True,
                    "nativeBegan": 2000, "stopSent": False, "outcome": "Low battery"})
        preferences("advanced-wifi-bridge", {
            "result.session": json.dumps({"id": sid if matching else "b" * 32,
                "state": "interrupted", "recovery": {"outcome": "verified"}}),
            "result.restore": json.dumps({"restored": True, "recovery": {
                "outcome": "verified", "ended_utc": "1970-01-01T00:00:01Z"}})})
        shell("am", "start", "-n", COMP)
        click("Start collection")
        assert d(textContains="One 43 min pass" if matching else "Repeat every 43 min").wait(timeout=10)
        click("Start authorized collection")
        assert d(text="Stop and save").wait(timeout=15)
        state = await_value(lambda: read_round() if read_round().get("id") else None)
        assert state["continuous"] == ("false" if matching else "true")
        assert int(state["end"]) - int(state["start"]) == 43 * 60000
        if matching:
            assert "nativeId" not in state
        else:
            assert state["nativeId"] == state["priorNative"] == sid
            assert "Wi-Fi paused" in state["nativeNote"]
        await_value(lambda: sql("SELECT count(*) FROM field_run WHERE state='collecting' "
                                "AND sources='Bluetooth LE'") == "1")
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
        data = adb("exec-out", "run-as", PKG, "cat", path + "evidence.zip")
        assert hashlib.sha256(data).hexdigest() == meta["sha256"]
        with zipfile.ZipFile(io.BytesIO(data)) as archive:
            assert archive.testzip() is None
            assert not any(sid in n for n in archive.namelist())
            for row in archive.read("SHA256SUMS").decode().splitlines():
                digest, member = row.split("  ", 1)
                assert hashlib.sha256(archive.read(member)).hexdigest() == digest
        print("PASS", folder, "verified prior recovery" if matching else "prior owner preserved")


if __name__ == "__main__":
    main()
