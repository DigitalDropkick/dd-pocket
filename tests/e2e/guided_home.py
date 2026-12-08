"""Signed-hardware-independent UI test. Pass --full-time for six genuine 600/300-second emulator windows."""
import hashlib
import io
import json
import re
import subprocess
import sys
import time
from pathlib import Path
from xml.etree import ElementTree
from zipfile import ZipFile

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from live_radar_emulator import adb, enable_live_ui, launch, pkg, serial, shell, sql

DURATIONS = [600, 300, 300, 300, 300, 600]


def state():
    root = ElementTree.fromstring(shell("run-as", pkg, "cat", "shared_prefs/guided-home-v1.xml"))
    values = {v.get("name"): v.text for v in root}
    return json.loads(values["trial/" + values["current"]])


def run(apk, full):
    assert pkg.endswith(".debug") and shell("getprop", "ro.kernel.qemu") == "1"
    assert "Success" in adb("install", "-r", str(Path(apk).resolve()))
    assert shell("pm", "clear", pkg) == "Success"
    for perm in ("ACCESS_COARSE_LOCATION", "ACCESS_FINE_LOCATION", "BLUETOOTH_SCAN",
                 "BLUETOOTH_CONNECT", "POST_NOTIFICATIONS"):
        shell("pm", "grant", pkg, "android.permission." + perm)
    shell("svc", "wifi", "enable")
    shell("cmd", "location", "set-location-enabled", "true")
    shell("input", "keyevent", "KEYCODE_WAKEUP")
    shell("wm", "dismiss-keyguard")
    launch()
    ui = enable_live_ui()

    def tap(label):
        match = ui(textMatches="(?i)^"+re.escape(label)+"$")
        if not match.wait(timeout=3) and ui(scrollable=True).exists:
            ui(scrollable=True).scroll.toBeginning(max_swipes=10)
        if not match.exists and ui(scrollable=True).exists:
            ui(scrollable=True).scroll.to(textMatches="(?i)^"+re.escape(label)+"$")
        match.click(timeout=10)

    def confirm():
        tap("Confirm and start stage")
        tap("States confirmed")
        assert ui(textStartsWith="Recording ·").wait(timeout=15), ui.dump_hierarchy()[-2600:]
        assert state()["state"] == "running"

    def setup():
        tap("Guided Home test")
        tap("Start baseline")
        tap("Prepare")
        assert ui(textStartsWith="Awaiting confirmation").wait(timeout=8)
        assert sql("SELECT count(*) FROM field_run WHERE ended IS NULL") == "0"

    assert ui(description="Home tab").wait(timeout=15)
    setup()
    confirm()
    assert ui(textStartsWith="Saved RF measurements").wait(timeout=8)
    time.sleep(3)
    tap("Pause and save")
    assert ui(textStartsWith="Paused ·").wait(timeout=8)
    first = state()
    assert first["segments"][0]["active_ms"] > 0
    held = first["segments"][0]["active_ms"]
    shell("am", "force-stop", pkg)
    launch()
    tap("Guided Home test")
    assert ui(textStartsWith="Paused ·").wait(timeout=8)
    assert state()["segments"][0]["active_ms"] == held
    tap("Confirm and resume")
    tap("States confirmed")
    assert ui(textStartsWith="Recording ·").wait(timeout=8)
    tap("Abort test")
    tap("Abort and save")
    assert ui(text="Last test · aborted").wait(timeout=14)
    trial = state()
    assert trial["stage"] == 0 and len(trial["segments"]) == 2
    for _ in range(25):
        if sql("SELECT count(*) FROM field_run WHERE ended IS NULL") == "0":
            break
        time.sleep(.4)
    assert sql("SELECT count(*) FROM field_run WHERE ended IS NULL") == "0"
    tap("Stage comparisons and candidates")
    assert ui(text="Home-Baseline").wait(timeout=20)
    tap("Back to current test")
    tap("Export private test ZIP")
    tap("Choose local file")
    ui(resourceId="android:id/button1",textMatches="(?i)save").click(timeout=15)
    assert ui(textContains="Verified private ZIP saved").wait(timeout=25)
    tap("Close")
    name = "DD-Pocket-Home-" + trial["id"] + ".zip"
    locations = shell("find", "/sdcard/Download", "-name",name).splitlines()
    assert len(locations)==1
    blob=subprocess.check_output(["adb","-s",serial,"exec-out","cat",locations[0]])
    with ZipFile(io.BytesIO(blob)) as z:
        for line in z.read("SHA256SUMS").decode().splitlines():
            sha,member=line.split(None,1)
            assert hashlib.sha256(z.read(member)).hexdigest()==sha
        report=json.loads(z.read("analysis.json"));manifest=json.loads(z.read("manifest.json"))
        rows=list(map(json.loads,z.read("stage-evidence.jsonl").splitlines()))
        assert manifest["observation_rows"]==sum(x["table_or_event"]=="observation" for x in rows)
        assert report["trial"]["id"]==trial["id"] and len(report["stages"])==6
        assert all(not r["has_measurement_window"] for r in report["stages"][1:])
        assert any(r["source"]=="Android Wi-Fi" for r in report["stages"][0]["recorders"])
    print("PASS Android 13 Home launch, separate confirmation, real service, pause, cold readback, resume, abort, original source sessions and verified private export",flush=True)
    if not full:
        # ADB here is the already-checked emulator transport and stays available.
        tap("Start baseline")
        tap("Prepare")
        confirm()
        try:
            shell("svc", "wifi", "disable")
            assert ui(textStartsWith="Paused ·").wait(timeout=20)
            interrupted = state()
            assert interrupted["state"] == "paused" and interrupted["stage"] == 0
            segment = interrupted["segments"][-1]
            assert segment["outcome"] == "Home Wi-Fi connection unavailable"
            assert 0 <= segment["active_ms"] < 600000
        finally:
            shell("svc", "wifi", "enable")
        time.sleep(3)
        assert state()["state"] == "paused"
        tap("Abort test")
        tap("Abort and save")
        assert ui(text="Last test · aborted").wait(timeout=12)
        print("PASS isolated emulator Wi-Fi loss sealed a partial baseline and restoring the link kept the stage paused for confirmation",flush=True)
        return
    tap("Start baseline")
    tap("Prepare")
    for stage,seconds in enumerate(DURATIONS):
        assert state()["stage"]==stage and state()["state"]=="waiting"
        confirm()
        if stage==0:
            shell("input","keyevent","KEYCODE_HOME")
        deadline=time.monotonic()+seconds+30
        while time.monotonic()<deadline and state()["state"]=="running":
            time.sleep(min(8,max(1,deadline-time.monotonic())))
        t=state()
        assert t["stage"]==stage+1 and t["segments"][-1]["active_ms"]==seconds*1000,t["state"]
        print("Real-time emulator stage",stage+1,seconds,"seconds sealed",flush=True)
        if stage==0:
            launch();tap("Guided Home test")
    assert state()["state"]=="complete"


if __name__=="__main__":
    run(sys.argv[1], "--full-time" in sys.argv[2:])
