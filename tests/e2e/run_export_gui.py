"""Export real ZIPs through both apps on a disposable Android 13 emulator. Synthetic rows only."""
import base64
import hashlib
import io
import json
import os
from pathlib import Path
import re
import shlex
import subprocess
import sys
import tempfile
import time
import uuid
import zipfile

ROOT = Path(__file__).resolve().parents[2]
sys.path[:0] = [str(ROOT / "tests"), str(ROOT / "tools/pocket_sync")]
import history_store
from live_radar_emulator import adb, enable_live_ui, launch, pkg, serial, shell, sql
from sweep_gui import COMP, SWEEP
from verify_analysis import verify


def sha(data):
    return hashlib.sha256(data).hexdigest()


def archive(members):
    stream = io.BytesIO()
    with zipfile.ZipFile(stream, "w", compression=zipfile.ZIP_DEFLATED) as z:
        for k, v in members.items():
            z.writestr(k, v)
        z.writestr("SHA256SUMS", "".join(sha(v) + "  " + k + "\n" for k, v in members.items()))
    return stream.getvalue()


def seed():
    def private_file(path, data):
        shell("run-as", pkg, "sh", "-c", "echo " + base64.b64encode(data).decode() + " | base64 -d > " + path)

    def put(table, *args):
        def quote(value):
            return "'" + str(value).replace("'", "''") + "'"
        sql("INSERT INTO " + table + " VALUES(" + ",".join(map(quote, args)) + ")")

    now = int(shell("date", "+%s%3N")) - 100000
    owner, ble, second, wifi, usb, native, other = [uuid.uuid4().hex for _ in range(7)]
    for sid, source in [(ble, "Bluetooth LE"), (second, "Bluetooth LE"), (wifi, "Android Wi-Fi"),
                        (usb, "USB / GPS"), (native, "Native Wi-Fi")]:
        put("receipt", "coverage-owner/" + owner + "/" + sid, json.dumps(dict(source=source)))
        if sid in (usb, native):
            continue
        put("field_run", sid, now, 20, source, "complete", now+20000, 1)
        put("write_health", sid, 1, 1, 0, 0)
    body = dict(id=usb, radio=True, gps=1, started=now / 1000, ended=now / 1000 + 20)
    put("receiver_run", usb, now, now+20000, json.dumps(body))
    put("receipt", "inventory-local/v1/private", json.dumps(dict(note="PRIVATE_FORM")))
    put("analysis_watermark", 0, 1)
    originals = {}

    def observation(sid, src, category, **fields):
        key = uuid.uuid4().hex
        row = dict(src=src, session=sid, key=key, at=now, addr="02:00:5E:00:53:FD",
                   rssi=-53, samples=1, **{"class":category}, **fields)
        put("observation(src,k,identity,t,row,sid,category,signal,radio_addr)",
            src,key,src+"|"+row["addr"],now,json.dumps(row),sid,category,-53,row["addr"])
        if sid != other:
            originals[key] = row

    observation(other, "Bluetooth LE","advertisement",name="UNRELATED")
    observation(ble,"Bluetooth LE","advertisement",metadata=dict(raw_hex="02ee0100ff",raw_bytes=5))
    observation(wifi,"Android Wi-Fi","platform_update",wifi_elements=dict(
        version="android-ie/1",state="retained",supplied=3,retained=3,
        fields=[dict(id=238,bytes=3,hex="0007ff"),dict(id=255,extension=45,bytes=0,hex=""),
                dict(id=238,bytes=1,hex="fe")]))
    observation(second,"Bluetooth LE","advertisement",metadata=dict(raw_hex="04ff01",raw_bytes=3,
                data_status=2,malformed_ad=True))
    observation(native,"Native Wi-Fi","beacon",raw_ref="fixture",mhz=2412)
    observation(usb,"LoRa","fresh")
    observation(other,"Android Wi-Fi","platform_cache",name="UNRELATED")
    nmea="$SYNTHETIC,,,5.00000,*00\r\n"
    events={"packet":dict(packet_id=733,wire_fields=[dict(id=9,hex="4802")]),
            "gnss":dict(clock=dict(time_ns=100000000000000001),measurements=[]),
            "nmea":dict(sentence=nmea),"fix":dict(time=now/1000,lat=.04,lon=.05,accuracy_m=5)}
    for kind, row in events.items():
        put("session_event(sid,kind,t,row)",usb,kind,now,json.dumps(row))
    # Larger than a read page. Journal metadata belongs to BLE, not to the GPS session.
    sql(f"""WITH RECURSIVE n(i) AS (VALUES(1) UNION ALL SELECT i+1 FROM n WHERE i<257)
        INSERT INTO session_event(sid,kind,t,row) SELECT '{ble}','receipt',{now}+i,'{{}}' FROM n""")
    capture = archive({"session.json":json.dumps({"id":native}).encode(),
        "2412.beacons.pcap":bytes.fromhex("d4c3b2a1020004000000000000000000ffff00007f000000")})
    sealed=archive({"native/"+native+".zip":capture})
    root="files/sweeps/Survey-000001"
    shell("run-as",pkg,"mkdir","-p",root)
    meta=dict(schema="dd-pocket-sweep-v1",folder="Survey-000001",run=owner,started=now,
              ended=now+20000,status="saved",sha256=sha(sealed),counts=dict(observations=5,receiver_events=261))
    private_file(root+"/session.json",json.dumps(meta).encode())
    private_file(root+"/evidence.zip",sealed)
    return originals,events,capture,ble


