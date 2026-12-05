"""Operate the real GUI on a disposable API 33 Android Emulator. Never selects a handset.

Pass the RC4 debug APK and a new screenshot directory. Seed RC3 in a disposable
emulator beforehand for --upgrade. Netsim --test-beacons supplies synthetic BLE.
"""
import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import re
import shlex
import subprocess
import time
import xml.etree.ElementTree as ET
import zipfile

p = argparse.ArgumentParser()
p.add_argument("apk", type=Path)
p.add_argument("screens", type=Path)
p.add_argument("--upgrade", action="store_true")
args = p.parse_args()
serial = os.environ.get("ANDROID_SERIAL", "")
if not re.fullmatch(r"emulator-[0-9]+", serial):
    raise SystemExit("Select a disposable emulator")
pkg = "com.digitaldropkick.pocket.internal.debug"
args.screens.mkdir(exist_ok=True, parents=True)

def adb(*words, binary=False):
    data = subprocess.check_output(["adb", "-s", serial, *map(str, words)], timeout=45)
    return data if binary else data.decode().strip()

def shell(*words):
    return adb("shell", shlex.join(words))

if shell("getprop", "ro.kernel.qemu") != "1" or shell("getprop", "ro.build.version.sdk") != "33":
    raise SystemExit("Disposable API 33 emulator required")

def sql(query):
    return shell("run-as", pkg, "sqlite3", "databases/rf-field-v1.db", query)

def eventually(read, match, seconds=30):
    end = time.monotonic()+seconds
    while time.monotonic() < end:
        result = read()
        if match(result):
            return result
        time.sleep(.5)
    raise AssertionError(("Timed out", result))

def tree():
    # A constantly refreshing activity need not go idle. Dumping via uiautomator may retry.
    for _ in range(4):
        adb("shell", "uiautomator dump /data/local/tmp/ddp-rc4-review.xml")
        try:
            return list(ET.fromstring(adb("exec-out", "cat", "/data/local/tmp/ddp-rc4-review.xml")).iter("node"))
        except ET.ParseError:
            continue
    raise AssertionError("No accessibility hierarchy")

