"""Run on a fresh disposable API 33 emulator. Supply the RC4 and RC4.1 debug APKs."""
import hashlib
import json
from pathlib import Path
import subprocess
import sys
import time
from live_radar_emulator import adb, shell, sql, launch, pkg, serial

def wait(check, sec=30):
    end=time.monotonic()+sec
    while time.monotonic()<end:
        try:
            if check():return
        except subprocess.CalledProcessError:pass
        time.sleep(.4)
    raise AssertionError("Migration checkpoint unavailable")

def main():
    assert shell("getprop","ro.kernel.qemu")=="1" and shell("getprop","ro.build.version.sdk")=="33"
    if ("package:"+pkg) in shell("pm","list","packages",pkg).splitlines():raise SystemExit("Use a fresh disposable emulator")
    assert "Success" in adb("install",Path(sys.argv[1]).resolve())
    launch();wait(lambda:sql("pragma user_version")=="4")
    base="02:00:00:00:00:42";identity="Bluetooth LE|"+base+"||0"
    row={"src":"Bluetooth LE","key":"held-sample","addr":base,"at":1800000000000,"class":"advertisement","rssi":-73,"samples":1,"session":"held-run"}
    encoded=json.dumps(row,separators=(",",":"))
    sql("INSERT INTO observation(src,k,identity,t,row,sid,category,signal) VALUES('Bluetooth LE','held-sample',"
        f"'{identity}',1800000000000,'{encoded}','held-run','advertisement',-73)")
    sql("INSERT INTO identity_note VALUES('"+identity+"','Synthetic existing label')")
    sql("INSERT INTO field_run VALUES('held-run',1800000000000,30,'Bluetooth LE','complete',1800000030000,1)")
    archive=b'{"schema":"dd-pocket-ble-v2","observations":[]}\n'
    shell("run-as",pkg,"mkdir","-p","files/ble-surveys")
    dest="files/ble-surveys/held-upgrade-fixture.json"
    subprocess.run(["adb","-s",serial,"shell","-T","run-as",pkg,"tee",dest],input=archive,stdout=subprocess.DEVNULL,check=True)
    before=sql("SELECT row||signal||sid FROM observation WHERE k='held-sample'")
    assert "Success" in adb("install","-r",Path(sys.argv[2]).resolve())
    launch();wait(lambda:sql("pragma user_version")=="5")
    assert before==sql("SELECT row||signal||sid FROM observation WHERE k='held-sample'")
    assert sql("SELECT label FROM identity_note WHERE identity='"+identity+"'")=="Synthetic existing label"
    assert sql("SELECT state||'|'||measured FROM field_run WHERE id='held-run'")=="complete|1"
    assert sql("SELECT count(*) FROM sqlite_master WHERE type='table' AND name IN ('asset','asset_identity')")=="2"
    assert shell("run-as",pkg,"sha256sum",dest).split()[0]==hashlib.sha256(archive).hexdigest()
    print("PASS real Android RC4 to RC4.1 SQLite migration; survey, exact observation, operator label and protected archive intact")

if __name__=="__main__":main()
