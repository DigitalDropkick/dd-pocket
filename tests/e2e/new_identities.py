"""Review exact first sightings alongside recorded, cached, enrolled and local-client fixtures."""
import json
from pathlib import Path
import re
import sys
import time
import uuid
import xml.etree.ElementTree as ET

sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from asset_registry_emulator import wait_for
from live_radar_emulator import adb, enable_live_ui, launch, pkg, selected_site, shell, sql


def run(apk):
    ui = enable_live_ui()
    assert shell("getprop","ro.kernel.qemu")=="1" and pkg.endswith(".debug") and shell("getprop","ro.build.version.sdk")=="33"
    assert "Success" in adb("install","-r",apk)
    assert shell("pm","clear",pkg)=="Success"
    shell("input","keyevent","KEYCODE_WAKEUP")
    shell("wm","dismiss-keyguard")
    launch()
    assert ui(description="Home tab").wait(timeout=12)

    def click(text):
        selector={"textMatches":"(?i)"+re.escape(text)}
        if not ui(**selector).wait(timeout=.4): ui(scrollable=True).scroll.to(**selector)
        ui(**selector).click(timeout=8)

    def observe(src, address, at, category, archived_class=None):
        key = uuid.uuid4().hex
        raw = dict(src=src,key=key,addr=address,at=at,rssi=-54,mhz=2412,samples=1,
                   name="Bench radio", **{"class":category})
        if archived_class: raw["recorded_class"] = archived_class
        vals=[src,key,src+"|"+address+"||2412",at,json.dumps(raw),"bench-review",category,-54,address]
        sql("INSERT INTO observation(src,k,identity,t,row,sid,category,signal,radio_addr) VALUES("+
            ",".join("'"+str(v).replace("'","''")+"'" for v in vals)+")")

    known, old, familiar, fresh, cached, expected, native = ["02:00:5E:00:77:%02X"%i for i in range(7)]
    now=int(shell("date","+%s"))*1000
    sql("INSERT INTO asset VALUES('bench','Bench equipment')")
    for proto,addr in [("wifi",known),("network_client",fresh)]:
        sql("INSERT INTO asset_identity VALUES('%s','%s','bench','verified','','confirmed bench')"%(proto,addr))
    sql("INSERT INTO familiar_identity VALUES('wifi','%s','Family device','Bench family')"%familiar)
    # Only canonical sites are selectable on this fresh, disposable AVD.
    ref=sql("SELECT id FROM site_reference WHERE origin='canonical' AND site='car'")
    assert ref.isdecimal()
    sql("INSERT INTO site_expectation VALUES(%s,'wifi','%s',10,10)"%(ref,expected))
    click("Baseline Manager")
    click("Select site")
    chooser = ui(resourceId="android:id/select_dialog_listview")
    assert chooser.wait(timeout=8)
    chooser.child(textMatches="(?i)^Car(?:$| · .*)").click(timeout=8)
    assert chooser.wait_gone(timeout=8)
    wait_for(lambda: selected_site() == int(ref), 8)
    shell("input","keyevent","KEYCODE_BACK")
    observe("Native Wi-Fi",old,now-9*3600000,"beacon")
    observe("Android Wi-Fi",cached,now-8*3600000,"platform_cache")
    observe("Android Wi-Fi",native,now-8*3600000,"platform_update")
    mesh_mqtt, mesh_rf = "!00112233", "!00112234"
    observe("LoRa",mesh_mqtt,now-8*3600000,"historical_import","mqtt")
    observe("LoRa",mesh_rf,now-8*3600000,"historical_import","fresh")
    shell("am","force-stop",pkg); launch()
    assert ui(description="Live tab").wait(timeout=8)
    ui(description="Live tab").click()
    assert ui(textMatches="(?i)^Expand radar$").wait(timeout=10), "Live radar did not open"
    time.sleep(.7)
    at=int(shell("date","+%s%3N"))
    for addr in [known,old,familiar,fresh,cached,expected]:
        observe("Android Wi-Fi",addr,at,"platform_update")
    observe("Native Wi-Fi",native,at,"beacon")
    for node in (mesh_mqtt, mesh_rf):
        observe("LoRa",node,at,"fresh")
    review=ui(textStartsWith="Review new identities")
    if not review.wait(timeout=6): ui(scrollable=True).scroll.to(textStartsWith="Review new identities")
    review.click(timeout=8)
    assert ui(text="New to saved history").wait(timeout=6)
    assert ui(textContains=fresh).wait(timeout=4)
    listed=[n.attrib.get("text","") for n in ET.fromstring(ui.dump_hierarchy()).iter("node")]
    assert all(any(addr in v for v in listed) for addr in [fresh,cached,mesh_mqtt]), listed
    assert all(not any(addr in v for v in listed) for addr in [known,old,familiar,expected,native,mesh_rf]), listed
    ui(textContains=fresh).click()
    if not ui(textContains="No earlier saved measurement").wait(timeout=1):
        ui(scrollable=True).scroll.to(textContains="No earlier saved measurement")
    assert ui(textContains="No earlier saved measurement").wait(timeout=8)
    click("Classify device")
    click("Save classification")
    wait_for(lambda:sql("SELECT count(*) FROM familiar_identity WHERE addr='%s'"%fresh)=="1")
    assert ui(textMatches="(?i)back to radar").wait(timeout=8)
    click("Back to radar")
    if not review.wait(timeout=1): ui(scrollable=True).scroll.to(textStartsWith="Review new identities")
    review.click(timeout=7)
    assert ui(text="New to saved history").wait(timeout=6)
    assert ui(textContains=cached).wait(timeout=4) and not ui(textContains=fresh).exists
    assert sql("SELECT count(*) FROM asset_identity")=="2"
    shell("am","force-stop",pkg); launch()
    assert ui(description="Home tab").wait(timeout=8)
    assert sql("SELECT relationship FROM familiar_identity WHERE addr='%s'"%fresh)=="Familiar"
    print("Review excluded known, familiar, expected and earlier exact BSSIDs, ignored cached-only history and a client MAC match, and removed the newly classified identity immediately. Classification survived restart.")

if __name__=="__main__":
    run(str(Path(sys.argv[1]).resolve()))
