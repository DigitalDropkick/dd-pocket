"""Isolated API 33 operator workflow. Synthetic addresses, place and rows only."""
import json
import re
import os
from pathlib import Path
import sqlite3
import subprocess
import sys
import tempfile
import time
import uuid

sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from asset_registry_emulator import choose_file, conflict_fixture
from live_radar_emulator import adb, enable_live_ui, launch, pkg, shell, sql


def run(apk):
    assert pkg.endswith(".debug") and shell("getprop","ro.kernel.qemu")=="1" and shell("getprop","ro.build.version.sdk")=="33"
    assert "Success" in adb("install","-r",apk)
    assert shell("pm","clear",pkg)=="Success"
    shell("input","keyevent","KEYCODE_WAKEUP");shell("wm","dismiss-keyguard")
    for p in ("ACCESS_COARSE_LOCATION","ACCESS_FINE_LOCATION","BLUETOOTH_SCAN","BLUETOOTH_CONNECT","CAMERA"):
        shell("pm","grant",pkg,"android.permission."+p)
    ui=enable_live_ui();launch()
    assert ui(description="Home tab").wait(timeout=20)
    deadline=time.monotonic()+20
    while time.monotonic()<deadline and shell("run-as",pkg,"sh","-c","test -s databases/rf-field-v1.db && echo ok || echo pending")!="ok":time.sleep(.25)
    assert shell("run-as",pkg,"sh","-c","test -s databases/rf-field-v1.db && echo ok")=="ok"
    def click(s):
        sel={"textMatches":"(?i)^"+re.escape(s)+"$"}
        if not ui(**sel).wait(timeout=2):
            for i in range(5):
                if not ui(scrollable=True).exists: break
                ui(scrollable=True).scroll.to(**sel)
                if ui(**sel).exists:break
        ui(**sel).click(timeout=12)
    def contains(s):return bool(ui(textContains=s).wait(timeout=12))
    def back():shell("input","keyevent","KEYCODE_BACK")
    def location():
        assert ui(description="Home tab").wait(timeout=12)
        ui(description="Home tab").click();click("Locations / Baselines");assert contains("Add existing surveys to baseline")
    def wait_sql(q,n):
        end=time.time()+20
        while time.time()<end:
            if sql(q)==str(n):return
            time.sleep(.2)
        raise AssertionError(q)
    # Seed on the disposable guest only. Use original app DDL and first checkpoint an actual online backup.
    now=int(shell("date","+%s%3N"))-86400000
    sql("INSERT OR IGNORE INTO site_reference(site,name,origin) VALUES('Home','Fixture reference A','local'),('home','Fixture reference B','local'),('Car','Other site','local')")
    sql("INSERT INTO field_run VALUES('ble-test',%d,30,'Bluetooth LE','complete',%d,2)"%(now,now+30000))
    sql("INSERT INTO field_run VALUES('fail-test',%d,30,'Android Wi-Fi','failed',%d,0)"%(now,now+30000))
    def q(value):return "'"+str(value).replace("'","''")+"'"
    def record(src,sid,addr,category,t,rssi,extra=None):
        raw=dict(src=src,key=category+str(t),addr=addr,name="Bench",session=sid,at=t,rssi=rssi,samples=1)
        raw["class"]=category;raw.update(extra or {})
        data=[src,raw["key"],src+"|"+addr+"||2412",t,json.dumps(raw),sid,category,rssi,addr]
        sql("INSERT INTO observation(src,k,identity,t,row,sid,category,signal,radio_addr) VALUES("+",".join(map(q,data))+")")
    ble="02:00:5E:10:00:01";ap="02:00:5E:10:00:02"
    record("Bluetooth LE","ble-test",ble,"advertisement",now+50,-58,{"screen_off":False,"metadata":{"record_available":True}})
    record("Bluetooth LE","ble-test",ble,"advertisement",now+1050,-56)
    record("Native Wi-Fi","native-test",ap,"beacon",now+1000,-55,{"survey":"bench-native","mhz":2412,"raw_ref":"bench"})
    record("Native Wi-Fi","",ap,"dwell",now+2000,-56,{"survey":"bench-native","site":"Home"})
    record("Android Wi-Fi","orphan-test",ap,"platform_update",now+6000,-61)
    record("Android Wi-Fi","orphan-test",ap,"platform_cache",now+6001,-60)
    sql("INSERT INTO snapshot VALUES('snap-bench',%d,'{}')"%now)
    sql("INSERT INTO snapshot_member VALUES('snap-bench','Bluetooth LE|'+ 'fixture',0)".replace("'Bluetooth LE|'+ 'fixture'","'Bluetooth LE|fixture'"))
    sql("INSERT INTO site_survey VALUES((SELECT id FROM site_reference WHERE site='Car'),'prior-empty',1)")
    location();click("Add existing surveys to baseline");click("Select all filtered");click("Review assignment")
    assert contains("Review 5 survey changes");click("Confirm changes")
    assert contains("matching /");back();click("Baseline integrity")
    assert contains("4 measured journal rows") and contains("3 surveys with contributing measurements") and contains("1 native summaries suppressed")
    assert contains("0 unresolved assignment links") and contains("1 distinct overlapping collection windows")
    click("Done");click("Notes and revisions");click("Undo last edit");click("Undo revision")
    wait_sql("SELECT count(*) FROM receipt WHERE name LIKE 'inventory-location/v1/%'",2);click("Baseline integrity");assert contains("0 measured journal rows");click("Done")
    click("Add existing surveys to baseline");click("Select all filtered");click("Review assignment");click("Confirm changes");assert contains("matching /")
    expected=sql("SELECT count(*) FROM receipt WHERE name LIKE 'inventory-location/v1/%'")
    assert expected=="3";assert sql("SELECT count(*) FROM observation")=="6"
    # SQLite online backup, integrity and restore on a separate file.
    sql(".backup cache/nearby-baseline-check.sqlite")
    assert shell("run-as",pkg,"sqlite3","cache/nearby-baseline-check.sqlite","PRAGMA integrity_check; SELECT count(*) FROM receipt WHERE name LIKE 'inventory-location/v1/%'")=="ok\n3"
    # Back up and restore actual cumulative history through Android DocumentsUI.
    back();click("Notes and revisions");click("Export location history")
    name="ddp-location-"+uuid.uuid4().hex+".json"
    assert ui(packageName="com.android.documentsui").wait(timeout=12)
    ui(className="android.widget.EditText").set_text(name);ui(textMatches="(?i)save").click(timeout=12)
    assert contains("Export verified");click("Done")
    history=json.loads(shell("cat","/sdcard/Download/"+name));assert len(history["revisions"])==3
    # Only this disposable debug package is edited. Simulate restoring the earlier database with unchanged records.
    sql("DELETE FROM receipt WHERE name LIKE 'inventory-location/v1/%' AND name>'inventory-location/v1/0000000000000001'")
    def restore(filename):
        click("Notes and revisions");click("Restore location history")
        assert ui(packageName="com.android.documentsui").wait(timeout=12)
        choose_file(filename)
    invalid="conflicting-location-"+uuid.uuid4().hex+".json"
    wrong=json.loads(json.dumps(history));wrong["revisions"][2]["changes"][0]["before"]="unrelated"
    conflict_fixture(invalid,wrong);restore(invalid);assert contains("Original site context differs");back()
    assert sql("SELECT count(*) FROM receipt WHERE name LIKE 'inventory-location/v1/%'")=="1"
    restore(name);assert contains("Restore 2 missing revisions");click("Restore revisions")
    wait_sql("SELECT count(*) FROM receipt WHERE name LIKE 'inventory-location/v1/%'",3);assert contains("Add existing surveys to baseline")
    restore(name);assert contains("All of these revisions are already present");click("Done")
    shell("am","force-stop",pkg);launch();location();click("Baseline integrity");assert contains("4 measured journal rows");click("Done");back()
    for i in range(3):
        if ui(description="Live tab").wait(timeout=.6):break
        back();time.sleep(.45)
    ui(description="Live tab").click(timeout=10);assert contains("Explore signals");click("Signal chart");assert contains("Signal strength over five minutes");click("Close")
    click("Camera overlay");assert contains("Strongest fresh signal per receiver");click("Close")
    # Check a nested field from the same Live → detail interface used for on-device observations.
    at=int(shell("date","+%s%3N"));record("Bluetooth LE","live-test",ble,"advertisement",at,-52,{"screen_off":False,"metadata":{"record_available":True}})
    click("Explore signals");ui(textStartsWith="Heard recently").click(timeout=8);ui(textContains=ble).click(timeout=8)
    click("Raw observation");assert contains("Reading field guide")
    ui(className="android.widget.EditText").set_text("record_available");assert contains("Android supplied a readable Bluetooth LE ScanRecord")
    click("Original JSON");assert contains("record_available");click("Done");back()
    # Compare a separately opened legacy report with a joined original BSSID on one channel
    # and an independent aggregate on a second channel. Leave the full source document intact.
    legacy={"schema":"dd-pocket-monitor-export-v1","source":"native_beacons","session":{"id":"0"*32,"session_id":"native-test","title":"bench-native","captured":"20260102-120000"},
            "inventory":{"coverage":[],"observations":[{"bssid":ap,"frequency_mhz":2412,"samples":1,"rssi_avg":-55},{"bssid":"02:00:5E:10:00:04","frequency_mhz":5200,"samples":7,"rssi_avg":-65}]}}
    with tempfile.TemporaryDirectory() as td:
        fixture=Path(td)/("Root-Wi-Fi-survey_"+"a"*64+".json");fixture.write_text(json.dumps(legacy))
        adb("push",fixture,"/data/local/tmp/scoped-test-report.json")
        shell("run-as",pkg,"mkdir","-p","files/report-library")
        shell("run-as",pkg,"cp","/data/local/tmp/scoped-test-report.json","files/report-library/"+fixture.name)
        shell("rm","-f","/data/local/tmp/scoped-test-report.json")
    shell("am","force-stop",pkg);launch();location();click("Baseline integrity")
    assert contains("4 measured journal rows") and contains("1 additional retained-report aggregates") and contains("2 native summaries suppressed")
    assert sql("SELECT count(*) FROM observation")=="7";click("Done")
    click("Compare");click("Selected survey versus location")
    held=ui(textMatches=".*Android Wi-Fi$")
    assert held.wait(timeout=8)
    # The native evidence overlaps the BLE run. The later managed Wi-Fi scan is independent.
    ui(textContains="bench-native").click(timeout=8)
    assert contains("Reference 1 measured rows · comparison 2 rows");back()
    for mode in ("Today versus previous history","Daytime versus nighttime","Last 24 hours versus previous seven days","Last seven days versus previous 30 days"):
        click("Compare");click(mode);assert contains("measured rows · comparison");back()
    click("Compare");click("Compare cumulative revisions");ui(textStartsWith="Revision 1 ·").click(timeout=8);ui(textStartsWith="Revision 2 ·").click(timeout=8)
    assert contains("Reference 4 measured rows · comparison 0 rows");back()
    print("PASS API 33 · mixed-source selection, receiptless native linkage, cache and duplicate exclusion, snapshot references, reviewed apply, undo, independent SQL backup, SAF export and verified restore, saved native report cross-check, held-out and timed comparisons, revision watermark, invalid-history atomic rejection, cold readback, chart, camera meters and searchable evidence.",flush=True)

if __name__=="__main__":run(str(Path(sys.argv[1]).resolve()))