def tap(label, scroll=False):
    for attempt in range(6 if scroll else 3):
        nodes=tree()
        for n in nodes:
            if label.casefold() in [n.get("content-desc","").casefold(),n.get("text","").casefold()]:
                x,y,r,b=map(int,re.findall(r"\d+",n.attrib["bounds"])); shell("input","tap",str((x+r)//2),str((y+b)//2));return
        if scroll: shell("input","swipe","520","1770","520","730","280")
    raise AssertionError((label, [n.get("text") for n in nodes if n.get("text")]))

def open_dialog(label,title):
    for _ in range(3):
        tap(label)
        if any(n.get("text","").casefold()==title.casefold() for n in tree()):
            return
    raise AssertionError("Dialog did not open: "+title)

def launch():
    shell("am","start","-a","android.intent.action.MAIN","-c","android.intent.category.LAUNCHER","-n",pkg+"/com.digitaldropkick.pocket.DashboardActivity")

def shot(name):
    (args.screens/(name+".png")).write_bytes(adb("exec-out","screencap","-p",binary=True))

shell("input","keyevent","KEYCODE_WAKEUP")
shell("wm","dismiss-keyguard")
if args.upgrade:
    assert sql("pragma user_version")=="2"
    row=json.dumps({"src":"Bluetooth LE","addr":"02:00:00:00:00:42","key":"legacy-test","name":"Synthetic bench advertiser","class":"advertisement","at":1000,"session":"legacy-test","rssi":-62,"samples":1})
    sql("INSERT OR IGNORE INTO observation VALUES('Bluetooth LE','legacy-test','Bluetooth LE|02:00:00:00:00:42|',1000,'"+row+"')")
assert "Success" in adb("install","-r",args.apk)
for permission in ("ACCESS_COARSE_LOCATION","ACCESS_FINE_LOCATION","BLUETOOTH_SCAN","BLUETOOTH_CONNECT","POST_NOTIFICATIONS"):
    shell("pm","grant",pkg,"android.permission."+permission)
launch()
eventually(lambda:sql("pragma user_version"),lambda v:v=="4")
if args.upgrade: assert sql("SELECT sid||'|'||signal FROM observation WHERE k='legacy-test'")=="legacy-test|-62.0"
assert not shell("pm","list","packages","com.termux"),"Standalone acceptance uses an emulator without Termux"
tap("Home tab");shot("home")
tap("Evidence tab")
if any(n.get("text")=="Automatic export · off" for n in tree()):
    tap("Automatic export · off");tap("Enable automatic export")
shot("evidence")
baseline_exports=int(sql("SELECT count(*) FROM export_job"))
tap("Surveys tab");shot("surveys");open_dialog("Bluetooth LE","Bluetooth LE survey");tap("Start collection")
eventually(lambda:sql("SELECT count(*) FROM field_run WHERE sources='Bluetooth LE' AND state='collecting'"),lambda v:v=="1")
open_dialog("Managed Wi-Fi","Android Wi-Fi survey");tap("Start collection")
eventually(lambda:sql("SELECT count(*) FROM field_run WHERE state='collecting'"),lambda v:v=="2")
shell("cmd","wifi","start-scan")
open_dialog("GPS route only","Independent GPS survey");tap("Start survey")
eventually(lambda:sql("SELECT count(*) FROM receiver_run WHERE ended IS NULL"),lambda v:v=="1")
for i in range(3):
    adb("emu","geo","fix",str(i*.0001),str(i*.0001+0.001));time.sleep(3.5)
eventually(lambda:sql("SELECT count(*) FROM session_event WHERE kind='fix'"),lambda v:int(v)>0)
tap("Home tab");tap("Receiver map");shot("gps")
tap("Live tab");shot("live")
tap("Inventory tab");shot("inventory")
# Exercise the persisted queue while the dashboard is closed, the display off and connectivity lost.
shell("input","keyevent","KEYCODE_HOME");shell("input","keyevent","KEYCODE_SLEEP")
shell("svc","wifi","disable")
gps_before=int(sql("SELECT count(*) FROM session_event WHERE kind='fix'"))
for i in range(4):
    adb("emu","geo","fix",str(i*.0001+0.002),str(i*.0001+0.001));time.sleep(3.5)
assert int(sql("SELECT count(*) FROM session_event WHERE kind='fix'"))>gps_before
shell("input","keyevent","KEYCODE_WAKEUP");shell("wm","dismiss-keyguard");launch()
tap("Surveys tab");tap("LoRa / Meshtastic");tap("Stop survey");tap("Confirm")
eventually(lambda:sql("SELECT count(*) FROM receiver_run WHERE ended IS NOT NULL"),lambda v:int(v)>0)
# The Wi-Fi/BLE presets default to two minutes. Explicit stop works while the other is still running.
for name in ("Managed Wi-Fi","Bluetooth LE"):
    tap("Surveys tab");tap(name)
    nodes=tree()
    if any(n.get("text","").lower()=="stop and save" for n in nodes):tap("Stop and save")
    else:tap("Cancel")

eventually(lambda:sql("SELECT count(*) FROM export_job WHERE state='exported'"),lambda v:int(v)>=baseline_exports+3,75)
rows=sql("SELECT id||'|'||sha||'|'||kind FROM export_job WHERE state='exported'").splitlines()
before=shell("ls","/sdcard/Download/DDK-Surveys").splitlines()
for line in rows:
    sid,digest,kind=line.split("|");names=[n for n in before if sid in n and n.endswith(".zip")]
    assert len(names)==1
    bundle=adb("exec-out","cat","/sdcard/Download/DDK-Surveys/"+names[0],binary=True)
    assert hashlib.sha256(bundle).hexdigest()==digest
    with zipfile.ZipFile(io.BytesIO(bundle)) as z:
        raw=z.read("survey.jsonl");assert z.read("SHA256SUMS").split()[0].decode()==hashlib.sha256(raw).hexdigest()
        assert json.loads(raw.splitlines()[0])["session"]["id"]==sid
    assert int(sql("SELECT count(*) FROM "+("receiver_run" if kind=="receiver" else "field_run")+" WHERE id='"+sid+"'"))==1
# Simulate a lost application receipt after the provider completed the write.
sql("UPDATE export_job SET state='pending' WHERE kind='receiver'")
tap("Evidence tab");tap("Retry pending",scroll=True);
eventually(lambda:sql("SELECT count(*) FROM export_job WHERE state='pending'"),lambda v:v=="0")
assert before==shell("ls","/sdcard/Download/DDK-Surveys").splitlines()
print("PASS real GUI, side-by-side Android collectors, standalone GPS screen-off/offline, original rows, local export read-back and crash retry without duplicate files")
print("Android scanner outcome:",sql("SELECT sources||'|'||state||'|'||measured FROM field_run ORDER BY started"))
print("BLE callbacks with metadata:",sql("SELECT count(*) FROM observation WHERE category='advertisement' AND row LIKE '%raw_hex%'"))
print("Screen-off callback rows:",sql("SELECT count(*) FROM observation WHERE category='advertisement' AND screen=1"))
shell("svc","wifi","enable")
