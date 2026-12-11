"""Round-trip a growing synthetic native beacon journal through the real Termux document provider."""
import hashlib
import json
from io import BytesIO
from pathlib import Path
import re
import secrets
import subprocess
import sys
import tempfile
import time
import zipfile

from live_radar_emulator import adb, enable_live_ui, launch, pkg, serial, shell, sql
from asset_registry_emulator import wait_for

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))
from dd_beacon import BeaconStream
sys.path.insert(0, str(Path(__file__).resolve().parent/"e2e"))
from beacon_fixture import HEADER, frame, record


def main():
    assert shell("getprop", "ro.kernel.qemu") == "1"
    assert shell("getprop", "ro.build.version.sdk") == "33"
    assert "Success" in adb("install", "-r", Path(sys.argv[1]).resolve())
    assert "DD-Pocket-Reports" in shell("dumpsys","activity","permissions"), "Run saved_results_emulator.py --termux-fixture first"
    ui=enable_live_ui()
    for perm in ("ACCESS_COARSE_LOCATION","ACCESS_FINE_LOCATION","BLUETOOTH_SCAN","BLUETOOTH_CONNECT"):
        shell("pm","grant",pkg,"android.permission."+perm)
    shell("input","keyevent","KEYCODE_WAKEUP")
    shell("wm","dismiss-keyguard")
    deny=ui(resourceId="com.android.permissioncontroller:id/permission_deny_button")
    if deny.exists:deny.click()
    shell("am","force-stop",pkg)
    launch()
    assert ui(description="Home tab").wait(timeout=8)

    def click(text):
        target=ui(textMatches="(?i)"+re.escape(text))
        if not target.wait(timeout=.8):
            ui(scrollable=True).scroll.to(textMatches="(?i)"+re.escape(text))
        target.click(timeout=5)

    def publish(path):
        target="files/home/DD-Pocket-Reports/"+path.name
        temp=target+".part"
        with path.open("rb") as inp:
            subprocess.run(["adb","-s",serial,"shell","-T","run-as","com.termux","tee",temp],
                           stdin=inp,stdout=subprocess.DEVNULL,check=True)
        shell("run-as","com.termux","mv",temp,target)

    with tempfile.TemporaryDirectory() as tmp:
        root=Path(tmp)
        survey=root/"20260201-120000-FIXTURE"
        survey.mkdir()
        sid=secrets.token_hex(16)
        source=survey/"2412.beacons.pcap"
        source.write_bytes(HEADER)
        stream=BeaconStream(root,sid,"quick",2)
        where="sid='"+sid+"' AND category='beacon'"
        count=lambda:int(sql("SELECT count(*) FROM observation WHERE "+where))
        def append(n):
            with source.open("ab") as out:
                start=time.time_ns()//1000-n
                for i in range(n):
                    sec,sub=divmod(start+i,1_000_000)
                    out.write(record(frame(addr=bytes.fromhex("02005e005307"), name=b"DD-ENGINE-FIXTURE",
                                           signal=-68+i%4),sec=sec,sub=sub))
            stream.poll(survey,True)
            publish(Path(stream.file.name))
            publish(root/"beacon-stream.json")
        append(21)
        click("Open overview")
        wait_for(lambda: count()==21)
        # The receiver section is below the site card on a compact screen.
        ui(scrollable=True).scroll.to(textContains="Receiver activity")
        label = ui(textMatches=r"(?s)Native Wi-Fi\s+1 ·.*2412 MHz.*")
        assert label.wait(timeout=15), "Receiver row must show the measured AP and tuned frequency"
        print("21 measured beacons on the running overview before terminal receipt.",flush=True)
        ui(description="Home tab").click()
        ui(description="Live tab").click()
        append(1057)
        wait_for(lambda: count()==1078)
        assert ui(descriptionContains="DD-ENGINE-FIXTURE").wait(timeout=8) or ui(textContains="DD-ENGINE-FIXTURE").exists
        # Publish the exact committed prefix twice. Neither the running cursor nor a restart can duplicate it.
        publish(root/"beacon-stream.json")
        shell("am","force-stop",pkg)
        launch()
        ui(description="Live tab").click()
        append(2)
        stream.finish("complete")
        publish(root/("beacons-"+sid+".index.json"))
        publish(root/"beacon-stream.json")
        wait_for(lambda: count()==1080)
        wait_for(lambda: sql("SELECT count(*) FROM receipt WHERE name='beacon-complete/"+sid+"'")=="1")
        actual=[json.loads(s) for s in sql("SELECT row FROM observation WHERE "+where+" ORDER BY rowid").splitlines()]
        original=[json.loads(s) for s in Path(stream.file.name).read_text().splitlines()]
        assert [(e["at"],e["rssi"]) for e in actual]==[(e["at"],e["rssi"]) for e in original]
        assert len({e["raw_ref"] for e in actual})==1080
        assert all(".beacons.pcap@" in e["raw_ref"] and e["advertisement"]["wps_product"]["model_name"]=="Bench One" for e in actual)
        assert sql("PRAGMA integrity_check")=="ok"
        print("1080 source lines survived a 512-row ingestion boundary, repeated watermark and app restart, with matching timestamps, RSSI and unique raw offsets.",flush=True)
        mesh=secrets.token_hex(16)
        history=root/("lora-"+mesh+".jsonl")
        received=int(time.time())-3600
        kinds=("fresh","local","historical","mqtt","undated")
        with history.open("w") as saved:
            saved.write(json.dumps({"schema":"dd-pocket-lora-session-v1","session":{"id":mesh,"ended":received+10,"gps":0,"packets":300}})+"\n")
            for seq in range(1,301):
                saved.write(json.dumps({"kind":"packet","class":kinds[seq%5],"seq":seq,"source":"!00000042","time":received,"rx_time":received-1,"rssi":-88,"transport":1,"path":"relayed"})+"\n")
        publish(history)
        shell("am","force-stop",pkg)
        launch()
        ui(description="Live tab").click()
        wait_for(lambda:sql("SELECT count(*) FROM observation WHERE sid='"+mesh+"' AND category='historical_import'")=="300")
        assert sql("SELECT count(*) FROM observation WHERE sid='"+mesh+"' AND category='fresh'")=="0"
        print("All 300 retained mesh packets were indexed beyond the 96-packet status view. None entered live RF.",flush=True)
        ui(description="Home tab").click()
        click("Replay a session")
        choice=ui(textContains="1080 records")
        assert choice.wait(timeout=7)
        choice.click()
        assert ui(textContains="REPLAY").wait(timeout=7)
        click("Play")
        click("2×" if ui(text="2×").exists else "1×")
        assert ui(description="Historical session timeline").exists
        click("Done")
        assert count()==1080
        print("Historical replay read the saved session without adding any measurements.",flush=True)
        click("Export all")
        click("Sanitized copy")
        click("Create local ZIP")
        assert ui(textMatches="(?i)save").wait(timeout=8)
        ui(textMatches="(?i)save").click()
        replace=ui(textMatches="(?i)replace")
        if replace.wait(timeout=1): replace.click()
        wait_for(lambda:ui(textContains="SHA-256").exists,20)
        path=shell("sh","-c","ls -t /sdcard/Download/DD-Pocket-shareable-measurements*.zip | head -1")
        with zipfile.ZipFile(BytesIO(subprocess.check_output(["adb","-s",serial,"exec-out","cat",path]))) as z:
            records=[json.loads(x) for x in z.read("measurements.jsonl").splitlines()]
            manifest=json.loads(z.read("manifest.json"))
            assert manifest["records"]==len(records)==int(sql("SELECT count(*) FROM observation"))
            assert manifest["included_private_fields"]==[]
            assert "DD-ENGINE-FIXTURE" not in str(records) and "02:00:5E:" not in str(records).upper() and "Bench Works" not in str(records)
            for line in z.read("SHA256SUMS").decode().splitlines():
                sha,name=line.split("  ",1)
                assert hashlib.sha256(z.read(name)).hexdigest()==sha
        print("Sanitized export reconciled with the complete journal and both manifest hashes verified.",flush=True)


if __name__=="__main__":
    main()
