"""Full ten-minute screen-off bounded pass on a disposable API 33 AVD."""
import hashlib
import io
import json
import re
import time
import zipfile
import uiautomator2 as u2
from mesh_filter_gui import cast
from sweep_gui import COMP, PKG, SERIAL, adb, shell, sql
from timed_sweep_gui import state


def run():
    assert re.fullmatch("emulator-[0-9]+",SERIAL) and PKG.endswith(".debug")
    assert shell("getprop","ro.kernel.qemu")=="1" and shell("getprop","ro.build.version.sdk")=="33"
    assert sql("SELECT count(*) FROM field_run WHERE ended IS NULL")=="0"
    ui=u2.connect(SERIAL)
    ui.screen_on()
    ui.press("menu")
    shell("am","start","-W","-n",COMP)
    def tap(label):
        ui(textMatches="(?i)"+re.escape(label)).click(timeout=9)
    tap("Settings")
    for label in ("Root Wi-Fi beacon listening","Bluetooth Classic inquiry when Bluetooth is free",
                  "Receiver GPS fixes","LoRa when an authorized USB radio is attached","Repeat until stopped"):
        if not ui(text=label).wait(timeout=1):
            ui(scrollable=True).scroll.to(text=label)
        if ui(text=label).info["checked"]:
            ui(text=label).click()
    tap("Save")
    with cast("C2:00:5E:00:53:FE","03032818"):
        tap("Start collection")
        assert ui(text="Stop and save").wait(timeout=14)
        active=state()
        owner=active["id"]
        assert active["cycle"]=="10" and active["continuous"]=="false"
        folder=sorted(shell("run-as",PKG,"ls","files/sweeps").splitlines())[-1]
        assert re.fullmatch("Survey-[0-9]+",folder)
        path="files/sweeps/"+folder
        def metadata():
            return json.loads(shell("run-as",PKG,"cat",path+"/session.json"))
        assert metadata()["run"]==owner
        shell("input","keyevent","KEYCODE_SLEEP")
        time.sleep(2)
        assert "mWakefulness=Awake" not in shell("dumpsys","power")
        print("Started managed pass, screen asleep",flush=True)
        time.sleep(593)
        for _ in range(60):
            meta=metadata()
            if meta.get("sha256"):
                break
            time.sleep(.6)
        assert meta.get("sha256"),meta.get("status")
        assert "mWakefulness=Awake" not in shell("dumpsys","power")
        assert meta["run"]==owner and meta.get("archive_dispatch")=="after_writer_drain"
        elapsed=meta["ended"]-meta["started"]
        assert 596000<=elapsed<=605000
        data=adb("exec-out","run-as",PKG,"cat",path+"/evidence.zip")
        assert hashlib.sha256(data).hexdigest()==meta["sha256"]
        with zipfile.ZipFile(io.BytesIO(data)) as z:
            assert z.testzip() is None
            manifest=json.loads(z.read("manifest.json"))
            assert manifest["run"]==owner and manifest["archive_dispatch"]=="after_writer_drain"
            checks={line.split(None,1)[1]:line.split(None,1)[0]
                    for line in z.read("SHA256SUMS").decode().splitlines()}
            assert set(checks)==set(z.namelist())-{"SHA256SUMS"}
            for key,digest in checks.items():
                assert hashlib.sha256(z.read(key)).hexdigest()==digest
            obs=[json.loads(line)["row"] for line in z.open("observations.jsonl")]
            ble=[o for o in obs if o.get("class")=="advertisement"]
            assert any(o.get("screen_off") for o in ble)
            assert sum(int(r["inserted"]) for r in map(json.loads,z.open("writer-health.jsonl")))==len(obs)
        time.sleep(12)
        assert metadata()["sha256"]==meta["sha256"]
        print("Managed pass",elapsed,"ms",len(obs),"rows",len(ble),"BLE",
              manifest["saved_at"]-meta["ended"],"ms to manifest")
        ui.screen_on()


if __name__=="__main__":
    run()
