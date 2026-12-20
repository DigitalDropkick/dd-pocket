"""GUI regression for the API 33 disposable emulator with netsim test advertisers."""
import os
from pathlib import Path
import re
import shlex
import subprocess
import sys
import time
import io
import xml.etree.ElementTree as ET
from PIL import Image, ImageOps

serial = os.environ.get("ANDROID_SERIAL", "")
if not re.fullmatch(r"emulator-[0-9]+", serial):
    raise SystemExit("An explicit disposable emulator is required")
pkg = "com.digitaldropkick.pocket.internal.debug"
live_ui = None

def adb(*args):
    return subprocess.check_output(["adb", "-s", serial, *map(str, args)], timeout=35).decode().strip()

def shell(*args):
    return adb("shell", shlex.join([str(x) for x in args]))

def selected_site():
    """Read the committed reference used by a cold launch, after the UI choice."""
    raw = shell("run-as", pkg, "sh", "-c",
                "if test -f shared_prefs/live-awareness.xml; then cat shared_prefs/live-awareness.xml; fi")
    if not raw:
        return 0
    return int(next((v.get("value") for v in ET.fromstring(raw) if v.get("name") == "reference"), "0"))

def enable_live_ui():
    """Read the current Android view tree even when frequent radio callbacks keep it busy."""
    if shell("getprop", "ro.kernel.qemu") != "1":
        raise RuntimeError("A disposable emulator is required")
    import uiautomator2
    global live_ui
    live_ui = uiautomator2.connect(serial)
    live_ui.jsonrpc.setConfigurator({"waitForIdleTimeout": 0, "waitForSelectorTimeout": 0})
    return live_ui

def tree():
    if live_ui is not None:
        return list(ET.fromstring(live_ui.dump_hierarchy()).iter("node"))
    for attempt in range(4):
        data = adb("exec-out","uiautomator","dump","/dev/tty")
        if "</hierarchy>" in data:
            return list(ET.fromstring(data[data.index("<hierarchy"):data.index("</hierarchy>")+12]).iter("node"))
    raise AssertionError("No accessible foreground screen")

def tap(label, *, scroll=False, prefix=False):
    for attempt in range(9 if scroll else 3):
        nodes = tree()
        for n in nodes:
            if any(v.casefold()==label.casefold() or (prefix and v.casefold().startswith(label.casefold()))
                   for v in (n.get("text",""),n.get("content-desc",""))):
                x,y,r,b=map(int,re.findall(r"\d+",n.get("bounds","")))
                if r>x and b>y:
                    shell("input","tap",(x+r)//2,(y+b)//2)
                    if live_ui is not None: time.sleep(.25)
                    return
        if scroll:
            # Start inside the content area even when the emulator uses a
            # lower pixel density for the same layout.
            if live_ui is not None:
                width, height = live_ui.window_size()
            else:
                width, height = map(int, re.findall(r"(\d+)x(\d+)", shell("wm", "size"))[-1])
            shell("input", "swipe", width//2, height*85//100, width//2, height*38//100, 235)
        elif live_ui is not None: time.sleep(.25)
    raise AssertionError("Missing control: "+label)

def values():
    return [n.get("text","") for n in tree()]

def meters():
    until=time.monotonic()+24
    while time.monotonic()<until:
        for line in values():
            m=re.search(r"Received (\d+).*Eligible (\d+).*Rendered (\d+).*Filtered (\d+)",line)
            if m and int(m[3])>0: return tuple(map(int,m.groups()))
    raise AssertionError("The actual Canvas failed to report visible hits")

def pixels():
    # Accessibility waits for UI idle; a busy 30 s scan can finish before it returns.
    png=subprocess.check_output(["adb","-s",serial,"exec-out","screencap","-p"],timeout=6)
    img=Image.open(io.BytesIO(png)).convert("L")
    pic=ImageOps.autocontrast(ImageOps.invert(img))
    pic.thumbnail((810,1800)); buf=io.BytesIO();pic.save(buf,format="PNG")
    return subprocess.run(["tesseract","stdin","stdout","--psm","6"],input=buf.getvalue(),capture_output=True,check=True).stdout.decode()

def during_scan():
    captures=[]
    end=time.monotonic()+29
    while time.monotonic()<end:
        words=pixels()
        m=re.search(r"Received\s+(\d+).{0,8}Eligible\s+(\d+).{0,8}Rendered\s+(\d+)",words,re.I)
        if m and "scanning" in words.lower() and int(m[3])>0:
            v=tuple(map(int,m.groups()))
            if not captures or v[0]>captures[-1][0]:captures.append(v)
        if len(captures)==2:return captures
        time.sleep(.4)
    raise AssertionError("No two increasing Canvas counters while scanning")

def sql(q):
    # The debug activity can still be committing while a UI assertion reads.
    # Wait inside this SQLite connection, without replaying a write statement.
    return shell("run-as",pkg,"sqlite3","-cmd",".timeout 5000","databases/rf-field-v1.db",q)

def launch():
    shell("am","start","-a","android.intent.action.MAIN","-c","android.intent.category.LAUNCHER",
          "-n",pkg+"/com.digitaldropkick.pocket.DashboardActivity")

def main():
    assert shell("getprop","ro.kernel.qemu")=="1" and shell("getprop","ro.build.version.sdk")=="33"
    assert "Success" in adb("install","-r",Path(sys.argv[1]).resolve())
    for p in ("BLUETOOTH_SCAN","BLUETOOTH_CONNECT","ACCESS_COARSE_LOCATION","ACCESS_FINE_LOCATION"):
        shell("pm","grant",pkg,"android.permission."+p)
    shell("am","force-stop",pkg)
    shell("input","keyevent","KEYCODE_WAKEUP"); shell("wm","dismiss-keyguard"); launch()
    tap("Live tab"); tap("Collection controls",scroll=True); tap("BLE survey and imports",prefix=True,scroll=True)
    tap("Start observation")
    a,b=during_scan()
    tap("Select a radar point",scroll=True)
    pts=[n for n in tree() if "dBm" in n.get("text","") and ("Fresh" in n.get("text","") or "Stale" in n.get("text","") or "BLE " in n.get("text",""))]
    assert pts
    tap(pts[0].get("text"));assert any(x=="RSSI history" for x in values())
    assert any("Advertised company IDs" in x for x in values());tap("Done")
    print("BOUNDED displayed while scanning",a,b,flush=True)
    time.sleep(31)
    assert any("completed" in x.lower() and "saved locally" in x.lower() for x in values())
    shell("input","keyevent","KEYCODE_BACK");tap("Home tab")
    before=sql("SELECT count(*) FROM observation")
    tap("Start passive monitoring")
    shell("cmd","wifi","start-scan")  # Only the disposable emulator supplies a platform update.
    m=meters()
    assert sql("SELECT count(*) FROM observation")==before,"Passive mode wrote survey evidence"
    print("VOLATILE measured platform frame",m,flush=True)
    tap("Stop monitoring",scroll=True)
    tap("Surveys tab");tap("Bluetooth LE",prefix=True);tap("Start collection");tap("Live tab")
    if "Show all sources" in values():tap("Show all sources")
    a=meters();b=meters()
    assert b[0]>a[0] and b[2]>0
    print("SERVICE displayed while running",a,b,flush=True)

if __name__=="__main__": main()
