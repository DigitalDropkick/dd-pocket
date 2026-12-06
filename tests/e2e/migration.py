"""Rehearse the actual release upgrade with synthetic WAL data, an independent backup and cold readback."""
import json
from pathlib import Path
import sqlite3
import subprocess
import sys
import tempfile
import uuid
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from live_radar_emulator import adb,enable_live_ui,pkg,serial,shell,sql

def run(old,new):
    assert shell("getprop","ro.kernel.qemu")=="1" and shell("getprop","ro.build.version.sdk")=="33"
    assert pkg.endswith(".debug") and "package:"+pkg not in shell("pm","list","packages",pkg).splitlines(), "Use a fresh disposable AVD"
    assert "Success" in adb("install",old)
    ui=enable_live_ui()
    def home():
        shell("input", "keyevent", "KEYCODE_WAKEUP")
        shell("wm", "dismiss-keyguard")
        result = shell("am", "start", "-W", "-a", "android.intent.action.MAIN", "-c",
                       "android.intent.category.LAUNCHER", "-n", pkg + "/com.digitaldropkick.pocket.DashboardActivity")
        if not ui(description="Home tab").wait(timeout=25):
            raise AssertionError("Home did not open: " + result + "; foreground: " + str(ui.app_current()))
    home()
    assert sql("PRAGMA user_version")=="12"
    sid=uuid.uuid4().hex; raw=json.dumps({"src":"Bluetooth LE","at":10,"addr":"02:00:5E:00:53:08","samples":1})
    sql("INSERT INTO observation(src,k,identity,t,row) VALUES('Bluetooth LE','fixture','fixture',10,'%s')"%raw)
    sql("INSERT INTO session_event(sid,kind,t,row) VALUES('%s','receipt',4,'{}')"%sid)
    sql("INSERT INTO asset VALUES('%s','Synthetic owned asset')"%sid)
    private="files/e2e-before.db"
    sql(".backup "+private)
    with tempfile.TemporaryDirectory() as tmp:
        target=Path(tmp)/"before.db"
        with target.open("wb") as out:
            subprocess.run(["adb","-s",serial,"exec-out","run-as",pkg,"cat",private],stdout=out,check=True)
        with sqlite3.connect(f"file:{target}?mode=ro",uri=True) as backup:
            assert backup.execute("pragma integrity_check").fetchone()==("ok",)
            assert backup.execute("select row from observation where k='fixture'").fetchone()==(raw,)
            assert backup.execute("pragma user_version").fetchone()==(12,)
    assert "Success" in adb("install","-r",new)
    instance = None
    for _ in range(2):
        shell("am","force-stop",pkg)
        home()
        assert sql("PRAGMA user_version")=="13" and sql("PRAGMA integrity_check")=="ok"
        assert sql("SELECT row FROM observation WHERE k='fixture'")==raw
        assert sql("SELECT name FROM asset WHERE id='%s'"%sid)=="Synthetic owned asset"
        assert sql("SELECT count(*) FROM analysis_stream")==sql("SELECT (SELECT count(*) FROM observation)+(SELECT count(*) FROM session_event)")
        assert sql("SELECT count(*) FROM analysis_watermark")=="0"
        assert sql("SELECT count(*) FROM analysis_instance")=="1"
        current = sql("SELECT id FROM analysis_instance")
        assert current and (instance is None or instance == current)
        instance = current
    print("Schema 12 online backup independently reopened. Signed-debug in-place 12 → 13 migrated both journals exactly once and preserved originals, asset and empty export cursors across two starts.")

if __name__=="__main__":
    run(str(Path(sys.argv[1]).resolve()),str(Path(sys.argv[2]).resolve()))
