"""Actual Android GUI, isolated fixture-only AVD; never exercises an owner's radios or journal."""
import hashlib
import io
import json
import os
import re
import shlex
import subprocess
import time
import zipfile
from pathlib import Path

import uiautomator2 as u2

SERIAL=os.environ["ANDROID_SERIAL"]
PKG="com.digitaldropkick.pocket.internal.debug"
SWEEP="com.digitaldropkick.pocket.sweep.debug"
COMP=SWEEP+"/com.digitaldropkick.sweep.SweepActivity"


def adb(*args, data=None):
    return subprocess.check_output(["adb","-s",SERIAL,*args],input=data)


def shell(*args):
    return adb("shell",shlex.join(args)).decode().strip()


def sql(statement):
    return shell("run-as",PKG,"sqlite3","databases/rf-field-v1.db",statement)


def quoted(s):
    return "'"+str(s).replace("'","''")+"'"


def await_value(test, seconds=35):
    end=time.monotonic()+seconds
    while time.monotonic()<end:
        result=test()
        if result:return result
        time.sleep(.35)
    raise AssertionError("Timed out: "+str(test))


def main():
    assert SERIAL.startswith("emulator-") and shell("getprop","ro.kernel.qemu")=="1"
    assert shell("getprop","ro.build.version.sdk")=="33"
    for p in ["ACCESS_COARSE_LOCATION","ACCESS_FINE_LOCATION","BLUETOOTH_SCAN","BLUETOOTH_CONNECT","POST_NOTIFICATIONS"]:
        shell("pm","grant",PKG,"android.permission."+p)
    denied=subprocess.run(["adb","-s",SERIAL,"shell","content","query","--uri","content://"+PKG+".sweep/state"],capture_output=True,text=True)
    assert "Permission Denial" in denied.stderr+denied.stdout or "SecurityException" in denied.stderr+denied.stdout
    d=u2.connect(SERIAL);d.screen_on();d.press("menu")
    shell("am","force-stop",SWEEP);shell("am","force-stop",PKG);shell("am","start","-n",COMP)
    def click(text):
        selector={"textMatches":"(?i)^"+re.escape(text)+"$"}
        if not d(**selector).wait(timeout=2) and d(scrollable=True).exists:d(scrollable=True).scroll.to(**selector)
        d(**selector).click(timeout=8)
    click("Settings")
    for text,on in [("Root Wi-Fi beacon listening",False),("LoRa when an authorized USB radio is attached",False)]:
        assert d(text=text).wait(timeout=10)
        if d(text=text).info["checked"]!=on:click(text)
    click("Set seconds per channel")
    assert d(textContains="5–900").wait(timeout=8)
    value=d(description="Seconds for all channels")
    value.set_text("180");click("Apply to 2.4 GHz only")
    value.set_text("15");click("Apply to 5 GHz only")
    assert d(textContains="14 min of listening across 12 channels").wait(timeout=5)
    click("Review sweep")
    click("Save")
    click("Start collection")
    assert d(text="Stop and save").wait(timeout=14)
    time.sleep(1.2)
    run=await_value(lambda:sql("SELECT substr(name,16,36) FROM receipt WHERE name LIKE 'coverage-owner/%' ORDER BY rowid DESC LIMIT 1"))
    sid=await_value(lambda:sql("SELECT id FROM field_run WHERE state='collecting' AND sources='Bluetooth LE' ORDER BY started DESC LIMIT 1"))
    assert sid in sql("SELECT name FROM receipt WHERE name LIKE "+quoted("coverage-owner/"+run+"/%"))
    now=int(shell("date","+%s"))*1000
    addr="02:00:5e:00:53:e1"
    def fixture(key,owner,t):
        data=dict(src="Bluetooth LE",key=key,session=owner,addr=addr,at=t,name="Synthetic Sweep fixture",rssi=-48,
                  samples=1,**{"class":"advertisement"},metadata={"record_available":True,"test_marker":"unmodified public fixture"})
        return "INSERT INTO observation(src,k,identity,t,row,sid,category,nickname,signal,radio_addr) VALUES("+",".join(quoted(s) for s in ["Bluetooth LE",key,"ble|"+addr,t,json.dumps(data),owner,"advertisement",data["name"],-48,addr.upper()])+");"
    keys=[sid+"/"+addr+"/"+str(now*1000000+i) for i in range(45)]
    statements="BEGIN;"+fixture(sid+"/unrelated","unrelated",now-1000)+''.join(fixture(k,sid,now-200+i) for i,k in enumerate(keys))+"COMMIT;"
    # Input via stdin avoids shell argument / Binder size limits.
    adb("shell",shlex.join(["run-as",PKG,"sqlite3","databases/rf-field-v1.db"]),data=statements.encode())
    def fixture_visible():
        if d(textContains="Synthetic Sweep fixture").exists:return True
        if d(scrollable=True).exists:d(scrollable=True).scroll.to(textContains="Synthetic Sweep fixture",max_swipes=3)
        return d(textContains="Synthetic Sweep fixture").exists
    assert await_value(fixture_visible,20)
    d(textContains="Synthetic Sweep fixture").click()
    click("Explain the original fields")
    assert d(text="Reading field guide").wait(timeout=8)
    click("Done")
    assert await_value(fixture_visible,12)
    d(textContains="Synthetic Sweep fixture").click();click("All readings for this transmitter")
    assert d(textContains=addr).wait(timeout=8)
    assert d(text="Older ›").wait(timeout=8)
    assert await_value(fixture_visible,12)
    click("Live")
    # Keep the location/ownership boundary explicit. Opening the staged baseline never commits.
    assert await_value(fixture_visible,12)
    d(textContains="Synthetic Sweep fixture").click();click("Add to site baseline")
    assert "BaselineManager" in await_value(lambda:(a if "BaselineManager" in (a:=shell("dumpsys","activity","activities")) else ""),12)
    d.press("back")
    click("Readings")
    assert d(text="Older ›").wait(timeout=8)
    click("Older ›");assert d(text="‹ Newer").wait(timeout=8);click("‹ Newer")
    click("Live")
    assert sql("SELECT count(*) FROM field_run WHERE id="+quoted(sid)+" AND state='collecting'")=="1"
    click("Stop and save");assert d(text="Start collection").wait(timeout=10)
    folder=await_value(lambda:shell("run-as",PKG,"ls","files/sweeps").splitlines()[-1])
    def metadata():
        return json.loads(shell("run-as",PKG,"cat","files/sweeps/"+folder+"/session.json"))
    final=await_value(lambda:(m if (m:=metadata()).get("sha256") else None),70)
    assert final["run"]==run
    with zipfile.ZipFile(io.BytesIO(blob:=adb("exec-out","run-as",PKG,"cat","files/sweeps/"+folder+"/evidence.zip"))) as z:
        assert z.testzip() is None and hashlib.sha256(blob).hexdigest()==final["sha256"]
        for line in z.read("SHA256SUMS").decode().splitlines():
            digest,path=line.split("  ",1);assert hashlib.sha256(z.read(path)).hexdigest()==digest
        obs=[json.loads(x) for x in z.read("observations.jsonl").splitlines()]
        events=z.read("receiver-events.jsonl").splitlines()
        health = [e for e in map(json.loads, events)
                  if e["kind"] == "receipt" and e["row"].get("state") == "sweep_health"]
        assert health and all(e["row"]["at"] == e["t"] and e["row"]["version"] == 1
                              and e["row"]["sources"] for e in health)
        assert all(e["row"]["anchor"] in e["row"]["sources"] and
                   "addr" not in json.dumps(e["row"]) for e in health)
        assert set(keys)<=set(x["k"] for x in obs) and all(x["sid"]!="unrelated" for x in obs)
        fixture_rows=[o["row"] for o in obs if o["k"] in keys]
        assert len(fixture_rows)==45 and all(o["metadata"]["test_marker"]=="unmodified public fixture" for o in fixture_rows)
        membership="(SELECT substr(name,53) FROM receipt WHERE name LIKE "+quoted("coverage-owner/"+run+"/%")+")"
        assert len(obs)==final["counts"]["observations"]==int(sql("SELECT count(*) FROM observation WHERE sid IN "+membership))
        assert len(events)==final["counts"]["receiver_events"]==int(sql("SELECT count(*) FROM session_event WHERE sid IN "+membership))
    click("Saved");d(textStartsWith=folder).click(timeout=10);click("Export complete ZIP")
    filename="sweep-gui-"+run+".zip"
    d(className="android.widget.EditText").set_text(filename);click("Save")
    assert d(text="Export verified").wait(timeout=25)
    click("Done");shell("am","force-stop",SWEEP);shell("am","force-stop",PKG);shell("am","start","-n",COMP)
    click("Saved");d(textStartsWith=folder).click(timeout=12);click("Browse readings")
    assert await_value(fixture_visible,15)
    print("PASS Android 13: signature gate, timing editor, one-touch start, navigation, fresh synthetic radar, paged readings, stop, verified document export, cold readback.")
    print(f"{folder}: {len(obs)} observations, {len(events)} events reconciliation, 45 expected fixtures, unrelated session excluded.")


if __name__=="__main__":
    main()
