"""A disposable API 33 GUI test of typed confirmation, live Find, plan samples and cold readback."""
import json
import os
from pathlib import Path
import re
import sys
import time
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from live_radar_emulator import adb, enable_live_ui, launch, pkg, shell, sql

def run(apk):
    assert shell("getprop","ro.kernel.qemu")=="1" and shell("getprop","ro.build.version.sdk")=="33" and pkg.endswith(".debug")
    assert "Success" in adb("install","-r",str(Path(apk).resolve()))
    assert shell("pm","clear",pkg)=="Success"
    shell("input","keyevent","KEYCODE_WAKEUP");shell("wm","dismiss-keyguard");shell("cmd","statusbar","collapse")
    launch();u=enable_live_ui()
    for permission in ("BLUETOOTH_SCAN","BLUETOOTH_CONNECT","ACCESS_COARSE_LOCATION","ACCESS_FINE_LOCATION"):
        shell("pm","grant",pkg,"android.permission."+permission)
    u(description="Home tab").click(timeout=15)
    def tap(label,desc=False):
        sel={"description":label} if desc else {"textMatches":"(?i)^"+re.escape(label)+"$"}
        if not u(**sel).wait(timeout=1):
            scroll=u(scrollable=True,className="android.widget.ScrollView")
            if scroll.exists:scroll.scroll.to(**sel)
        u(**sel).click(timeout=7)
    def shot(name):
        output=os.environ.get("DD_POCKET_SYNTHETIC_SCREENSHOTS")
        if output:
            folder=Path(output);folder.mkdir(parents=True,exist_ok=True);u.screenshot(str(folder/(name+".png")))
    def save(btn):
        key=u(resourceId="android:id/button1");assert key.wait(timeout=6),btn
        assert key.get_text().casefold()==btn.casefold(),key.get_text()
        key.click()
    def quote(s):return "'"+str(s).replace("'","''")+"'"
    atom="02:00:5E:00:43:17"
    second="02:00:5E:00:43:18"
    third="02:00:5E:00:43:19"
    proof=json.dumps({"confirmed_at":1700000000000,"note":"Synthetic bench equipment record"})
    sql("INSERT INTO asset VALUES('00000000-0000-4000-a000-000000000124','Studio beacon'); INSERT INTO asset_identity VALUES('ble',"+quote(atom)+",'00000000-0000-4000-a000-000000000124','verified','',"+quote(proof)+"); INSERT INTO familiar_identity VALUES('ble',"+quote(atom)+",'My device','')")
    def seed(changed=False):
        # Device clock, with spaced original timestamps. Never create evidence on a handset.
        now=int(shell("date","+%s"))*1000
        rows=[]
        for addr,src,label,rssi in [(atom,"Bluetooth LE","Studio BLE",-60),(second,"Bluetooth LE","Bench spare",-77),(third,"Android Wi-Fi","Studio AP",-53)]:
            for i in range(12):
                t=now-(11-i)*1000;key=addr+str(t)
                category="advertisement" if src=="Bluetooth LE" else "platform_update"
                record=dict(src=src,addr=addr,name=label,at=t,rssi=rssi+i%2,key=key,samples=1,session="finder-fixture",**{"class":category})
                if changed and addr==second:record["name"]="Changed beacon"
                if src=="Android Wi-Fi":record["ssid_state"]="named"
                rows.append((src,key,src+"|"+addr+"||0",t,json.dumps(record),"finder-fixture",category,record["rssi"],addr))
        sql("INSERT OR IGNORE INTO observation(src,k,identity,t,row,sid,category,signal,radio_addr) VALUES "+",".join("("+",".join(map(quote,r))+")" for r in rows))
    seed();tap("Device ID tab",True)
    assert u(description="Find · Studio beacon").wait(timeout=15),"No verified beacon projected"
    shot("device-id-verified");tap("Find · Studio beacon",True)
    assert u(text="Stable").wait(timeout=12),"No sustained reading in Find"
    shot("find-gauge");tap("Sample this spot")
    u(description="Room or measurement point").set_text("Desk")
    save("Save sample")
    assert u(textContains=" / Desk · ").wait(timeout=6)
    tap("Rooms & floor plan");assert u(textContains="Desk ·").wait(timeout=6)
    tap("Draw room outline");u(description="Room outline name").set_text("Studio")
    save("Save outline");shot("finder-plan")
    tap("Done");tap("Pause display");assert u(text="Paused").wait(timeout=5);tap("Resume display")
    shell("input","keyevent","KEYCODE_BACK")
    if u(text="Signal locator").exists:shell("input","keyevent","KEYCODE_BACK")
    seed()
    u(descriptionStartsWith="To review group").click(timeout=8)
    # The public format or missing-data state precedes a self-reported name.
    spare={"descriptionMatches":r"^Compare record · .+ · advertises Bench spare$"}
    if not u(**spare).wait(timeout=2):
        u(scrollable=True,className="android.widget.ScrollView").scroll.to(**spare)
    assert u(**spare).wait(timeout=8), "Unverified name missing from comparison evidence"
    shot("device-id-review");u(**spare).click(timeout=7)
    field=u(description="Identifier from your device record");field.set_text(atom)
    save("Check match");assert field.exists
    assert sql("SELECT count(*) FROM asset_identity WHERE addr="+quote(second))=="0"
    field.set_text(second.replace(":","-"));save("Check match");tap("Studio beacon")
    tap("This is my device");save("Save verified match")
    end=time.monotonic()+8
    while time.monotonic()<end and sql("SELECT count(*) FROM asset_identity WHERE confidence='verified' AND addr="+quote(second))!="1":time.sleep(.25)
    assert sql("SELECT count(*) FROM asset_identity WHERE asset_id='00000000-0000-4000-a000-000000000124' AND confidence='verified'")=="2"
    assert sql("SELECT relationship FROM familiar_identity WHERE addr="+quote(second))=="My device"
    tap("Live tab",True);tap("Device ID tab",True);seed()
    u(descriptionStartsWith="Verified group").click(timeout=8)
    assert u(textContains="2 exact identities").wait(timeout=12)
    shell("am","force-stop",pkg);launch();seed();tap("Device ID tab",True)
    assert u(textContains="2 exact identities").wait(timeout=15)
    tap("Find · Studio beacon",True);assert u(text="Choose measured interface").wait(timeout=6)
    tap("Cancel")
    seed(changed=True)
    u(descriptionStartsWith="To review group").click(timeout=8)
    assert u(textContains="Verified address · advertised details changed").wait(timeout=12)
    assert sql("SELECT count(*) FROM asset_identity WHERE confidence='verified'")=="2"
    print("PASS enrollment profile contradiction flags an exact claim and preserves registry data.",flush=True)
    print("PASS separate tab, fresh BLE + managed Wi-Fi, exact-match refusal and owner confirmation, two interfaces grouped, cold restart, Find gauge, floor-plan sample and pause.",flush=True)
if __name__=="__main__":run(sys.argv[1])
