"""Exercise held generations, bulk site edits and full mesh history on a disposable Android 13 AVD."""
from pathlib import Path
import json
import os
import re
import subprocess
import sys
import time
from live_radar_emulator import adb, enable_live_ui, launch, pkg, serial, shell, sql
from asset_registry_emulator import wait_for

def run(apk, screenshots):
    assert shell("getprop","ro.kernel.qemu")=="1" and shell("getprop","ro.build.version.sdk")=="33"
    assert int(sql("select count(*) from field_run where state='collecting'"))==0
    before=int(sql("select count(*) from observation"))
    old=sql("pragma user_version")
    assert old in ("9","10")
    assert "Success" in adb("install","-r",apk)
    for permission in ("BLUETOOTH_SCAN","BLUETOOTH_CONNECT","ACCESS_COARSE_LOCATION","ACCESS_FINE_LOCATION","POST_NOTIFICATIONS"):
        shell("pm","grant",pkg,"android.permission."+permission)
    shell("am","force-stop",pkg);shell("input","keyevent","KEYCODE_WAKEUP");shell("wm","dismiss-keyguard");launch()
    ui=enable_live_ui()
    wait_for(lambda:sql("pragma user_version")=="10")
    assert int(sql("select count(*) from observation"))>=before
    print("In-place migration from schema",old,"kept",before,"or more observation rows.",flush=True)
    stamp=int(time.time()*1000)
    sid=f"{stamp:032x}"
    site="RC413 bench "+str(stamp)
    ids=["02:00:5E:00:53:11","C2:00:5E:00:53:12"]
    node="!7f000013";rx="!7f000010"
    def quote(v):return "'"+str(v).replace("'","''")+"'"
    def insert(row):
        src=row["src"];addr=row["addr"];parts=(src,row["key"],src+"|"+addr+"||"+str(row.get("mhz","")),row["at"],json.dumps(row),row["session"],row["class"],row.get("name",""),0,row.get("rssi",-80),addr.upper())
        sql("INSERT INTO observation(src,k,identity,t,row,sid,category,nickname,screen,signal,radio_addr) VALUES("+",".join(map(quote,parts))+")")
    def click(label):
        obj=ui(textMatches="(?i)"+re.escape(label))
        for step in range(12):
            if obj.wait(timeout=.4):
                rect=obj.info["visibleBounds"]
                if rect["bottom"]>rect["top"] and rect["right"]>rect["left"]:
                    obj.click();time.sleep(.2);return
            if step in (1,2,3):ui.swipe_ext("down",scale=.75)
            elif step>=4:ui.swipe_ext("up",scale=.65)
        raise AssertionError("Missing control "+label)
    def home():
        shell("am","force-stop",pkg);launch();assert ui(description="Home tab").wait(timeout=10)
    def shot(name):
        screenshots.mkdir(parents=True,exist_ok=True)
        (screenshots/(name+".png")).write_bytes(subprocess.check_output(["adb","-s",serial,"exec-out","screencap","-p"]))
    def field(label,s):
        o=ui(description=label,className="android.widget.EditText")
        if not o.exists:o=ui(className="android.widget.EditText")
        o.set_text(s);ui.press("back")
    assert ui(description="Home tab").wait(timeout=10)
    ref=int(sql("INSERT INTO site_reference(site,name,origin) VALUES("+quote(site)+",'Exact interfaces','operator');SELECT last_insert_rowid()"))
    for i,(src,addr,kind) in enumerate([("Android Wi-Fi",ids[0],"platform_update"),("Bluetooth LE",ids[1],"advertisement")]):
        insert(dict(src=src,addr=addr,at=stamp,key=sid+"/"+str(i),session=sid,name="RC413 bench "+str(i),rssi=-48-i,**{"class":kind}))
    click("Baseline Manager");click("Select site");ui(textStartsWith=site).click();click("Import saved survey")
    assert ui(text="Saved survey candidates").wait(timeout=6)
    # Find the candidate by start time and the two measured sources.
    matches=ui(textMatches=r"(?s).*Android Wi-Fi.*Bluetooth LE.*|.*Bluetooth LE.*Android Wi-Fi.*")
    assert matches.exists;matches[0].click()
    for a in ids:
        cb=ui(textContains=a,className="android.widget.CheckBox")
        assert cb.wait(timeout=5);cb.click()
    click("Review additions");assert ui(text="Review site changes").wait(timeout=4)
    shot("baseline-review");click("Confirm 2 changes");wait_for(lambda:sql("select count(*) from site_expectation where ref="+str(ref))=="2")
    assert sql("select count(*) from site_revision where ref="+str(ref))=="0"
    shot("baseline-manager")
    home();click("Baseline Manager");assert ui(textContains=site).wait(timeout=5);assert ui(textContains="2 expectations").exists
    click("Undo latest membership edit");click("Confirm 2 changes");wait_for(lambda:sql("select count(*) from site_expectation where ref="+str(ref))=="0")
    print("Two reviewed interfaces committed atomically, survived a cold restart and were undone. Frozen revision count remained zero.",flush=True)
    home()
    # The bulk review and cold restart can outlast the BLE freshness window.
    measured = int(shell("date", "+%s")) * 1000 - 500
    for i, (src, addr, kind) in enumerate([("Android Wi-Fi", ids[0], "platform_update"), ("Bluetooth LE", ids[1], "advertisement")]):
        insert(dict(src=src, addr=addr, at=measured, key=sid+"/held/"+str(i), session=sid,
                    name="RC413 bench "+str(i), samples=1, rssi=-48-i, **{"class":kind}))
    click("Open overview")
    def has_current():
        label=ui(textContains="current identities")
        if not label.exists: return False
        match=re.search(r"(\d+) current identities",label.get_text())
        return bool(match and int(match[1])>=2)
    wait_for(has_current)
    click("Hold reading")
    gen=ui(textStartsWith="Sequence ").get_text();seq=int(re.search(r"Sequence (\d+)",gen)[1])
    base=int(re.search(r"(\d+) current identities",ui(textContains="current identities").get_text())[1])
    assert base >= 2
    shot("environment-overview");click("Signal radar");wait_for(lambda:ui(textStartsWith="Sequence "+str(seq)+" ·").exists)
    text=ui(textStartsWith="Sequence "+str(seq)+" ·").get_text();assert str(base)+" current identities (all sources)" in text
    shot("live-shared-state");click("Resume readings")
    print("Radar and overview showed identical held sequence and unfiltered identity count",seq,base,flush=True)
    home()
    cache="!7F000099"
    sql("INSERT OR REPLACE INTO mesh_node VALUES("+",".join(map(quote,(rx,cache,"Synthetic cache","SYN",stamp,"Radio node database")))+")")
    # Older packet rows stay outside the two-minute live classification. Complete-session pagination must reach every one.
    for i in range(132):
        klass=("fresh","fresh","local","mqtt","unverified","historical")[i%6]
        path=("relayed","no_hop_decrement","unknown")[i%3]
        insert(dict(src="LoRa",addr=node,at=stamp-600000+i*1000,key=sid+"/mesh/"+str(i),session=sid,name="Synthetic mesh",rssi=-79,snr=1.25,receiver_node=rx,packet_id=i,hop_start=3,hop_limit=2 if path=="relayed" else 3,path=path,**{"class":klass}))
    click("Mesh workspace");click("Node inventory");assert ui(textContains="Synthetic cache").wait(timeout=7);ui.press("back")
    click("Time window");click("Complete session")
    assert ui(text="Complete mesh session").wait(timeout=5);ui(textContains="132 packets").click()
    wait_for(lambda:ui(textContains="132 journal packets").exists)
    assert ui(textContains="0 fresh received RF").exists
    shot("mesh-workspace")
    for n in range(5):click("Older packets")
    assert ui(textContains="Page 6").wait(timeout=7)
    print("Read all six pages of a 132-packet session, retained cached node names and kept historical traffic outside fresh RF totals.",flush=True)
    home();assert sql("PRAGMA integrity_check")=="ok"
if __name__=="__main__":
    run(Path(sys.argv[1]).resolve(),Path(sys.argv[2]))
