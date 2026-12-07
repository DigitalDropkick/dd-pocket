"""Exercise location consolidation in the actual app with disposable source records."""
from pathlib import Path
import json
import re
import sys

sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from live_radar_emulator import adb, enable_live_ui, launch, pkg, shell, sql

def run(apk):
    assert pkg.endswith(".debug") and shell("getprop","ro.kernel.qemu")=="1" and shell("getprop","ro.build.version.sdk")=="33"
    assert "Success" in adb("install","-r",apk)
    assert shell("pm","clear",pkg)=="Success"
    launch()
    ui=enable_live_ui()
    def action(label):
        selector={"textMatches":"(?i)^"+re.escape(label)+"$"}
        target=ui(**selector)
        if not target.wait(timeout=1):
            scroll=ui(scrollable=True)
            if scroll.exists: scroll.scroll.to(**selector)
        target.click(timeout=10)
    def home():
        shell("am","force-stop",pkg);launch()
        ui(description="Home tab").click(timeout=20)
        action("Locations / Baselines")
        assert ui(text="Select location").wait(timeout=20)
    assert ui(description="Home tab").wait(timeout=20)
    q=lambda x:"'"+str(x).replace("'","''")+"'"
    for site,ref in [("Home","First"),("home","Second"),("Acceptance","Original"),("Car","Travel")]:
        sql("INSERT INTO site_reference(site,name,origin) VALUES("+q(site)+","+q(ref)+",'local')")
    for sid,site in [("first","Home"),("accepted","Acceptance"),("driving","Car"),("unknown","")]:
        stamp=1800000000000
        row={"src":"Bluetooth LE","class":"advertisement","addr":"02:00:5E:00:00:01","rssi":-50,"at":stamp,"key":sid}
        sql("INSERT INTO observation(src,k,identity,t,row,sid,category,signal,radio_addr) VALUES("+",".join(map(q,[row["src"],sid,"ble-fixture",stamp,json.dumps(row),sid,row["class"],-50,row["addr"]]))+")")
        if site:
            sql("INSERT INTO site_survey SELECT id,"+q(sid)+",1 FROM site_reference WHERE site="+q(site))
    sql("INSERT INTO site_expectation SELECT id,'ble','02:00:5E:00:00:02',1,1 FROM site_reference WHERE site='Acceptance'")
    counts="SELECT (SELECT COUNT(*) FROM observation),(SELECT COUNT(*) FROM site_survey),(SELECT COUNT(*) FROM site_expectation),(SELECT COUNT(*) FROM site_reference)"
    before=sql(counts)
    assert before=="4|3|1|4", before
    home()
    action("Consolidate locations into Home")
    action("Acceptance");action("Review")
    assert ui(textContains="1 additional catalog items · 1 eligible measurement rows").wait(timeout=8)
    action("Group into Home")
    assert ui(text="Select location").wait(timeout=20)
    action("Baseline integrity")
    assert ui(textContains="2 measured journal rows").wait(timeout=8)
    action("Done");action("Select location")
    assert ui(textMatches="(?i)^home$").wait(timeout=8) and ui(textMatches="(?i)^car$").exists
    assert not ui(text="Acceptance").exists
    action("Back");action("Trusted references");action("Select site")
    assert ui(textMatches="(?i)^home · 3 saved references$").wait(timeout=8)
    assert ui(textStartsWith="Car / Travel").exists
    ui(textMatches="(?i)^home · 3 saved references$").click()
    assert ui(textContains="original site Acceptance").wait(timeout=8)
    assert ui(textContains="First").exists and ui(textContains="Second").exists
    home();action("Baseline integrity")
    assert ui(textContains="2 measured journal rows").wait(timeout=8)
    action("Done");action("Notes and revisions");action("Undo last edit");action("Undo revision")
    assert ui(text="Select location").wait(timeout=20)
    action("Baseline integrity");assert ui(textContains="1 measured journal rows").wait(timeout=8)
    action("Done");action("Select location");assert ui(text="Acceptance").wait(timeout=8)
    assert sql(counts)==before and sql("PRAGMA quick_check")=="ok"
    receipts=[json.loads(s) for s in sql("SELECT row FROM receipt WHERE name LIKE 'inventory-location/v1/%' ORDER BY name").splitlines()]
    assert [r["changes"][0]["after_group"] for r in receipts]==["home",""]
    print("PASS · reviewed Home grouping, both pickers, cold launch, independent raw and source-reference counts, protected Car, unassigned retention and undo.")

if __name__=="__main__":
    run(str(Path(sys.argv[1]).resolve()))
