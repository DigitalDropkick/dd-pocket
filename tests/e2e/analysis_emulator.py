"""Operator GUI to SAF, independent ZIP inspection, same-time/late ingestion and cursor retry."""
import hashlib
import io
import json
import re
import shlex
import subprocess
import sys
import time
import uuid
import zipfile
from pathlib import Path

sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from live_radar_emulator import adb, enable_live_ui, launch, pkg, serial, shell, sql
from verify_analysis import verify


def run(apk):
    assert shell("getprop","ro.kernel.qemu") == "1" and shell("getprop","ro.build.version.sdk") == "33"
    assert "Success" in adb("install","-r",apk)
    # Clear only this disposable debug package: a small independent fixture keeps this release gate repeatable.
    assert pkg.endswith(".debug") and shell("pm","clear",pkg)=="Success"
    shell("input","keyevent","KEYCODE_WAKEUP")
    shell("wm","dismiss-keyguard")
    launch()
    ui=enable_live_ui()
    assert ui(description="Home tab").wait(timeout=12)
    assert sql("PRAGMA user_version")=="13"
    label="PRIVATE-LABEL-"+uuid.uuid4().hex
    sid=uuid.uuid4().hex
    addr="02:00:5E:00:53:FA"
    def inject(key, stamp):
        raw=dict(src="Bluetooth LE", key=key, addr=addr, name=label, at=stamp, ingested_at=stamp+100, rssi=-61,
                 samples=1, fix=dict(lat=0.0123,lon=0.0234,accuracy_m=4,time=1), **{"class":"advertisement"})
        vals=["Bluetooth LE",key,addr,stamp,json.dumps(raw),sid]
        sql("INSERT OR IGNORE INTO observation(src,k,identity,t,row,sid) VALUES("+",".join("'"+str(v).replace("'","''")+"'" for v in vals)+")")
    def click(name):
        sel=dict(textMatches="(?i)"+re.escape(name)); obj=ui(**sel)
        for _ in range(5):
            if obj.wait(timeout=1):
                obj.click(timeout=7)
                return
            panel=ui(scrollable=True)
            if panel.wait(timeout=1):panel.scroll.to(**sel)
        raise AssertionError("Missing "+name+" in "+ui.app_current()["activity"])
    def open_form():
        choice = ui(resourceId=pkg + ":id/analysis_complete")
        if not choice.exists:
            for _ in range(3):
                assert ui.app_current()["activity"].endswith(".CommandActivity"), ui.app_current()
                click("Analysis export")
                if choice.wait(timeout=7):
                    break
                if ui.app_current()["activity"].endswith(".AnalysisExportActivity"):
                    ui(scrollable=True).scroll.toBeginning()
                    break
        assert choice.wait(timeout=7) and choice.get_text() == "Complete · retained evidence", ui.app_current()
    def export(choice, cancel=False):
        click(choice)
        click("Create analysis ZIP")
        assert ui(packageName="com.android.documentsui").wait(timeout=45)
        if cancel:
            # DocumentsUI may first close the keyboard or step up from a remembered subdirectory.
            # Only send Back while the picker is still the foreground activity.
            for _ in range(6):
                if ui.app_current()["package"]!="com.android.documentsui":break
                shell("input","keyevent","KEYCODE_BACK")
                if ui(packageName=pkg).wait(timeout=.7):break
            message=dict(textContains="Verified cursor preserved")
            if not ui(**message).wait(timeout=2):
                ui(scrollable=True,className="android.widget.ScrollView").scroll.to(**message)
            assert ui(**message).wait(timeout=8), ui.app_current()
            return
        file_name="ddp-analysis-test-"+uuid.uuid4().hex+".zip"
        ui(className="android.widget.EditText").set_text(file_name)
        ui(textMatches="(?i)save").click(timeout=8)
        receipt=ui(textMatches="(?i).*export verified.*")
        # A busy DocumentsUI can outlive the initial wait. At tall display sizes
        # the entire Pocket form fits when it returns and there is no scrollable view.
        assert ui(packageName=pkg).wait(timeout=15), ui.app_current()
        panel=ui(packageName=pkg,scrollable=True,className="android.widget.ScrollView")
        if not receipt.wait(timeout=2) and panel.exists:
            panel.scroll.to(textMatches="(?i).*export verified.*")
        assert receipt.wait(timeout=45), "Missing verified document readback"
        loc=shell("find","/sdcard/Download","-name",file_name)
        assert loc.startswith("/sdcard/Download/"), "Choose local Downloads on the disposable emulator"
        data=subprocess.check_output(["adb","-s",serial,"exec-out","cat",loc])
        stream=io.BytesIO(data);return verify(stream),zipfile.ZipFile(stream)
    inject("same-a",1000);inject("same-b",1000);inject("same-a",1000)
    sql("INSERT INTO session_event(sid,kind,t,row) VALUES('"+sid+"','fix',1001,'{\"lat\":0.0123,\"lon\":0.0234,\"accuracy_m\":4,\"time\":1}')")
    # Place synthetic saved context on this disposable package before probing each export profile.
    context=json.loads((Path(__file__).resolve().parents[1]/"fixtures/operator-context.json").read_text())
    shell("run-as",pkg,"sh","-c","printf %s "+shlex.quote(json.dumps(context))+" > files/operator-context-v1.json")
    local_only = "local-form-" + uuid.uuid4().hex
    event = str(uuid.uuid4())
    fact = dict(id=event,profile=event,sequence=1,started=100,ended=100,share=True,
                topic="camera",event="register",source="Equipment label",asset_id=sid,model="Fixture")
    for prefix, body in (("inventory-local-review/", dict(fact, share=False, reference=local_only)),
                         ("inventory-review/", dict(fact, reference=local_only)),
                         ("inventory-share/", fact)):
        name = prefix + "v1/" + event
        sql("INSERT INTO receipt(name,row) VALUES('" + name + "','" + json.dumps(body) + "')")
    context_path="context/operator-context.json"
    open_form()
    complete,z=export("Complete · retained evidence")
    assert complete["records_exported"]==3
    with z:
        assert context_path not in z.namelist() and "operator_context_entries" not in complete
        content=z.read("records.jsonl")
        for secret in [label,addr,sid,"0.0123","0.0234"]:
            assert secret.encode() not in content
    base=complete["through_cursor"]
    assert sql("SELECT seq FROM analysis_watermark WHERE profile=0")==str(base)
    inject("late",5);inject("late",5)
    export("Incremental · since verified export",True)
    assert sql("SELECT seq FROM analysis_watermark WHERE profile=0")==str(base)
    shell("am","force-stop",pkg);launch();assert ui(description="Home tab").wait(timeout=8)
    open_form()
    inc,z=export("Incremental · since verified export")
    with z:
        row=json.loads(z.read("records.jsonl"))
        assert inc["records_exported"]==1 and inc["after_cursor"]==base and row["journal_time_ms"]==5
    repeat,z=export("Incremental · since verified export");z.close()
    assert repeat["records_exported"]==0
    cursor=inc["through_cursor"];inject("after-diagnostic",3)
    diag,z=export("Diagnostic · counts and writer health")
    with z: assert context_path not in z.namelist()
    assert diag["records_exported"]==0 and sql("SELECT seq FROM analysis_watermark WHERE profile=0")==str(cursor)
    click("Complete · retained evidence")
    for key in ["Precise receiver GPS","Radio addresses and node IDs","Names, SSIDs and antenna labels","Original phone records and archived reports"]:click(key)
    private,z=export("Incremental · since verified export")
    with z:
        assert context_path not in z.namelist()
        assert event.encode() not in z.read("context/receipt.jsonl")
        private_rows=z.read("records.jsonl")
        assert private["after_cursor"]==0 and private["records_exported"]==5
        assert label.encode() in private_rows and addr.encode() in private_rows and b"receiver_fix" in private_rows
    click("Private registry, baseline and operator context")
    included,z=export("Complete · retained evidence")
    with z:
        assert included["operator_context_entries"]==2 and json.loads(z.read(context_path))==context
        assert included["records_exported"]==5
        receipts=z.read("context/receipt.jsonl")
        assert local_only.encode() not in receipts, "Private camera form leaked into analysis"
        review=[json.loads(line) for line in receipts.splitlines() if event.encode() in line]
        assert len(review)==1 and review[0]["name"]=="inventory-share/v1/"+event
        assert json.loads(review[0]["row"])==fact
        assert sql("SELECT count(*) FROM receipt WHERE name LIKE '%"+event+"'")=="3"
        print("Only the approved projection was exported, all three original rows retained.")
    click("Private registry, baseline and operator context")
    assert sql("SELECT count(*) FROM observation")=="4"
    sql("DELETE FROM session_event WHERE sid='"+sid+"'")
    sql("INSERT INTO session_event(sid,kind,t,row) VALUES('"+sid+"','receipt',5,'{}')")
    for key in ["Original phone records and archived reports","Precise receiver GPS","Radio addresses and node IDs","Names, SSIDs and antenna labels"]:click(key)
    delta,z=export("Incremental · since verified export")
    with z:
        changes=[json.loads(x) for x in z.read("records.jsonl").splitlines()]
        assert [x["kind"] for x in changes]==["observation","removed","receiver_event"]
        assert changes[1]["removed_record_id"].endswith("/3")
        assert len({x["record_id"] for x in changes})==3
    print("GUI complete/incremental/diagnostic ZIPs verified independently. Duplicate, late and equal-time rows, cancelled picker, process restart, isolated privacy cursors and originals reconciled. Only explicitly private context exported, with exact manifest-verified readback.")


if __name__=="__main__":
    run(str(Path(sys.argv[1]).resolve()))
