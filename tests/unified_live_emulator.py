"""Production Live flow on an explicitly selected disposable emulator, using virtual radios."""
import argparse
from pathlib import Path
import re
import subprocess
import sys
import time
import uuid

from live_radar_emulator import adb, shell, tree, tap, launch, sql, pkg, serial, enable_live_ui

BLE = "C2:00:5E:00:53:A1"
PEER = "C2:00:5E:00:53:A2"

def find(predicate, timeout=12):
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        for node in tree():
            if predicate(node): return node
        time.sleep(.2)
    raise AssertionError("Expected visible UI node did not arrive")

def press(node):
    x,y,r,b=map(int,re.findall(r"-?\d+",node.get("bounds","")))
    assert x<r and y<b
    shell("input","tap",(x+r)//2,(y+b)//2)
    time.sleep(.25)

def point(radio,addr=None):
    return find(lambda n: n.get("content-desc","").startswith("Radar point · "+radio+" · ") and
                (addr is None or addr in n.get("content-desc","")),22)

def hit(radio,addr):
    press(point(radio,addr))
    time.sleep(.3)
    choices=[n for n in tree() if n.get("text","").startswith(addr+" · ")]
    if choices: press(choices[0])
    find(lambda n:n.get("text")=="Open signal locator" or n.get("text")=="Add to site baseline"
         or n.get("text")=="Remove from site baseline")

def entry(ui,desc,text):
    edit=ui(description=desc,className="android.widget.EditText")
    edit.set_text(text,timeout=5)

def expect_value(query,expected):
    for _ in range(18):
        if sql(query)==expected:return
        time.sleep(.25)
    raise AssertionError("Unexpected database state: "+query)

def main():
    parser=argparse.ArgumentParser()
    parser.add_argument("apk",type=Path)
    parser.add_argument("--screens",type=Path)
    args=parser.parse_args()
    assert shell("getprop","ro.kernel.qemu")=="1" and shell("getprop","ro.build.version.sdk")=="33"
    assert "Success" in adb("install","-r",args.apk.resolve())
    assert shell("pm","clear",pkg)=="Success"  # Only the debug package on a disposable emulator.
    ui=enable_live_ui()
    for perm in ("BLUETOOTH_SCAN","BLUETOOTH_CONNECT","ACCESS_COARSE_LOCATION","ACCESS_FINE_LOCATION"):
        shell("pm","grant",pkg,"android.permission."+perm)
    shell("input","keyevent","KEYCODE_WAKEUP");shell("wm","dismiss-keyguard")
    shell("am","force-stop",pkg);launch();tap("Live tab")
    # Own regular foreground BLE discovery for this emulator. Other platform scanners
    # may have stopped. This setting is changed through the same graphical control.
    option=ui(textStartsWith="Bluetooth listen only")
    for _ in range(4):
        tap("View options",scroll=True)
        if option.wait(timeout=2):break
    if option.info["checked"]:option.click()
    tap("Apply")
    time.sleep(.4)
    shell("input","swipe",500,650,500,1830,220)
    test_id=str(uuid.uuid4());tag=test_id[:5]
    name="Bench receiver "+tag;ap_name="Bench access point "+tag
    # Seed an existing physical-asset record in this isolated instrument and a
    # read-only native baseline receipt, so actions target existing records.
    sql(f"insert into asset values('{test_id}','{name}')")
    sql(f"insert into site_reference(site,name,origin) values('Bench','Window {tag}','native')")
    keep="02:00:5E:00:53:EE"
    sql(f"insert into site_expectation select id,'wifi','{keep}',1,1 from site_reference where name='Window {tag}'")
    def snap(label):
        if args.screens:
            args.screens.mkdir(exist_ok=True,parents=True)
            (args.screens/(label+".png")).write_bytes(subprocess.check_output(["adb","-s",serial,"exec-out","screencap","-p"]))
    with subprocess.Popen([sys.executable,str(Path(__file__).with_name("guided_beacon_emulator.py")),
                           "--emulator-transmitter",BLE,PEER],stdin=subprocess.PIPE,stdout=subprocess.PIPE,text=True) as tx:
        try:
            assert tx.stdout.readline().strip()=="ready"
            print("Virtual radio ready",flush=True)
            tx.stdin.write("on\n");tx.stdin.flush();assert tx.stdout.readline().strip()=="on"
            point("Bluetooth LE",BLE)
            wifi=point("Android Wi-Fi").get("content-desc").split(" · ")[2]
            snap("01-unified-live");print("Both sources plotted",flush=True)
            hit("Bluetooth LE",BLE);snap("02-bluetooth-point")
            tap("Add to existing device");tap(name,scroll=True)
            entry(ui,"Supporting evidence, such as an owned label or inventory record","Controlled emulator advertiser with exact fixture address")
            tap("Save assignment")
            expect_value("select count(*) from asset_identity where protocol='ble' and asset_id='"+test_id+"'","1")
            tap("Back to radar")
            assert name in point("Bluetooth LE",BLE).get("content-desc")
            tap("Expand radar",scroll=True)
            hit("Android Wi-Fi",wifi);tap("Register as new device")
            entry(ui,"Friendly equipment name",ap_name)
            entry(ui,"Supporting evidence, such as an owned label or inventory record","Isolated Android emulator access point")
            tap("Save assignment");tap("Back to radar")
            assert ap_name in point("Android Wi-Fi",wifi).get("content-desc")
            hit("Android Wi-Fi",wifi)
            tap("Add to site baseline");tap("Bench / Window "+tag,prefix=True)
            tap("Add to baseline");find(lambda n:n.get("text")=="Remove from site baseline")
            snap("03-site-expectation");tap("Back to radar")
            assert "expected here" in point("Android Wi-Fi",wifi).get("content-desc")
            snap("04-expanded-live");tap("Back")
            tap("Home tab");shell("am","force-stop",pkg);launch();tap("Live tab")
            assert name in point("Bluetooth LE",BLE).get("content-desc")
            # Global platform cooldown can delay the first verified managed scan.
            if not any(n.get("content-desc","").startswith("Radar point · Android Wi-Fi") for n in tree()):
                time.sleep(36);tap("Scan nearby Wi-Fi",scroll=True);shell("input","swipe",500,650,500,1830,220)
            assert ap_name in point("Android Wi-Fi",wifi).get("content-desc")
            hit("Android Wi-Fi",wifi);tap("Remove from site baseline");tap("Remove from baseline");tap("Back to radar")
            assert "expected here" not in point("Android Wi-Fi",wifi).get("content-desc")
            expect_value("select count(*) from site_expectation where addr='"+keep+"'","1")
            hit("Bluetooth LE",BLE);tap("Remove device association");tap("Remove association");tap("Back to radar")
            hit("Bluetooth LE",BLE);tap("Mark as familiar");tap("Back to radar")
            assert "Familiar" in point("Bluetooth LE",BLE).get("content-desc")
            print("PASS real Android callbacks from virtual BLE and Wi-Fi, compact and expanded point taps, immediate naming, scoped reference add/remove, relaunch and independent familiarity",flush=True)
        finally:
            tx.stdin.write("exit\n");tx.stdin.flush()
            tx.wait(timeout=12)

if __name__=="__main__": main()
