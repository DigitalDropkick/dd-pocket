"""Exercise owner assignment and rejected conflicts in a disposable emulator using the normal GUI."""
import json
from pathlib import Path
import re
import sys
import time
from live_radar_emulator import adb, shell, sql, tree, tap, launch, pkg

def node_click(node):
    x,y,r,b=map(int,re.findall(r"\d+",node.get("bounds")))
    shell("input","tap",(x+r)//2,(y+b)//2)

def input_text(label,value):
    import live_radar_emulator as radar
    if radar.live_ui is not None:
        target=radar.live_ui(description=label)
        if not target.wait(timeout=2):radar.live_ui(scrollable=True).scroll.to(description=label)
        target.set_text(value,timeout=8)
        return
    node=next(n for n in tree() if n.get("content-desc")==label)
    node_click(node);shell("input","text",value.replace(" ","%s"))
    shell("input","keyevent","KEYCODE_BACK")

def wait_for(f,secs=25):
    end=time.monotonic()+secs
    while time.monotonic()<end:
        if f():return
        time.sleep(.3)
    raise AssertionError("Expected registry state unavailable")

def choose_file(name):
    from live_radar_emulator import enable_live_ui
    ui = enable_live_ui()
    prefix = "com.android.documentsui:id/"
    provider = ui(packageName="com.android.documentsui")
    assert provider.wait(timeout=12), "Android document picker did not open"
    # The query, a search-history suggestion and the file can all show identical
    # text. Only a title within a DocumentsUI file row opens the document.
    row = ui.xpath('//*[@resource-id="' + prefix + 'item_root"]'
                   '//*[@resource-id="android:id/title" and @text=' + json.dumps(name) + ']')
    if not row.wait(timeout=3):
        search = ui(resourceId=prefix+"search_src_text")
        if not search.exists:
            ui(descriptionMatches="(?i)search").click(timeout=8)
        search.set_text(name)
        ui.press("enter")
    assert row.wait(timeout=15), "Synthetic document absent from picker results"
    row.click(timeout=5)
    if not provider.wait_gone(timeout=10):
        assert row.exists, "Selected file no longer visible in picker"
        row.click(timeout=5)
        assert provider.wait_gone(timeout=10), "Android did not return the selected document"

def conflict_fixture(name, document):
    local_document(name, json.dumps(document).encode(), "application/json")

def saved_document(name):
    """Resolve one exact, nonempty SAF export on the disposable device."""
    def matches():
        return shell("find", "/sdcard/Download", "/sdcard/Documents", "-name", name).splitlines()
    wait_for(lambda: len(matches()) == 1)
    path, = matches()
    wait_for(lambda: int(shell("stat", "-c", "%s", path)) > 0)
    return path

def local_document(name, contents, mime_type):
    # Inserting into MediaStore also indexes the document for Android's local file picker.
    uri=shell("content","insert","--uri","content://media/external_primary/downloads",
              "--bind","_display_name:s:"+name,"--bind","mime_type:s:"+mime_type,
              "--bind","relative_path:s:Download/")
    match=re.search(r"content://\S+",uri)
    if match:
        uri=match.group().rstrip()
    else:
        row=shell("content","query","--uri","content://media/external_primary/downloads","--projection","_id",
                  "--where","_display_name='"+name+"'")
        ids=re.findall(r"_id=(\d+)",row)
        assert len(ids)==1
        uri="content://media/external_primary/downloads/"+ids[0]
    import subprocess
    from live_radar_emulator import serial
    subprocess.run(["adb","-s",serial,"shell","-T","content","write","--uri",uri],
                   input=contents,stdout=subprocess.DEVNULL,check=True)

def main():
    assert shell("getprop","ro.kernel.qemu")=="1"
    assert "Success" in adb("install","-r",Path(sys.argv[1]).resolve())
    shell("am","force-stop",pkg);shell("input","keyevent","KEYCODE_HOME");launch();tap("Home tab")
    stamp=f"{time.time_ns() & 0xffffff:06X}"
    mac="02:00:00:"+":".join(stamp[i:i+2] for i in (0,2,4))
    name="Bench"+stamp
    tap("Known equipment",scroll=True);tap("Add an exact identity",scroll=True);tap("Create a new asset")
    input_text("Friendly equipment name",name);input_text("Exact observed address",mac)
    input_text("Supporting evidence, such as an owned label or inventory record","Synthetic fixture plate")
    tap("Save assignment")
    query="SELECT count(*) FROM asset_identity WHERE protocol='ble' AND addr='"+mac+"' AND confidence='probable'"
    wait_for(lambda:sql(query)=="1")
    tap("Export registry JSON",scroll=True)
    edit=next(n for n in tree() if n.get("class")=="android.widget.EditText")
    filename=edit.get("text")
    assert re.fullmatch(r"dd-pocket-registry-\d+\.json",filename),filename
    tap("Save");wait_for(lambda:any(n.get("text")=="Known equipment" for n in tree()))
    path=shell("find","/sdcard/Download","/sdcard/Documents","-name",filename).splitlines()[0]
    wait_for(lambda: int(shell("stat","-c","%s",path))>0)
    doc=json.loads(shell("cat",path))
    assert doc["schema"]=="dd-pocket-personal-registry-v1"
    assert any(a["name"]==name and a["identities"][0]["address"]==mac for a in doc["assets"])
    tap("Import registry JSON",scroll=True);choose_file(filename);tap("Import")
    wait_for(lambda:sql(query)=="1")
    tap(name,scroll=True);tap("ble · "+mac,prefix=True)
    assert any("Synthetic fixture plate" in n.get("text","") for n in tree())
    tap("Done")
    print("GUI exact assignment, local SAF export contents, repeat import and evidence passed",flush=True)
    import uuid
    other="06"+mac[2:];other_id=str(uuid.uuid4())
    existing=next(a for a in doc["assets"] if a["name"]==name)
    added={"id":other_id,"name":"Synthetic conflict control","identities":[dict(existing["identities"][0],address=other)]}
    conflicting=dict(existing, name="Synthetic conflicting name")
    filename="ddp-conflict-"+stamp+".json"
    conflict_fixture(filename, {"schema":doc["schema"],"assets":[added,conflicting]})
    tap("Import registry JSON",scroll=True);choose_file(filename);tap("Import")
    time.sleep(1.5)
    assert sql("SELECT count(*) FROM asset WHERE id='"+other_id+"'")=="0"
    assert sql("SELECT name FROM asset WHERE id='"+existing["id"]+"'")==name
    print("GUI conflicting import rolled back its earlier new asset and preserved the original owner claim",flush=True)
    # The owned asset is selected before the three non-recording Bluetooth windows.
    tap("Enroll a Bluetooth device",scroll=True);tap(name,scroll=True)
    wait_for(lambda:any(name+" · Bluetooth LE" in n.get("text","") for n in tree()))
    before=sql("SELECT count(*) FROM asset_identity")
    for caption in ("Capture baseline","Capture powered-off window","Capture powered-on window"):
        tap(caption,prefix=True)
        time.sleep(30.3)
    tap("Review changes");assert any("Power-cycle comparison"==n.get("text") for n in tree())
    assert sql("SELECT count(*) FROM asset_identity")==before
    print("Three timed GUI windows completed; review created no automatic asset claim",flush=True)
    tap("Done");shell("input","keyevent","KEYCODE_BACK")

if __name__=="__main__":main()
