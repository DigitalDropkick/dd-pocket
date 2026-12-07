"""Compare an API 33 location dashboard with independent SQL at field scale.

An optional local owner export is reduced on the host to anonymous source, time,
signal and session shapes. The guest receives generated addresses and session
names only. No original JSON, coordinates, ancillary identifiers or names enter it.
"""
import argparse
from collections import Counter,defaultdict
from datetime import datetime, timezone
from zoneinfo import ZoneInfo
import json
import os
from pathlib import Path
import re
import sqlite3
import subprocess
import sys
import tempfile
import time

sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from live_radar_emulator import adb, shell, sql, launch, pkg, enable_live_ui, serial
from location_scale import ENV, MEASURED, DDL, load_export

def run(apk,private):
    assert pkg.endswith(".debug") and shell("getprop","ro.kernel.qemu")=="1" and shell("getprop","ro.build.version.sdk")=="33"
    assert "Success" in adb("install","-r",apk)
    assert shell("pm","clear",pkg)=="Success"
    launch();ui=enable_live_ui();assert ui(description="Home tab").wait(timeout=30)
    for attempt in range(40):
        if shell("run-as",pkg,"sh","-c","test -s databases/rf-field-v1.db && echo ok")=="ok":break
        time.sleep(.25)
    with tempfile.TemporaryDirectory() as temp:
        src=sqlite3.connect(":memory:");src.executescript(DDL)
        if private:load_export(src,private)
        else:
            def generated():
                for i in range(200013):
                    srcid=i%4;sid="r"+str(i%13);kind=MEASURED[srcid];survey="s"+sid if srcid==2 else ""
                    if i%121==12:srcid,kind=1,"platform_cache"
                    if i%181==2:srcid,kind,sid=2,"dwell",""
                    yield ENV[srcid],sid,str(i%41),1700000000000+i,kind,survey,-67+i%7,1,str(i)
            src.executemany("INSERT INTO observation VALUES(?,?,?,?,?,?,?,?,?)",generated())
        day=86400000
        low=src.execute("SELECT min(t) FROM observation").fetchone()[0]
        shift=(low//day-19000)*day
        seed=Path(temp)/"shape.sqlite";guest=sqlite3.connect(seed)
        guest.execute("CREATE TABLE obs(src,k,identity,t,row,sid,category,signal,radio_addr,cap)")
        addrids={};sids={};caps={}
        def anon(rows):
            for num,(src,sid,addr,t,kind,cap,rssi,samples,_) in enumerate(rows):
                a=addrids.setdefault(addr,len(addrids)+1);mac="02:00:5E:%02X:%02X:%02X"%(a>>16,(a>>8)&255,a&255)
                sid="v"+str(sids.setdefault(sid,len(sids))) if sid else ""
                cap="capture-"+str(caps.setdefault(cap,len(caps))) if cap else ""
                row=dict(samples=samples)
                if cap:row["survey"]=cap
                yield src,"row"+str(num),src+"|"+mac+"|"+("2412" if src in ENV[1:3] else ""),t-shift,json.dumps(row),sid,kind,rssi,mac,cap
        guest.executemany("INSERT INTO obs VALUES(?,?,?,?,?,?,?,?,?,?)",anon(src.execute("SELECT * FROM observation ORDER BY t,k")))
        guest.executescript("""
        CREATE TABLE orig AS SELECT cap,min(sid) AS sid FROM obs WHERE src='Native Wi-Fi' AND category='beacon' AND cap<>'' AND sid<>'' GROUP BY cap;
        CREATE INDEX by_cap ON orig(cap);
        CREATE VIEW agg AS SELECT o.*,CASE WHEN o.sid<>'' THEN 'survey/'||o.sid WHEN o.cap<>'' THEN coalesce('survey/'||b.sid,'capture/'||o.cap) ELSE '' END ref,
          CASE WHEN o.category IN ('dwell','dwell_summary') AND b.sid IS NOT NULL THEN 'duplicate'
          WHEN o.sid='' AND o.cap='' THEN 'unresolved'
          WHEN o.category IN ('advertisement','platform_update','beacon','classic_response','dwell','dwell_summary') OR (o.src='Bluetooth LE' AND o.category='historical_import') THEN 'ok' ELSE 'excluded' END disposition,
          (CASE WHEN o.src IN ('Native Wi-Fi','Android Wi-Fi') THEN 'wifi' WHEN o.src='Bluetooth LE' THEN 'ble' ELSE 'classic' END)||'|'||o.radio_addr AS rid
        FROM obs o LEFT JOIN orig b ON b.cap=o.cap AND o.src='Native Wi-Fi';
        CREATE TABLE projected AS SELECT * FROM agg;
        CREATE INDEX p1 ON projected(disposition,ref,t);
        """)
        sizes=dict(guest.execute("SELECT disposition,count(*) FROM projected GROUP BY disposition"))
        methods=list(guest.execute("SELECT src,count(*),count(distinct rid) FROM projected WHERE disposition='ok' GROUP BY src"))
        visits=0;edge=-1
        spans={k:(a,b) for k,a,b in guest.execute("SELECT ref,coalesce(min(case when disposition='ok' then t end),min(t)),coalesce(max(case when disposition='ok' then t end),max(t)) FROM projected WHERE ref<>'' GROUP BY ref")}
        contributions={k for k, in guest.execute("SELECT DISTINCT ref FROM projected WHERE disposition='ok'")}
        def visit_count(keys):
            n=0;end=-1
            for start,stop in sorted(spans[key] for key in keys):
                if start>end:n+=1
                end=max(end,stop)
            return n
        visits=visit_count(contributions)
        eligible=dict(guest.execute("SELECT rid,group_concat(DISTINCT ref) FROM projected WHERE disposition='ok' GROUP BY rid"))
        buckets=Counter(min(3,visit_count(refs.split(','))) for refs in eligible.values())
        days=guest.execute("SELECT count(DISTINCT date(t/1000,'unixepoch')) FROM projected WHERE disposition='ok'").fetchone()[0]
        zone=ZoneInfo(shell("getprop","persist.sys.timezone") or "UTC")
        localdays=len({datetime.fromtimestamp(t/1000,zone).date() for t, in guest.execute("SELECT DISTINCT t FROM projected WHERE disposition='ok'")})
        # Only the regenerated minimum subset of fields crosses adb.
        guest.execute("DROP VIEW agg");guest.execute("DROP TABLE projected");guest.execute("DROP TABLE orig");guest.commit();guest.execute("VACUUM");guest.close()
        staged="/data/local/tmp/dd-pocket-synthetic-location-shape.sqlite"
        adb("push",seed,staged)
        shell("run-as",pkg,"cp",staged,"cache/location-shape.db")
        assert int(shell("run-as",pkg,"stat","-c","%s","cache/location-shape.db"))==seed.stat().st_size
        shell("rm","-f",staged)
        sql("ATTACH DATABASE 'cache/location-shape.db' AS s; INSERT INTO observation(src,k,identity,t,row,sid,category,signal,radio_addr) SELECT src,k,identity,t,row,sid,category,signal,radio_addr FROM s.obs")
        sql("INSERT INTO site_reference(site,name,origin) VALUES('Home','Volume test','local')")
        def click(label,timeout=18):
            sel={"textMatches":"(?i)^"+re.escape(label)+"$"}
            if not ui(**sel).wait(timeout=1):ui(scrollable=True).scroll.to(**sel)
            ui(**sel).click(timeout=timeout)
        def wait(label):assert ui(textContains=label).wait(timeout=90),label
        def open_home():
            launch();assert ui(description="Home tab").wait(timeout=30)
            ui(description="Home tab").click();click("Locations / Baselines");wait("Add existing surveys to baseline")
        start=time.monotonic();open_home();loaded=time.monotonic()-start
        click("Add existing surveys to baseline");click("Select all filtered");click("Review assignment");click("Confirm changes");wait("matching /")
        shell("input","keyevent","KEYCODE_BACK");click("Baseline integrity")
        for target in (f"{len(spans)} assigned surveys",f"{len(contributions)} surveys with contributing",f"{sizes['ok']} measured journal",f"{visits} distinct overlapping",f"{sizes.get('excluded',0)} excluded or cached",f"{sizes.get('duplicate',0)} native summaries",f"{sizes.get('unresolved',0)} environmental rows",
                       *[f"{src} · {rows} observations · {ids} exact identities" for src,rows,ids in methods]):wait(target)
        click("Done");wait(f"{visits} overlapping-window visits · {localdays} local days")
        # Open accessibility elements even when a counter is below the fold.
        for label in (f"Contributing surveys · {len(contributions)}",f"Identities · {len(eligible)}","Verified assets · 0","Verified owned assets · 0","Expected · 0","Familiar · 0",f"Recurring unidentified · {buckets[3]}",f"First observed · {buckets[1]}","Expected unobserved · 0","Insufficient coverage · 0",f"Measurements · {sizes['ok']}"):
            if not ui(text=label).exists:ui(scrollable=True).scroll.to(text=label)
            assert ui(text=label).exists,label
        shell("am","force-stop",pkg);open_home();click("Baseline integrity");wait(f"{sizes['ok']} measured journal");click("Done")
        assert int(sql("SELECT count(*) FROM observation"))==sum(sizes.values())
        print(json.dumps(dict(input="local deidentified export shape" if private else "synthetic",raw=sum(sizes.values()),disposition=sizes,sources=methods,identities=len(eligible),contributing_surveys=len(contributions),visits=visits,identity_visits=dict(buckets),days_UTC=days,days_local=localdays,first_open_seconds=round(loaded,2),cold_readback=True),indent=2),flush=True)
if __name__=="__main__":
    ap=argparse.ArgumentParser();ap.add_argument("apk",type=Path);ap.add_argument("--private-export",type=Path);args=ap.parse_args();run(args.apk.resolve(),args.private_export)
