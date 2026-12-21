"""Synthetic saved PCAP and journal regression on a disposable API 33 emulator only."""
from sweep_gui import PKG, SWEEP, COMP, SERIAL, adb, shell, sql, quoted
import hashlib, io, json, shlex, zipfile
import uiautomator2 as u2
from beacon_fixture import ADDR,HEADER,frame,record,ie
if (not SERIAL.startswith("emulator-") or shell("getprop","ro.kernel.qemu") != "1"
        or shell("getprop","ro.build.version.sdk") != "33"
        or not all(x.endswith(".debug") for x in (PKG,SWEEP))):
    raise RuntimeError("Use a disposable Android 13 debug emulator")
sid="e"*32
run="44554455-3311-4211-8122-000000000061"
folder="Survey-000061"
p=frame(extra=ie(250,b"\x7b\x4e")+ie(250,b"\x00")+ie(11,bytes.fromhex("0300800403")))
def z(files):
    b=io.BytesIO()
    with zipfile.ZipFile(b,"w",zipfile.ZIP_DEFLATED) as f:
        for name,data in files.items():f.writestr(name,data)
        f.writestr("SHA256SUMS","".join(hashlib.sha256(v).hexdigest()+"  "+k+"\n" for k,v in files.items()))
    return b.getvalue()
b1=HEADER+record(p)+record(frame(name=b"",flags=0x40))+record(frame(freq=2412,name=b"Second",addr=bytes.fromhex("020000000002")))
b2=HEADER+record(frame(5180,name=b"Other Band",extra=b"\x11\x03\x01"))+b"\x00"
data=z({"native/"+sid+".zip":z({"2412.beacons.pcap":b1,"5180.beacons.pcap":b2,"2412.log":b"log"})})
meta=dict(folder=folder,run=run,status="saved",started=1700000000000,counts={"observations":46},sha256=hashlib.sha256(data).hexdigest())
d=u2.connect(SERIAL)
d.screen_on()
d.press("menu")

def tap(label):
    d(text=label).click(timeout=12)

def expect(label):
    assert d(textContains=label).wait(timeout=12),label

def inject(package,path,blob):
    adb("shell","run-as",package,"sh","-c",shlex.quote("cat > "+path),data=blob)

def seal(payload):
    meta["sha256"]=hashlib.sha256(payload).hexdigest()
    path="files/sweeps/"+folder+"/"
    shell("run-as",PKG,"mkdir","-p",path)
    inject(PKG,path+"evidence.zip",payload)
    inject(PKG,path+"session.json",json.dumps(meta).encode())

def saved():
    shell("am","force-stop",SWEEP)
    shell("am","start","-W","-n",COMP)
    tap("Saved")
    d(textStartsWith=folder).click(timeout=15)

def launch():
    saved()
    tap("View full beacon capture")

shell("am","force-stop",SWEEP)
shell("am","start","-W","-n",COMP)
expect("Start collection")
seal(data)
sql("INSERT OR REPLACE INTO receipt VALUES("+quoted("coverage-owner/"+run+"/"+sid)+",'{}')")
for i in range(46):
    row=dict(key=sid+"/"+str(i),src="Native Wi-Fi",addr=ADDR,at=1700000000000+i,session=sid,name="SignalLab",mhz=2412,rssi=-47,raw_ref="20261217-080000-X/2412.beacons.pcap@24", marker="original-"+str(i))
    # AP actions require evidence on the saved observation itself.
    row["class"]="beacon"
    sql("INSERT OR REPLACE INTO observation(src,k,identity,t,row,sid,category,nickname,signal,radio_addr) VALUES("+",".join(quoted(s) for s in [row["src"],row["key"],"wifi|"+ADDR,row["at"],json.dumps(row),sid,row["class"],row["name"],-47,ADDR.upper()])+")")
print("Sealed synthetic test archive",meta["sha256"])
launch()
expect("Beacon 1 of 4")
expect("ZIP verified")
expect("1 file issues")
expect("Fixture")
expect("3 associated stations")
expect("50.20% busy (128/255)")
expect("772 × 32 µs/s")
tap("This BSSID")
expect("Beacon 1 of 3")
tap("Next ›")
expect("bad FCS")
expect("BSS load excluded")
tap("All beacons")
expect("Beacon 2 of 4")
tap("Channels")
d(textContains="5180 MHz").click(timeout=8)
expect("Beacon 4 of 4")
tap("Jump")
d(className="android.widget.EditText").set_text("1")
if "mInputShown=true" in shell("dumpsys","input_method"):
    d.press("back")
# Wait for the dialog button to settle after the keyboard moves it.
go=d(resourceId="android:id/button1",textMatches="(?i)^Go$")
go.click(timeout=5)
if not go.wait_gone(timeout=2):
    go.click(timeout=5)
expect("Beacon 1 of 4")
tap("Journal")
expect("Complete saved record")
expect("original-45")
tap("Open this original frame")
expect("Beacon 1 of 4")
print("PASS verified archive, frame decoding, exact address, channel, jump and journal link")
saved()
tap("Browse readings")
d(textContains="SignalLab").click(timeout=10)
analysis = {"textMatches": "(?i)^Analyze BSSID history$"}
if not d(**analysis).wait(timeout=2):
    # Android stacks long dialog actions in their own scrollable button panel.
    d(resourceId="android:id/buttonPanel").scroll.to(**analysis)
d(**analysis).click(timeout=8)
expect("Beacon 1 of 3")
tap("Journal")
expect("original-45")
tap("Older ›")
expect("original-44")
tap("Open this original frame")
expect("Beacon 1 of 3")
print("PASS analysis opens the original frame and full history records")
legacy=z({"observations.jsonl":b"legacy\n"})
seal(legacy)
launch()
expect("No original beacon PCAP")
expect("original-45")
print("PASS explicit journal fallback")
dst="no_backup/recovered/"
shell("run-as",SWEEP,"mkdir","-p",dst)
inject(SWEEP,dst+meta["sha256"]+"."+hashlib.sha256(data).hexdigest()+".zip",data)
launch()
expect("verified recovery copy")
expect("Beacon 1 of 4")
inject(PKG,"files/sweeps/"+folder+"/evidence.zip",legacy+b"changed")
launch()
expect("checksum mismatch")
expect("original-45")
seal(data)
launch()
expect("ZIP verified")
print("PASS verified recovery supplement, tamper rejection, cold reopen")