def run(apk, sweep):
    if (not re.fullmatch(r"emulator-\d+",serial) or shell("getprop","ro.kernel.qemu")!="1"
            or shell("getprop","ro.build.version.sdk")!="33" or not pkg.endswith(".debug")
            or not SWEEP.endswith(".debug") or shell("pm","list","packages","com.termux")):
        raise RuntimeError("Disposable API 33 emulator required")
    ui=enable_live_ui()
    for package,path in [(pkg,apk),(SWEEP,sweep)]:
        assert "Success" in adb("install","-r",path)
        assert shell("pm","clear",package)=="Success"
    shell("input","keyevent","KEYCODE_WAKEUP")
    shell("wm","dismiss-keyguard")
    launch()
    assert ui(description="Home tab").wait(timeout=12)
    shell("am","force-stop",pkg)
    originals,events,capture,first=seed()

    def click(**selector):
        if not ui(**selector).wait(timeout=1):
            ui(scrollable=True).scroll.to(**selector)
        ui(**selector).click(timeout=6)

    def snapshot():
        return [sql("SELECT * FROM "+table+" ORDER BY 1").encode() for table in
                ("analysis_stream","analysis_watermark","observation","session_event")]

    before=snapshot()
    shell("am","start","-n",COMP)
    click(textMatches="(?i)Saved")
    click(textStartsWith="Survey-000001")
    click(text="Export a saved run by source")
    assert ui(textContains="5 linked sessions").wait(timeout=15),ui.app_current()
    print("PASS signed-app bridge on debug pair and 5 child sessions",flush=True)

    def export(name, include=False):
        if not ui(description="Recorded source").exists:ui(scrollable=True).scroll.toBeginning()
        click(description="Recorded source")
        click(resourceId="android:id/text1",text=name)
        click(textStartsWith="Include private originals")
        if include:click(textStartsWith="Include original native")
        old=ui(textContains="Run ZIP verified locally")
        old_text=old.get_text() if old.exists else ""
        click(textMatches="(?i)Save private run ZIP")
        for _ in range(65):
            if ui(textContains="Export incomplete").exists:raise AssertionError("App export failed")
            if old.exists and (receipt:=old.get_text())!=old_text and "-"+name.replace(" ","-")+"-" in receipt:
                break
            time.sleep(.3)
        else:raise AssertionError("Missing verified receipt")
        filename=next(line for line in receipt.splitlines() if line.startswith("Pocket-run-"))
        data=subprocess.check_output(["adb","-s",serial,"exec-out","cat","/sdcard/Download/DDK-Surveys/"+filename])
        manifest=verify(io.BytesIO(data))
        assert manifest["run"]["source"]==name
        with zipfile.ZipFile(io.BytesIO(data)) as z:
            for member in z.namelist():
                assert all(x not in z.read(member) for x in (b"PRIVATE_FORM",b"UNRELATED"))
            records=list(map(json.loads,z.open("records.jsonl")))
            for rec in records:
                row=rec["measurement"]["retained_original"]
                if rec["kind"]=="observation":
                    assert row==originals[row["key"]]
                elif rec["event_type"] in events:
                    assert row==events[rec["event_type"]]
            native_files=[key for key in z.namelist() if key.startswith("native/")]
            assert len(native_files)==int(include)
            if include:assert z.read(native_files[0])==capture
        return data,records

    with tempfile.TemporaryDirectory() as tmp:
        db=history_store.connect(tmp)
        for n,(source,amount,added) in enumerate([
            ("Bluetooth LE",259,259),("GPS",3,3),("LoRa",2,2),("Android Wi-Fi",1,1),
            ("All sources",266,1),("All sources",266,0)]):
            data,records=export(source,source=="All sources")
            assert len(records)==amount,(source,len(records))
            path=Path(tmp)/f"export-{n}.zip"
            path.write_bytes(data)
            assert history_store.backfill_analysis(db,path,sha(data))==added
            assert history_store.backfill_analysis(db,path,sha(data))==0
            print("PASS",source,amount,"entries, new",added,"repeat 0",flush=True)
            if os.environ.get("RUN_FIXTURE_OUT"):
                with (Path(os.environ["RUN_FIXTURE_OUT"])/path.name).open("xb") as fp:fp.write(data)
        assert db.execute("SELECT count(*) FROM reading").fetchone()==(266,)
        assert db.execute("SELECT count(*) FROM installation").fetchone()==(0,)
        db.close()
    assert snapshot()==before
    shell("am","force-stop",pkg)
    launch()
    assert ui(description="Home tab").wait(timeout=12)
    click(textMatches="(?i)Analysis export")
    click(textMatches="(?i)Export a saved run by source")
    assert ui(textContains="5 linked sessions").wait(timeout=10)
    click(description="Saved run")
    click(textContains=first[:10])
    assert ui(textContains="1 linked session").wait(timeout=10)
    data,records=export("Bluetooth LE")
    assert len(records)==258 and {r["original_session_id"] for r in records}=={first}
    assert snapshot()==before
    print("PASS direct child after cold start, immutable phone journal, watermark and staging cursor")

if __name__=="__main__":
    run(*sys.argv[1:])
