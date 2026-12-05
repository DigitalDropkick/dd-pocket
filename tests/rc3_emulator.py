"""Capture the synthetic RC3 walkthrough on an explicitly selected disposable emulator."""
import os
import math
import re
import subprocess
import sys
import tempfile
import time
import xml.etree.ElementTree as ET
from pathlib import Path

serial=os.environ.get("ANDROID_SERIAL","")
if not re.fullmatch(r"emulator-[0-9]+",serial):raise SystemExit("Select a disposable Android Emulator with ANDROID_SERIAL")
out=Path(sys.argv[1]);out.mkdir(exist_ok=True,parents=True)
pkg="com.digitaldropkick.pocket.internal.debug"
def adb(*args,raw=False,data=None):
    p=subprocess.run(["adb","-s",serial,*map(str,args)],input=data,stdout=subprocess.PIPE,check=True,timeout=45)
    return p.stdout if raw else p.stdout.decode().strip()
def shell(*args):return adb("shell",*args)
if shell("getprop","ro.kernel.qemu")!="1":raise SystemExit("Android Emulator required")
def nodes():
    for _ in range(3):
        shell("uiautomator","dump","/data/local/tmp/dd-pocket-rc3.xml")
        try:return list(ET.fromstring(adb("exec-out","cat","/data/local/tmp/dd-pocket-rc3.xml")).iter("node"))
        except ET.ParseError:time.sleep(.3)
    raise RuntimeError("Missing accessibility tree")
def find(target,scroll=False,partial=False):
    for i in range(6 if scroll else 1):
        ns=nodes()
        for n in ns:
            fields=(n.get("text",""),n.get("content-desc",""))
            if any((target.casefold() in v.casefold() if partial else target.casefold()==v.casefold()) for v in fields):return n
        if scroll:
            pane=next((n for n in ns if n.get("scrollable")=="true"),None)
            if pane is None:break
            left,top,right,bottom=map(int,re.findall(r"\d+",pane.get("bounds")))
            x=(left+right)//2
            shell("input","swipe",x,top+3*(bottom-top)//4,x,top+(bottom-top)//4,330)
    raise RuntimeError((target,[(n.get("text") or n.get("content-desc")) for n in ns if n.get("text") or n.get("content-desc")]))
def tap(target,scroll=False,partial=False):
    n=find(target,scroll,partial);x,y,r,b=map(int,re.findall(r"\d+",n.get("bounds")))
    shell("input","tap",(x+r)//2,(y+b)//2);time.sleep(.35)
def shot(name): (out/(name+".png")).write_bytes(adb("exec-out","screencap","-p",raw=True))
def launch():shell("am","start","-W","-a","android.intent.action.MAIN","-c","android.intent.category.LAUNCHER","-n",pkg+"/com.digitaldropkick.pocket.DashboardActivity");time.sleep(1.2)
def back():shell("input","keyevent",4);time.sleep(.3)

with tempfile.TemporaryDirectory() as tmp:
    f=Path(tmp)/"fixture.json"
    subprocess.run([sys.executable,Path(__file__).with_name("rf_fixture.py"),f],check=True)
    shell("am","force-stop",pkg)
    shell("run-as",pkg,"mkdir","-p","files")
    adb("shell","-T","run-as",pkg,"tee","files/rf-fixture.json",data=f.read_bytes())
prev_font=shell("settings","get","system","font_scale")
prev_rotation=shell("settings","get","system","user_rotation")
prev_auto=shell("settings","get","system","accelerometer_rotation")
try:
    shell("input","keyevent","KEYCODE_WAKEUP");shell("wm","dismiss-keyguard")
    shell("settings","put","system","font_scale","1.0");shell("settings","put","system","accelerometer_rotation","0");shell("settings","put","system","user_rotation","0")
    launch()
    rc4=any("RC4" in n.get("text","") for n in nodes())
    if rc4:tap("Live tab")
    else:find("SIMULATED  /  RC3")
    find("Signal scope");shot("live")
    bounds=find("Relative RSSI scope.",partial=True).get("bounds");left,top,right,bottom=map(int,re.findall(r"\d+",bounds))
    dp=int(re.findall(r"(\d+)",shell("wm","density"))[-1])/160
    radius=min((right-left)/2-25*dp,(bottom-top)/2-11*dp)
    key="Android Wi-Fi|02:00:01:00:00:00||2412";slot=0
    for c in key:slot=(31*slot+ord(c))&0xffffffff
    angle=(((slot*0x9e3779b9)&0xffffffff)%36000)*math.pi/18000
    shell("input","tap",round((right+left)/2+math.cos(angle)*radius*15/80),round((bottom+top)/2+math.sin(angle)*radius*15/80))
    find("Measured",partial=True);shot("signal-evidence");tap("Done")
    tap("Pause view");find("Resume view");tap("Resume view");tap("All sources");tap("LoRa");find("LoRa");tap("LoRa");tap("All")
    tap("Collection controls");find("Native Wi-Fi",partial=True);shot("radios")
    tap("LoRa / Meshtastic",partial=True);find("!f0000001",partial=True);shot("lora");tap("New survey");find("Antenna label");shot("configure");tap("Cancel")
    if rc4:tap("Receiver map")
    else:tap("Map tab")
    find("Receiver positions and measured coverage");shot("map");tap("RF-correlated receiver fix",True,True);find("Receiver position");shot("position");tap("Done")
    tap("Live tab");tap("Take snapshot");tap("Save snapshot");find("Environmental snapshots");shot("history")
    tap("Take snapshot");tap("Save snapshot");tap("Simulated · ",partial=True);find("Snapshot evidence");shot("snapshot")
    tap("Compare…");tap(" · ",partial=True);find("Snapshot comparison");shot("comparison");tap("Done")
    if rc4:tap("Home tab");tap("System health")
    else:tap("System tab")
    find("Collector health");shot("system")
    tap("Live tab");shell("settings","put","system","font_scale","1.3");shell("settings","put","system","user_rotation","1");time.sleep(1.5)
    find("Live tab");shot("landscape")
    if rc4:tap("Surveys tab");tap("Instrument controls",True)
    else:tap("Radios tab")
    find("Native Wi-Fi",True,True)
    print("PASS six destinations, configuration, filters, pause/resume, GPS detail, snapshots, compare, large text and landscape")
finally:
    for k,v in (("font_scale",prev_font),("user_rotation",prev_rotation),("accelerometer_rotation",prev_auto)):
        if v=="null":shell("settings","delete","system",k)
        else:shell("settings","put","system",k,v)
