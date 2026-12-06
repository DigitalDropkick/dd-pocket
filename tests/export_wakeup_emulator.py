"""Exercise one offline export wake with more than 32 sealed sessions on a disposable API 33 emulator."""
import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import re
import secrets
import shlex
import subprocess
import time
import xml.etree.ElementTree as ET
import zipfile

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("apk", type=Path, help="DD Pocket debug APK")
parser.add_argument("--timeout", type=int, default=75)
args = parser.parse_args()
serial = os.environ.get("ANDROID_SERIAL", "")
if not re.fullmatch(r"emulator-\d+", serial):
    raise SystemExit("Select a disposable emulator")
pkg = "com.digitaldropkick.pocket.internal.debug"

def adb(*args, data=None):
    return subprocess.check_output(["adb", "-s", serial, *map(str, args)], input=data, timeout=30)

def shell(*args):
    return adb("shell", shlex.join(args)).decode().strip()

def sql(query):
    return adb("shell", "-T", "run-as", pkg, "sqlite3", "databases/rf-field-v1.db",
               data=(query+"\n").encode()).decode().strip()

def tap(label):
    for _ in range(15):
        data = adb("exec-out", "uiautomator", "dump", "/dev/tty")
        if b"<hierarchy" not in data:
            continue
        view = ET.fromstring(data[data.index(b"<hierarchy"):data.index(b"</hierarchy>")+12])
        nodes = list(view.iter("node"))
        match = next((n for n in nodes if n.get("package")==pkg and label in
                      (n.get("text"), n.get("content-desc"))), None)
        pane = next((n for n in nodes if n.get("package")==pkg and n.get("scrollable")=="true"), None)
        target = match if match is not None else pane
        if target is None:
            time.sleep(.35)
            continue
        x,y,r,b = map(int,re.findall(r"\d+",target.get("bounds")))
        if match is not None:
            shell("input","tap",str((x+r)//2),str((y+b)//2))
            time.sleep(.4)
            return
        shell("input","swipe",str((x+r)//2),str(y+(b-y)*3//4),
              str((x+r)//2),str(y+(b-y)//4),"280")
    raise AssertionError("Missing emulator control: "+label)

if shell("getprop","ro.kernel.qemu")!="1" or shell("getprop","ro.build.version.sdk")!="33":
    raise SystemExit("Disposable API 33 emulator required")
assert b"Success" in adb("install","-r",args.apk)
shell("input","keyevent","KEYCODE_WAKEUP")
shell("wm","dismiss-keyguard")
shell("am","start","-W","-a","android.intent.action.MAIN","-c","android.intent.category.LAUNCHER",
      "-n",pkg+"/com.digitaldropkick.pocket.DashboardActivity")
schema = int(sql("PRAGMA user_version;"))
assert schema in (5, 6, 7, 9)
assert sql("SELECT count(*) FROM field_run WHERE state='collecting';")=="0"
assert sql("SELECT count(*) FROM receiver_run WHERE ended IS NULL;")=="0"

# These unique rows simulate the durable queue after background collection or a process restart.
prefix = secrets.token_hex(6)
ids = [prefix+f"{i:020x}" for i in range(65)]
now = int(time.time()*1000)
statements = ["BEGIN;"]
for index, sid in enumerate(ids):
    at = now-60000+index
    addr = "02:00:00:00:00:42"
    row = json.dumps({"src":"Bluetooth LE","session":sid,"addr":addr,"at":at,
                      "class":"advertisement","rssi":-60,"samples":1},separators=(",",":"))
    statements.extend([
        f"INSERT INTO field_run VALUES('{sid}',{at},30,'Bluetooth LE','complete',{at+30000},1);",
        "INSERT INTO observation(src,k,identity,t,row,sid,category,signal) VALUES("
        f"'Bluetooth LE','{sid}','Bluetooth LE|{addr}|',{at},'{row}','{sid}','advertisement',-60);",
        f"INSERT INTO export_job(id,kind,target,updated) VALUES('{sid}','android','downloads',{at});",
    ])
    if schema >= 9:
        statements.append(f"UPDATE observation SET radio_addr='{addr}' WHERE k='{sid}';")
        statements.append(f"INSERT INTO write_health VALUES('{sid}',1,1,0,0);")
sql("\n".join([*statements,"COMMIT;"]))
scope = "id LIKE '"+prefix+"%'"

def wait_exported():
    deadline = time.monotonic()+args.timeout
    while time.monotonic()<deadline:
        if int(sql("SELECT count(*) FROM export_job WHERE "+scope+" AND state='exported';"))==len(ids):
            return
        time.sleep(.5)
    raise AssertionError("One wake left "+sql("SELECT count(*) FROM export_job WHERE "+scope+
                                              " AND state='pending';")+" of 65 local sessions pending")

tap("Evidence tab")
tap("Retry pending")
wait_exported()
receipts = sql("SELECT id,sha FROM export_job WHERE "+scope+" ORDER BY id;").splitlines()
assert len(receipts)==len(ids)
folder = "/sdcard/Download/DDK-Surveys"
def names():
    return sorted(n for n in shell("ls",folder).splitlines() if n.startswith("dd-pocket-android-"+prefix))
before = names()
assert len(before)==len(ids)
for receipt in receipts:
    sid, digest = receipt.split("|")
    file = "dd-pocket-android-"+sid+"-"+digest[:16]+".zip"
    assert file in before
    bundle = adb("exec-out","cat",folder+"/"+file)
    assert hashlib.sha256(bundle).hexdigest()==digest
    with zipfile.ZipFile(io.BytesIO(bundle)) as z:
        raw = z.read("survey.jsonl")
        assert z.read("SHA256SUMS").split()[0].decode()==hashlib.sha256(raw).hexdigest()
        rows = [json.loads(line) for line in raw.splitlines()]
        assert rows[0]["session"]["id"] == sid
        assert rows[0]["session"]["measured"] == sum(r.get("kind") == "observation" for r in rows)
        if schema >= 9:
            assert [r["record"] for r in rows if r.get("kind") == "write_health"] == [
                {"received": 1, "inserted": 1, "duplicates": 0, "failed": 0}
            ]
assert int(sql("SELECT count(*) FROM field_run WHERE "+scope+";"))==len(ids)
sql("UPDATE export_job SET state='pending' WHERE id='"+ids[0]+"';")
tap("Retry pending")
wait_exported()
assert before==names()
print("PASS one wake drained 65 sealed sessions; all ZIP/JSONL hashes and originals verified; retry created no duplicate")
