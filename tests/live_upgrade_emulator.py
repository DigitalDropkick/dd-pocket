"""Exercise the actual v5 to v6 in-place update on an explicitly disposable API 33 emulator."""
import argparse
import hashlib
from pathlib import Path
import subprocess
import time
from live_radar_emulator import adb, shell, sql, launch, pkg, serial

def wait_version(expected):
    for _ in range(40):
        try:
            if sql("pragma user_version") == str(expected):
                return
        except subprocess.CalledProcessError:
            pass
        time.sleep(.25)
    raise AssertionError("Expected private schema version "+str(expected))

def main():
    parser=argparse.ArgumentParser()
    parser.add_argument("old_apk",type=Path)
    parser.add_argument("new_apk",type=Path)
    args=parser.parse_args()
    assert serial.startswith("emulator-") and shell("getprop","ro.kernel.qemu")=="1" and shell("getprop","ro.build.version.sdk")=="33"
    if pkg in shell("pm","list","packages",pkg):
        assert "Success" in adb("uninstall",pkg)
    assert "Success" in adb("install",args.old_apk.resolve())
    launch();wait_version(5)
    asset="c9bf121e-e0a0-4e91-98b8-3d984937ebd9"
    address="02:00:5E:00:53:EF"
    sql(f"insert into asset values('{asset}','Owned bench interface')")
    sql(f"insert into asset_identity values('network_client','{address}','{asset}','verified','','{{}}')")
    sql("insert into field_run values('fixture',1,30,'Bluetooth LE','complete',31,17)")
    sql("""insert or replace into receipt values('site','{"schema":"dd-pocket-site-review-v1","site":"Bench","references":["Frozen bench"]}')""")
    archive="files/ble-surveys/held-live-upgrade.json"
    payload=b'{"schema":"dd-pocket-ble-v2","observations":[]}\n'
    shell("run-as",pkg,"mkdir","-p","files/ble-surveys")
    subprocess.run(["adb","-s",serial,"shell","run-as",pkg,"tee",archive],input=payload,stdout=subprocess.DEVNULL,check=True)
    old_install=next(line for line in shell("dumpsys","package",pkg).splitlines() if "firstInstallTime=" in line)
    assert "Success" in adb("install","-r",args.new_apk.resolve())
    launch();wait_version(6)
    assert old_install in shell("dumpsys","package",pkg).splitlines()
    assert sql("select name||'/'||protocol from asset join asset_identity on id=asset_id")=="Owned bench interface/network_client"
    assert sql("select measured from field_run where id='fixture'")=="17"
    assert sql("select site||'/'||name||'/'||origin from site_reference")=="Bench/Frozen bench/native"
    assert sql("select count(*) from site_expectation")=="0"
    assert sql("select count(*) from familiar_identity")=="0"
    assert hashlib.sha256(subprocess.check_output(["adb","-s",serial,"exec-out","run-as",pkg,"cat",archive])).digest()==hashlib.sha256(payload).digest()
    print("PASS in-place RC4.4 to RC4.5, private v5 equipment, survey, archive bytes and frozen baseline index",flush=True)

if __name__=="__main__":main()
