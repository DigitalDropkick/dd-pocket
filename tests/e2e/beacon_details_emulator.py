"""Display and drill into real decoder output, using only synthetic input on an identified AVD."""
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
sys.path[:0] = [str(ROOT/"tests"), str(Path(__file__).parent)]
from beacon_fixture import ADDR, HEADER, frame, ie, record
from saved_results import SavedResults
from live_radar_emulator import adb, shell, launch, enable_live_ui, pkg, serial

def main():
    assert shell("getprop","ro.kernel.qemu")=="1" and shell("getprop","ro.build.version.sdk")=="33"
    assert pkg.endswith(".debug")
    assert "Success" in adb("install","-r",Path(sys.argv[1]).resolve())
    shell("am","force-stop",pkg)
    f=SavedResults()
    f.setUp()
    try:
        folder=f.data/"rf-surveys/20260101-010000-Decoder"
        folder.mkdir(parents=True)
        (folder/"coverage.csv").write_text("frequency_mhz,status\n2412,attempted\n")
        (folder/"2412.beacons.pcap").write_bytes(HEADER+record(frame(name=b"",extra=ie(250,b"\x7b\x4e")))+record(frame(name=b"",wps=False)))
        f.run_tool("bash",f.bin/"monreport",folder)
        # Real, hash-named reports from the matched installed backend. Cache them in
        # the debug app to exercise offline reopening without granting external commands.
        catalog=f.request("catalog")["file"]
        rows=json.loads((f.published/catalog).read_bytes())["items"]
        survey=next(r for r in rows if r["kind"]=="beacons")
        files=[(catalog,"catalog"),(f.request("detail",survey["id"])["file"],"view."+survey["id"]),
               (f.request("bssid-history",ADDR)["file"],"view."+ADDR)]
        history=json.loads((f.published/files[-1][0]).read_bytes())["evidence"][0]
        cursor=history["capture_key"]+"@"+str(history["first_frame_offset"])
        files.append((f.request("bssid-frames",ADDR,cursor)["file"],"view."+ADDR+"/"+cursor))
        prefs=ET.Element("map")
        shell("run-as",pkg,"mkdir","-p","cache/saved-results","shared_prefs")
        def put(name,raw):
            subprocess.run(["adb","-s",serial,"shell","-T","run-as",pkg,"tee",name],input=raw,stdout=subprocess.DEVNULL,check=True)
        for name,key in files:
            ET.SubElement(prefs,"string",name=key).text=name
            put("cache/saved-results/"+name,(f.published/name).read_bytes())
        put("shared_prefs/saved-result-library.xml",ET.tostring(prefs,encoding="utf-8",xml_declaration=True))
    finally: f.doCleanups()
    ui=enable_live_ui()
    launch()
    deny=ui(resourceId="com.android.permissioncontroller:id/permission_deny_button")
    if deny.wait(timeout=1): deny.click()
    if not ui(description="Home tab").wait(timeout=2): launch()
    assert ui(description="Evidence tab").wait(timeout=10)
    ui(description="Evidence tab").click()
    def tap(label):
        obj=ui(textMatches="(?i)"+re.escape(label))
        if not obj.wait(timeout=.8) and ui(scrollable=True).exists: ui(scrollable=True).scroll.to(textMatches="(?i)"+re.escape(label))
        obj.click(timeout=5)
    # Wait for the Evidence content to replace Home before looking for its list.
    assert ui(text="Local export queue").wait(timeout=8)
    if ui(scrollable=True).exists: ui(scrollable=True).fling.toBeginning(max_swipes=15)
    for attempt in range(3):
        tap("Root Wi-Fi surveys")
        if ui(textMatches="(?i)choose view").wait(timeout=4): break
        ui(scrollable=True).fling.toBeginning(max_swipes=15)
    assert ui(textMatches="(?i)choose view").wait(timeout=4), "Did not open the saved-surveys activity."
    tap(folder.name)
    tap(ADDR)
    assert ui(textContains="WPS Model · Bench One").wait(timeout=5)
    tap("Analyze BSSID history")
    assert ui(textContains="2 exact-address samples").wait(timeout=8)
    assert ui(textContains="model_name").exists or ui(textContains="model name · Bench One").exists
    tap(folder.name+"/2412.beacons.pcap")
    assert ui(textContains="Element ID → frames").wait(timeout=5)
    tap("Inspect original frames")
    tap("Frame at byte 24")
    assert ui(textContains="IE 250 · Unrecognized element").wait(timeout=6)
    assert ui(textContains="7b4e").exists and ui(textContains="Frame SHA-256").exists
    ui.press("back")
    listen=ui(textMatches="(?i)Listen on this channel")
    if not listen.wait(timeout=.5) and not ui(scrollable=True).scroll.to(textMatches="(?i)Listen on this channel"):
        tap(folder.name+"/2412.beacons.pcap")
    tap("Listen on this channel")
    assert ui(text="Start channel hold").wait(timeout=8)
    print("PASS Android 13 hidden BSSID → WPS history → original frame fields, unknown bytes and digest → supervised hold. Synthetic RF, cached bridge documents.")
if __name__=="__main__":
    main()
