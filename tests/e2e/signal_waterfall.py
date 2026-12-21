"""Drive the Android UI using only the explicitly selected disposable API 33 debug application."""
from pathlib import Path
import json
import os
import re
import sys
import time
import xml.etree.ElementTree as ET
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from live_radar_emulator import adb,enable_live_ui,launch,pkg,shell,sql

def quote(x):
    return "'"+str(x).replace("'","''")+"'"

def verify(apk):
    assert pkg.endswith(".debug") and shell("getprop","ro.kernel.qemu")=="1" and shell("getprop","ro.build.version.sdk")=="33"
    assert "Success" in adb("install","-r",str(Path(apk).resolve()))
    assert shell("pm","clear",pkg)=="Success"
    shell("input","keyevent","KEYCODE_WAKEUP");shell("wm","dismiss-keyguard");shell("cmd","statusbar","collapse")
    launch();ui=enable_live_ui()
    for perm in ["BLUETOOTH_SCAN","BLUETOOTH_CONNECT","ACCESS_FINE_LOCATION","ACCESS_COARSE_LOCATION"]:
        shell("pm","grant",pkg,"android.permission."+perm)
    def action(label,desc=False):
        selector={"description":label} if desc else {"textMatches":"(?i)^"+re.escape(label)+"$"}
        for attempt in range(13):
            for n in ET.fromstring(ui.dump_hierarchy()).iter("node"):
                field=n.get("content-desc" if desc else "text","")
                if field.casefold()!=label.casefold():continue
                x,y,r,b=map(int,re.findall(r"\d+",n.get("bounds","")))
                if r>x and b>y and n.get("enabled")=="true":
                    ui.click((r+x)//2,(b+y)//2);return
            if attempt==0:
                sc=ui(scrollable=True,className="android.widget.ScrollView")
                if sc.exists:sc.scroll.to(**selector)
            else:
                w,h=ui.window_size(); y0,y1=(.32,.74) if attempt<6 else (.74,.32)
                ui.swipe(w//2,int(h*y0),w//2,int(h*y1),.25)
            time.sleep(.18)
        raise AssertionError("Missing "+label+" in "+ui.app_current()["activity"])
    def confirm(button):
        target=ui(resourceId="android:id/button1")
        assert target.wait(timeout=8) and target.get_text().casefold()==button.casefold()
        target.click(timeout=8)
        assert target.wait_gone(timeout=5)
    def expect(text):
        target=ui(textContains=text)
        for _ in range(3):
            if target.wait(timeout=1):return
            scroll=ui(scrollable=True,className="android.widget.ScrollView")
            if scroll.exists: scroll.scroll.to(textContains=text)
        assert target.wait(timeout=8),text
    def home():
        shell("am","force-stop",pkg);launch();action("Home tab",True)
    def screen(name):
        out=os.environ.get("DD_POCKET_SYNTHETIC_SCREENSHOTS")
        if out:
            folder=Path(out);folder.mkdir(exist_ok=True,parents=True)
            ui.screenshot(str(folder/(name+".png")))
    def radio_rows(base,historic=False):
        records=[]
        for kind,n,label,series in [
            ("Bluetooth LE",1,"Desk beacon",[-62,-63,-62,-64,-61,-62,-63,-62,-62]),
            ("Bluetooth LE",2,"Bench rise-fall",[-88,-87,-86,-70,-56,-55,-59,-79,-87,-88]),
            ("Android Wi-Fi",3,"Studio AP",[-73,-73,-72,-73,-72,-70,-68]),
        ]:
            addr="02:00:5E:00:00:%02X"%n
            for i,dbm in enumerate(series):
                t=base-(len(series)-1-i)*3000
                code="platform_update" if n==3 else "advertisement"
                sid="synthetic-replay" if historic else "synthetic-live"
                key=sid+"/"+str(n)+"-"+str(i)
                row={"src":kind,"addr":addr,"name":label,"rssi":dbm,"key":key,"at":t,"class":code,"samples":1,"session":sid}
                records.append((kind,key,kind+"|"+addr,t,json.dumps(row),sid,code,dbm,addr))
        return records
    def insert(rows):
        sql("INSERT INTO observation(src,k,identity,t,row,sid,category,signal,radio_addr) VALUES "+",".join("("+",".join(map(quote,r))+")" for r in rows))
    sql("INSERT INTO asset VALUES('bench-map','Bench beacon'); INSERT INTO asset_identity VALUES('ble','02:00:5E:00:00:01','bench-map','verified','','Owner-confirmed synthetic bench fixture'); INSERT INTO familiar_identity VALUES('ble','02:00:5E:00:00:01','My device','Bench beacon')")
    home();action("Equipment map");action("Choose registered equipment");action("Bench beacon")
    for target in ["Bench A","Bench B"]:
        action("Confirm resting spot")
        ui(description="Resting spot name").set_text(target)
        assert ui(description="Resting spot name").get_text()==target
        confirm("Save confirmed spot")
        for _ in range(4):
            if ui(textContains="Last confirmed · "+target).wait(timeout=1):break
            if ui(scrollable=True,className="android.widget.ScrollView").exists:
                ui(scrollable=True,className="android.widget.ScrollView").scroll.to(textContains="Last confirmed · "+target)
        assert ui(textContains="Last confirmed · "+target).wait(timeout=5),sql("select count(*) from receipt where name like 'inventory-equipment-position/%'")
    assert "Bench A → Bench B" in ui.dump_hierarchy()
    screen("equipment-map")
    home();action("Equipment map");action("Choose registered equipment");action("Bench beacon")
    assert ui(textContains="Last confirmed · Bench B").wait(timeout=8)
    action("Withdraw latest position");confirm("Withdraw spot");expect("Last confirmed · Bench A")
    assert sql("select count(*) from receipt where name like 'inventory-equipment-position/v1/%'")=="3"
    # Emulate a separately running GPS journal. All fixes and coordinates below are synthetic.
    gpsid="bench-receiver-route";start=int(time.time()*1000)
    recorder={"id":gpsid,"gps":1,"radio":False,"state":"listening","started":start/1000,"ended":None}
    sql("INSERT INTO receiver_run VALUES("+quote(gpsid)+","+str(start)+",NULL,"+quote(json.dumps(recorder))+")")
    action("Start carrying this equipment");confirm("I am carrying it")
    expect("Carried route active")
    carried=json.loads(sql("select row from receipt where name like 'inventory-equipment-position/%' order by name desc limit 1"))["at"]
    time.sleep(1.1)
    for i in (0,1):
        t=carried+300+i*300
        fix={"time":t/1000,"lat":1.0+i*.0002,"lon":1.0,"accuracy_m":4,"provider":"gps","mock":False}
        sql("INSERT INTO session_event(sid,kind,t,row) VALUES("+",".join(map(quote,[gpsid,"fix",t,json.dumps(fix)]))+")")
    expect("2 displayed fixes")
    action("End carried route")
    expect("Latest carried route")
    # The controls also read the JSON receipt. Close it with the same time as the index.
    ended=int(time.time()*1000)
    recorder.update(ended=ended/1000,state="stopped")
    sql("UPDATE receiver_run SET ended="+str(ended)+",body="+quote(json.dumps(recorder))+" WHERE id="+quote(gpsid))
    assert json.loads(sql("SELECT body FROM receiver_run WHERE ended="+str(ended)+" AND id="+quote(gpsid)))==recorder
    print("PASS operator-declared carried interval and two dated synthetic receiver fixes.",flush=True)
    print("PASS named resting places, graphical room sequence, cold readback and reversible withdrawal.",flush=True)
    home();action("Live tab",True);action("Signal radar")
    action("Signal history window",True);action("15 minutes")
    now=int(shell("date","+%s"))*1000-1000
    insert(radio_rows(now))
    def signal(label):
        return ui(descriptionStartsWith="Signal lane · "+label)
    def reveal_beacon():
        # Android exposes visible lanes only. Selecting a filter scrolls back to its controls.
        for _ in range(12):
            if signal("Bench beacon").exists: break
            ui(scrollable=True,className="android.widget.ScrollView").scroll.to(descriptionStartsWith="Signal lane · Bench beacon")
            time.sleep(.3)
        assert signal("Bench beacon").wait(timeout=12),"Registered bench measurement did not reach the waterfall"
    def choose_filter(label):
        action(label)
        assert ui(textMatches="(?i)^"+re.escape(label)+"$",selected=True).wait(timeout=6),label
    reveal_beacon()
    signal("Bench beacon").click()
    highlighted=ui(descriptionMatches="^Signal lane · Bench beacon.*Highlighted$")
    assert highlighted.wait(timeout=10),"Tapping the trace did not highlight its exact identity"
    highlighted.click(timeout=8)
    assert ui(textContains="02:00:5E:00:00:01").wait(timeout=8)
    shell("input","keyevent","KEYCODE_BACK")
    choose_filter("Hide my devices")
    # Do not mistake an off-screen waterfall for a successful filter.
    ui(scrollable=True,className="android.widget.ScrollView").scroll.to(descriptionStartsWith="Signal lane · ")
    assert ui(descriptionStartsWith="Signal lane · ").wait(timeout=8)
    assert not signal("Bench beacon").exists
    choose_filter("All identities")
    reveal_beacon()
    action("Radar trail duration",True);action("60 seconds")
    ui(scrollable=True,className="android.widget.ScrollView").scroll.to(descriptionStartsWith="Signal lane · Bench beacon")
    screen("live-waterfall")
    auto=shell("settings","get","system","accelerometer_rotation");rotation=shell("settings","get","system","user_rotation")
    shell("settings","put","system","accelerometer_rotation","0")
    shell("settings","put","system","user_rotation","1")
    try:
        assert ui.app_current()["activity"].endswith("AwarenessActivity")
        ui.press("home");time.sleep(.7)
        launch()
        shell("cmd","statusbar","collapse")
        tab=ui(description="Live tab")
        assert tab.wait(timeout=12), "App navigation unavailable after background return"
        if not ui.app_current()["activity"].endswith("AwarenessActivity"):
            tab.click(timeout=6)
        assert ui(packageName=pkg,description="Live tab").wait(timeout=12)
        assert ui.app_current()["activity"].endswith("AwarenessActivity")
    finally:
        shell("settings","put","system","accelerometer_rotation","0");shell("settings","put","system","user_rotation",rotation);shell("settings","put","system","accelerometer_rotation",auto)
    print("PASS radar and waterfall, exact registry link, owner-only filter, window and trail controls, orientation and background return.",flush=True)
    past=now-3600000
    hist=radio_rows(past,True)
    insert(hist)
    before=sql("select count(*) from observation where sid='synthetic-replay'")
    home();action("Replay a session")
    candidates=ui(resourceId="android:id/text1",textContains="26 records")
    assert candidates.wait(timeout=10),"Missing recorded survey"
    # The most recent of two 26-row sessions is the live fixture. The older one is the selected replay.
    candidates[candidates.count-1].click()
    assert ui(textContains="Whole survey · 26 dated records · 26 measured RF rows").wait(timeout=12)
    action("Jump to most active interval");action("Play");action("1×")
    if ui(textMatches="(?i)^pause$").wait(timeout=2):action("Pause")
    action("Rewind 15 s");action("Historical session timeline",True)
    # Focusing the seek bar can scroll the historical timestamp above the viewport.
    replay=ui(textStartsWith="REPLAY ·")
    if not replay.exists:
        ui(scrollable=True,className="android.widget.ScrollView").scroll.toBeginning()
    assert replay.wait(timeout=10)
    assert "receiver/source lanes in retained window" in replay.get_text()
    screen("recorded-survey")
    action("Jump to most active interval")
    assert ui(scrollable=True,className="android.widget.ScrollView").scroll.to(descriptionStartsWith="Signal lane · Bench beacon") or signal("Bench beacon").exists
    signal("Bench beacon").click(timeout=6)
    assert highlighted.wait(timeout=8)
    screen("recorded-waterfall");highlighted.click(timeout=8)
    assert ui(text="Recorded observation").wait(timeout=8)
    assert ui(textContains="02:00:5E:00:00:01").exists
    action("Find replay")
    assert ui(textStartsWith="Find replay · ").wait(timeout=8)
    assert ui(description="Finder replay position").exists
    smallRate=ui(textMatches="(?i)^(1|2|4)×$",className="android.widget.Button")
    assert smallRate.wait(timeout=7); smallRate.click()
    action("Finder replay position",True)
    screen("find-replay")
    shell("input","keyevent","KEYCODE_BACK")
    action("Jump to most active interval")
    if not highlighted.exists:
        ui(scrollable=True,className="android.widget.ScrollView").scroll.to(descriptionStartsWith="Signal lane · Bench beacon")
        if not highlighted.exists:signal("Bench beacon").click()
    highlighted.click(timeout=8)
    action("Explain fields")
    assert ui(textContains="rssi").wait(timeout=5) or ui(scrollable=True).scroll.to(textContains="rssi")
    assert sql("select count(*) from observation where sid='synthetic-replay'")==before
    print("PASS whole-survey independent counts, peak seek, playback, rewind, scrubbing and read-only recorded survey.",flush=True)
if __name__=="__main__":verify(sys.argv[1])
