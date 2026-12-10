"""Exercise the production saved-result screens on a disposable API 33 emulator with a synthetic cached index."""
import argparse
import hashlib
import json
import re
import struct
import subprocess
import time
import xml.etree.ElementTree as ET
import zipfile
from io import BytesIO
from pathlib import Path

from live_radar_emulator import adb, enable_live_ui, launch, pkg, serial, shell
from saved_results import SavedResults
from asset_registry_emulator import saved_document


def stage():
    # Use the actual installed Termux helper on the host to prepare and hash each synthetic report.
    fixture=SavedResults()
    fixture.setUp()
    try:
        for i in range(1,5):
            fixture.survey(i,"quiet-fixture")
        fixture.run_tool("bash",fixture.bin/"monbaseline","create","quiet-fixture","Bench-reference",
                         "--count","3","--holdout-id","4","--training-ids","1","2","3","--approve")
        directory=fixture.home/"fieldcaptures"
        directory.mkdir()
        capture=directory/"empty-bench.pcap"
        capture.write_bytes(struct.pack("<IHHIIII",0xa1b2c3d4,2,4,0,0,65535,127))
        file=fixture.request("catalog")["file"]
        items=json.loads((fixture.published/file).read_text())["items"]
        prefs=ET.Element("map")
        ET.SubElement(prefs,"string",name="catalog").text=file
        def write(path,raw):
            subprocess.run(["adb","-s",serial,"shell","-T","run-as",pkg,"tee",path],input=raw,stdout=subprocess.DEVNULL,check=True)
        shell("run-as",pkg,"mkdir","-p","cache/saved-results","shared_prefs")
        for item in items:
            name=fixture.request("detail",item["id"])["file"]
            write("cache/saved-results/"+name,(fixture.published/name).read_bytes())
            ET.SubElement(prefs,"string",name="view."+item["id"]).text=name
        write("cache/saved-results/"+file,(fixture.published/file).read_bytes())
        write("shared_prefs/saved-result-library.xml",ET.tostring(prefs,encoding="utf-8",xml_declaration=True))
    finally:fixture.doCleanups()


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk",type=Path)
    parser.add_argument("--screens",type=Path)
    parser.add_argument("--termux-fixture",type=Path)
    args=parser.parse_args()
    assert shell("getprop","ro.kernel.qemu")=="1" and shell("getprop","ro.build.version.sdk")=="33"
    assert "Success" in adb("install","-r",args.apk.resolve())
    shell("am","force-stop",pkg)
    stage()
    ui=enable_live_ui()
    shell("input","keyevent","KEYCODE_WAKEUP")
    shell("wm","dismiss-keyguard")
    launch()
    bench_id="e"*32
    assert ui(description="Home tab").wait(timeout=10)
    for _ in range(30):
        if shell("run-as",pkg,"sh","-c","test -f databases/rf-field-v1.db && echo ready || true")=="ready":break
        time.sleep(.2)
    sql=("INSERT OR REPLACE INTO field_run(id,started,duration,sources,state,ended,measured) VALUES "
         f"('{bench_id}',1700000000000,30,'Bench Bluetooth','completed',1700000030000,1); "
         f"DELETE FROM session_event WHERE sid='{bench_id}'; "
         "INSERT INTO session_event(sid,kind,t,row) VALUES "
         f"""('{bench_id}','scanner',1700000000000,'{{"name":"Synthetic scanner","state":"closed"}}')""")
    shell("run-as",pkg,"sqlite3","databases/rf-field-v1.db",sql)
    def tap(text):
        target=ui(textMatches="(?i)"+re.escape(text))
        if not target.wait(timeout=1):ui(scrollable=True).scroll.to(textMatches="(?i)"+re.escape(text))
        target.click(timeout=4)
    def expect(text):
        assert ui(textContains=text).wait(timeout=6),text
    def image(name):
        if args.screens:
            args.screens.mkdir(exist_ok=True,parents=True)
            (args.screens/(name+".png")).write_bytes(subprocess.check_output(["adb","-s",serial,"exec-out","screencap","-p"]))
    assert ui(description="Evidence tab").wait(timeout=8)
    ui(description="Evidence tab").click()
    tap("PCAP analysis")
    expect("empty-bench.pcap");tap("empty-bench.pcap")
    expect("Insufficient observations")
    image("pcap")
    shell("input","keyevent","KEYCODE_BACK");shell("input","keyevent","KEYCODE_BACK")
    tap("Site history");expect("No imported surveys")
    tap("Site · home");tap("quiet-fixture")
    expect("1/2 frequencies")
    tap("20260204-120000-Bench");expect("1 AP/frequency observations")
    image("root-survey")
    shell("input","keyevent","KEYCODE_BACK");shell("input","keyevent","KEYCODE_BACK")
    tap("Frozen baselines");expect("No frozen reference named normal")
    tap("Site · home");tap("quiet-fixture");tap("Bench-reference")
    expect("comparison survey 4");image("reference")
    shell("input","keyevent","KEYCODE_BACK");shell("input","keyevent","KEYCODE_BACK")
    tap("Saved results");expect("Export all saved results");image("library")
    tap("Bench Bluetooth");expect("1 retained rows");expect("Synthetic scanner")
    shell("input","keyevent","KEYCODE_BACK")
    tap("Export all saved results")
    linked=ui(text="Include Termux results")
    if linked.info["checked"]:linked.click()
    tap("Create ZIP")
    assert ui(resourceId="com.android.documentsui:id/action_menu_select").wait(timeout=6) or ui(textMatches="(?i)save").exists
    filename = ui(className="android.widget.EditText").get_text()
    assert re.fullmatch(r"DD-Pocket-results-[0-9]+(?:\.zip)?",filename)
    ui(textMatches="(?i)save").click()
    expect("Local export verified with SHA-256")
    path=saved_document(filename if filename.endswith(".zip") else filename+".zip")
    raw=subprocess.check_output(["adb","-s",serial,"exec-out","cat",path])
    with zipfile.ZipFile(BytesIO(raw)) as z:
        m=json.loads(z.read("manifest.json"))
        assert m["termux_results_included"] is False
        assert m["session_event"]>=1 and m["field_run"]>=1
        assert any(json.loads(line)["row"].get("name")=="Synthetic scanner" for line in z.read("android/session_event.jsonl").splitlines())
        for line in z.read("SHA256SUMS").decode().splitlines():
            sha,name=line.split("  ",1)
            assert hashlib.sha256(z.read(name)).hexdigest()==sha
    termux=args.termux_fixture
    if termux:
        # Optional real document provider on a dedicated emulator. No Termux on a physical serial.
        assert "Success" in adb("install","-r",termux.resolve())
        shell("run-as","com.termux","mkdir","-p","files/home/DD-Pocket-Reports")
        tap("Connect saved Termux results")
        # Android may remember a writable subfolder from a previous export.
        # Select the named provider and folder even when "Use this folder" is enabled.
        drawer=ui(descriptionMatches="(?i)show roots|open navigation drawer")
        drawer.click(timeout=8)
        tap("Termux");tap("DD-Pocket-Reports")
        tap("Use this folder");tap("Allow")
        def retained():
            sections=shell("dumpsys","activity","permissions").split("UriPermission{")[1:]
            return any("com.termux.documents/tree/" in block.splitlines()[0] and "DD-Pocket-Reports" in block.splitlines()[0]
                       and "targetPkg="+pkg in block and "persisted=0x1 " in block for block in sections)
        for _ in range(20):
            if retained():break
            time.sleep(.15)
        assert retained(), "Expected read-only persisted grant for the exact Termux folder"
        print("PASS real Android picker and persistent scoped Termux documents grant.")
    print("PASS actual Evidence navigation, cached parser result, site-specific history, coverage, frozen comparison, and SAF ZIP export with readback on API 33.")

if __name__=="__main__":main()
