"""Exercise opt-in GPS assignment through the UI on a disposable Android 13 emulator."""
import json
from pathlib import Path
import re
import sys
import time

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from live_radar_emulator import adb, enable_live_ui, launch, pkg, shell, sql


def quoted(value):
    return "'" + str(value).replace("'", "''") + "'"


def run(apk):
    assert pkg.endswith(".debug") and shell("getprop", "ro.kernel.qemu") == "1"
    assert shell("getprop", "ro.build.version.sdk") == "33"
    assert "Success" in adb("install", "-r", apk)
    assert shell("pm", "clear", pkg) == "Success"
    for permission in ("ACCESS_COARSE_LOCATION", "ACCESS_FINE_LOCATION", "BLUETOOTH_CONNECT", "BLUETOOTH_SCAN", "POST_NOTIFICATIONS"):
        shell("pm", "grant", pkg, "android.permission." + permission)
    launch()
    ui = enable_live_ui()
    assert ui(description="Home tab").wait(timeout=30)
    def click(label):
        sel={"textMatches":"(?i)^"+re.escape(label)+"$"}
        for _ in range(4):
            if ui(**sel).wait(timeout=1):
                ui(**sel).click(timeout=6)
                return
            scroll=ui(scrollable=True)
            if scroll.wait(timeout=1):scroll.scroll.to(**sel)
        raise AssertionError("Missing "+label)
    def home():
        assert sql("SELECT count(*) FROM field_run WHERE ended IS NULL")=="0"
        shell("am","force-stop",pkg)
        launch()
        ui(description="Home tab").click(timeout=15)
    def workspace():
        home()
        click("Locations / Baselines")
        click("Automatic GPS matching")
    sql("INSERT OR IGNORE INTO site_reference(site,name,origin) VALUES('Home','Controlled reference','local')")
    # The existing Home baseline has no coordinates. Select it inside the cycle that needs it.
    home(); ui(description="Live tab").click(timeout=10)
    click("Coverage cycle")
    click("Choose receiver place")
    click("Home · Set GPS footprint")
    ui(description="Centre latitude").set_text("1.0")
    ui(description="Centre longitude").set_text("1.0")
    ui(description="Centre uncertainty in metres").set_text("1")
    click("Save place")
    assert ui(text="Coverage cycle").wait(timeout=8)
    if not ui(text="Root Wi-Fi footprint · home · 15 m").exists:
        ui(scrollable=True).scroll.to(text="Root Wi-Fi footprint · home · 15 m")
    assert ui(text="Root Wi-Fi footprint · home · 15 m").wait(timeout=8)
    click("Choose receiver place");click("Home · 15 m")
    assert ui(text="Coverage cycle").wait(timeout=8)
    click("Cancel")
    workspace()
    click("Change footprint radius")
    ui(description="Receiver footprint").click(timeout=5);click("25 m");click("Save radius")
    assert ui(textContains="home · 25 m").wait(timeout=8)
    click("Enable for future recordings")
    # The phone's receiver journal never receives these fixtures. Only the isolated debug database does.
    def record(leave):
        home()
        for attempt in range(3):
            click("BLE + Wi-Fi")
            if ui(text="Android observation session").wait(timeout=2):
                break
            # Home's asynchronous recorder summary can move the row just as it becomes visible.
            assert ui(description="Home tab").exists, ui.app_current()
        assert ui(text="Android observation session").exists,ui.app_current()
        if not ui(text="Location · Match saved GPS places").exists:
            ui(scrollable=True).scroll.toBeginning()
        assert ui(text="Location · Match saved GPS places").wait(timeout=8),ui.dump_hierarchy()[:3000]
        ui(description="Duration", className="android.widget.Spinner").click(timeout=6)
        click("30 seconds")
        wifi=ui(text="Managed Android Wi-Fi discovery")
        if wifi.info["checked"]:wifi.click()
        click("Start")
        deadline=time.monotonic()+12
        sid=""
        while time.monotonic()<deadline:
            sid=sql("SELECT id FROM field_run WHERE ended IS NULL AND sources='Bluetooth LE' LIMIT 1")
            if sid:break
            time.sleep(.25)
        assert sid,"BLE recording did not start"
        started=int(sql("SELECT started FROM field_run WHERE id="+quoted(sid)))
        gps="bench-gps-"+sid
        body={"id":gps,"started":started/1000,"ended":(started+31000)/1000,"seconds":31,
              "native":True,"radio":False,"gps":1,"state":"complete","packets":0,"antenna":"bench"}
        sql("INSERT INTO receiver_run(id,started,ended,body) VALUES("+quoted(gps)+","+str(started)+","+str(started+31000)+","+quoted(json.dumps(body))+")")
        for dt in range(-3000, 32000, 3000):
            at=started+dt
            fix={"lat":1.02 if leave and dt==9000 else 1.0,"lon":1.0,"accuracy_m":3,"time":at/1000,"provider":"gps","mock":False}
            sql("INSERT INTO session_event(sid,kind,t,row) VALUES("+",".join(map(quoted,(gps,"fix",at,json.dumps(fix))))+")")
        for dt in (1500,20000):
            stamp=started+dt
            address="02:00:5E:00:01:28";key="gps-fixture-"+str(stamp)
            row={"src":"Bluetooth LE","addr":address,"key":key,"at":stamp,"class":"advertisement","rssi":-61}
            sql("INSERT INTO observation(src,k,identity,t,row,sid,category,signal,radio_addr) VALUES("
                +",".join(map(quoted,("Bluetooth LE",key,"Bluetooth LE|"+address+"||0",stamp,json.dumps(row),sid,"advertisement",-61,address)))+")")
        until=time.monotonic()+42;result=""
        while time.monotonic()<until:
            result=sql("SELECT row FROM receipt WHERE name="+quoted("location-gps-result/"+sid))
            if result:break
            time.sleep(.5)
        assert result,"Missing GPS decision at ordinary recording completion"
        return sid,json.loads(result)
    sid,decision=record(False)
    assert decision["outcome"]=="Assigned by receiver GPS" and decision["site"]=="home",decision
    assert decision["rows"]>=2 and decision["fixes"]>=2
    crossing,other=record(True)
    assert other["site"]=="" and "outside" in other["outcome"],other
    q="SELECT row FROM receipt WHERE name LIKE 'inventory-location/v1/%' ORDER BY name"
    revisions=[json.loads(r) for r in sql(q).splitlines()]
    assigns=[e for r in revisions for e in r["changes"] if e["kind"]=="assignment"]
    assert [(x["key"],x["after"]) for x in assigns]==[("survey/"+sid,"home")]
    shell("am","force-stop",pkg)
    home();click("Locations / Baselines");click("Baseline integrity")
    assert ui(textContains="1 surveys with contributing measurements").wait(timeout=15)
    click("Done");click("Notes and revisions");click("Undo last edit");click("Undo revision")
    click("Baseline integrity")
    assert ui(textContains="0 measured journal rows").wait(timeout=15)
    assert int(sql("SELECT count(*) FROM observation WHERE sid IN ("+quoted(sid)+","+quoted(crossing)+")"))>=4
    assert sql("SELECT count(*) FROM site_expectation")=="0"
    print("PASS · two real foreground recording lifecycles on AVD, synthetic GPS and BLE. Home match, boundary-crossing exclusion, cold readback, reversible revision and original records verified.")


if __name__ == "__main__":
    run(str(Path(sys.argv[1]).resolve()))
