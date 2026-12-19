"""Check rolling ZIPs, privacy, comparison aliases and registry roles on a disposable Android 13 device."""
from datetime import datetime, timezone
import io
import json
from pathlib import Path
import re
import shlex
import subprocess
import sys
import time
import uuid
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from live_radar_emulator import adb, enable_live_ui, launch, pkg, serial, shell, sql
from verify_analysis import verify


def quoted(values):
    return ",".join("'" + str(value).replace("'", "''") + "'" for value in values)


def run(apk):
    ui = enable_live_ui()
    assert shell("getprop", "ro.build.version.sdk") == "33" and pkg.endswith(".debug")
    assert "Success" in adb("install", "-r", apk)
    assert shell("pm", "clear", pkg) == "Success"
    shell("input", "keyevent", "KEYCODE_WAKEUP")
    shell("wm", "dismiss-keyguard")
    launch()
    assert ui(description="Home tab").wait(timeout=12)
    hour = 3600000
    now = int(shell("date", "+%s")) * 1000
    token = uuid.uuid4().hex
    name = "PRIVATE-asset-" + token
    sid = "secret-run-" + token
    addrs = ["02:00:5E:00:53:%02X" % i for i in range(1, 8)]
    observations = []
    for i, (hours_ago, addr) in enumerate(zip([180, 1, 7, 13, 26, 90, -1],
            [addrs[0], addrs[0], addrs[1], addrs[2], addrs[3], addrs[4], addrs[5]])):
        at = now - hours_ago * hour
        raw = dict(src="Bluetooth LE", key="k"+str(i), addr=addr, name=name, at=at,
                   rssi=-66, samples=1, ingested_at=now, **{"class": "advertisement"},
                   metadata={"companies":[{"id":76,"hex":"SENSITIVEPAYLOAD"}]},
                   fix={"lat":0.23451,"lon":0.12345,"time":now/1000,"accuracy_m":4})
        observations.append(raw)
        sql("INSERT INTO observation(src,k,identity,t,row,sid,category,signal,radio_addr) VALUES(" +
            quoted([raw["src"],raw["key"],raw["src"]+"|"+addr+"||",at,json.dumps(raw),sid,
                    "advertisement",-66,addr]) + ")")
    test = dict(id=token, session=sid, started=now-hour, ended=now-1,
                marks=[dict(at=now-hour,label="Baseline"),dict(at=now-1,label="End")])
    sql("INSERT INTO receipt VALUES("+quoted(["isolation/v1/"+token,json.dumps(test)])+")")
    sql("INSERT INTO asset VALUES("+quoted([token,name])+")")
    sql("INSERT INTO asset_identity VALUES("+quoted(["ble",addrs[0],token,"verified","","manual fixture"])+")")
    sql("INSERT INTO asset_identity VALUES("+quoted(["network_client",addrs[1],token,"verified","","separate role"])+")")
    sql("INSERT INTO familiar_identity VALUES("+quoted(["ble",addrs[2],"Family device",name])+")")
    sql("INSERT INTO session_event(sid,kind,t,row) VALUES("+quoted([sid,"fix",now-hour,"{}"])+")")
    sql("INSERT INTO analysis_watermark VALUES(0,1)")
    stamp = lambda at: datetime.fromtimestamp(at/1000,timezone.utc).isoformat().replace("+00:00","Z")
    for age in (5,181):
        start = now - age*hour
        doc = dict(schema="dd-pocket-ble-v2",outcome="completed",truncated=False,started_utc=stamp(start),
                   ended_utc=stamp(start+30000),observations=[dict(address=addrs[1],name=name,samples=33,
                   rssi_min=-71,rssi_avg=-65.,rssi_max=-61,manufacturer_ids=[76])])
        shell("run-as",pkg,"mkdir","-p","files/ble-surveys")
        shell("run-as",pkg,"sh","-c","printf %s " + shlex.quote(json.dumps(doc)) +
              " > files/ble-surveys/"+str(start)+"-"+token+".json")
    def click(text):
        selector = {"textMatches":"(?i)"+re.escape(text)}
        if not ui(**selector).wait(timeout=.5):
            ui(scrollable=True).scroll.to(**selector)
        ui(**selector).click(timeout=8)
    click("Export time window")
    assert ui(text="Save 24 hours ZIP").wait(timeout=8)
    def save(hours,private=False):
        label = {6:"6 hours",12:"12 hours",24:"24 hours",72:"3 days",168:"7 days"}[hours]
        spinner = ui(description="Export time window")
        if not spinner.exists: ui(scrollable=True).scroll.to(description="Export time window")
        if not ui(text="Save "+label+" ZIP").exists:
            spinner.click()
            choice = ui(text=label, resourceId="android:id/text1")
            choice.click(timeout=4)
            assert ui(text="Save "+label+" ZIP").wait(timeout=5)
            time.sleep(.35)
        if private: click("Full private fields")
        click("Save "+label+" ZIP")
        time.sleep(.3)
        receipt = ui(textContains="Time-window ZIP verified locally")
        assert ui(packageName=pkg).wait(timeout=6)
        for _ in range(30):
            if receipt.exists and f"-{hours}h-" in receipt.get_text(): break
            if ui(textContains="Could not ").exists: raise AssertionError(ui(textContains="Could not ").get_text())
            time.sleep(.35)
        assert receipt.exists
        filename = receipt.get_text().split("/")[-1]
        assert filename.startswith("DD-Pocket-"+str(hours)+"h-")
        data = subprocess.check_output(["adb","-s",serial,"exec-out","cat","/sdcard/Download/DDK-Surveys/"+filename])
        manifest=verify(io.BytesIO(data))
        with zipfile.ZipFile(io.BytesIO(data)) as z:
            docs=[json.loads(v) for v in z.read("records.jsonl").splitlines()]
            ids=[json.loads(v) for v in z.read("identities.jsonl").splitlines()]
            reports=[json.loads(v) for v in z.read("reports-index.jsonl").splitlines()]
            assert len(reports)==1 and reports[0]["samples"]==33
            archived=reports[0]["advertising_summaries"][0]
            assert archived["samples"]==33 and archived["company_ids"]==[76]
            assert "first_seen_utc" not in archived
            if private:
                receipts = [json.loads(v) for v in z.read("context/receipt.jsonl").splitlines()]
                assert [json.loads(v["row"]) for v in receipts] == [test]
                assert any(k.startswith("reports/") for k in z.namelist())
                assert any(i.get("asset_name")==name for i in ids)
            else:
                for member in z.namelist():
                    content=z.read(member)
                    assert all(s.encode() not in content for s in [name,sid,*addrs,"SENSITIVEPAYLOAD","0.23451"])
                assert not any(k.startswith(("reports/","termux/")) for k in z.namelist())
            assert {d["journal_time_ms"] for d in docs}=={r["at"] for r in observations if 0<now-r["at"]<hours*hour}
            assert len(docs)==sum(0<now-r["at"]<hours*hour for r in observations)+1
            assert manifest["window"]["hours"]==hours
            assert sql("SELECT seq FROM analysis_watermark WHERE profile=0")=="1"
            assert {tuple(i["company_ids"]) for i in ids}=={(76,)}
            return {i["first_ms"]:(i["identity_ref"],i["review_status"]) for i in ids}
    aliases={}
    for hours in (24,6,12,72,168):
        index=save(hours)
        for at,item in index.items():
            if at in aliases: assert aliases[at]==item
            aliases[at]=item
        print("Verified",hours,"hours",len(index),"identities",flush=True)
    assert aliases[now-hour][1]=="Verified equipment"
    assert aliases[now-7*hour][1]=="New to saved history"
    assert aliases[now-13*hour][1]=="Marked familiar"
    index=save(24,True)
    assert index[now-hour]==aliases[now-hour] and sql("SELECT count(*) FROM observation")=="7"
    print("All five rolling windows, redaction, exact aliases, original files, counts and unchanged cursors passed.")

if __name__=="__main__":
    run(str(Path(sys.argv[1]).resolve()))
