"""Reconcile environmental survey accounting on synthetic input or an owner-supplied private export.
Only aggregate evidence is printed. Normal tests generate synthetic data in a temporary SQLite database.
"""
import argparse
from collections import Counter
from hashlib import sha256
import json
from pathlib import Path
import sqlite3
import subprocess
import sys
import tempfile
import zipfile

from verify_analysis import verify

ENV=("Bluetooth LE","Android Wi-Fi","Native Wi-Fi","Bluetooth Classic")
MEASURED=("advertisement","platform_update","beacon","classic_response")
DDL="""
CREATE TABLE observation(src TEXT,sid TEXT,addr TEXT,t INT,kind TEXT,survey TEXT,rssi REAL,samples INT,k TEXT,mhz INT,PRIMARY KEY(src,k));
CREATE INDEX by_sid ON observation(sid,t);
CREATE INDEX by_time ON observation(t);
CREATE TABLE field_run(id TEXT PRIMARY KEY);
CREATE TABLE originals(survey TEXT PRIMARY KEY,sid TEXT);
CREATE TABLE beacon_keys(sid TEXT,addr TEXT,mhz INT,PRIMARY KEY(sid,addr,mhz));
CREATE TABLE assignments(sid TEXT PRIMARY KEY,site TEXT);
"""
def load_export(db,path):
    manifest=verify(path)
    def stream():
        with zipfile.ZipFile(path) as z:
            for line in z.open("records.jsonl"):
                r=json.loads(line)
                if r["kind"]!="observation" or r["source"] not in ENV:continue
                raw=r["measurement"].get("retained_original",{})
                sid=r.get("original_session_id","")
                assert r.get("session_ref","")== (sha256((manifest["installation_id"]+"\n"+sid).encode()).hexdigest() if sid else "")
                assert raw.get("src")==r["source"] and raw.get("key") and raw.get("addr")
                yield(raw["src"],sid,raw["addr"],r["journal_time_ms"],raw["class"],raw.get("survey",""),raw.get("rssi"),raw.get("samples",1),raw["key"],raw.get("mhz") or 0)
    with zipfile.ZipFile(path) as z:
        for line in z.open("context/field_run.jsonl"):
            db.execute("INSERT INTO field_run VALUES(?)",(json.loads(line)["id"],))
    db.executemany("INSERT INTO observation VALUES(?,?,?,?,?,?,?,?,?,?)",stream())
    return manifest["version"],manifest["current_table_counts"]["observation"]

def synthetic_rows():
    for i in range(200013):
        src=ENV[i%4];sid="run-"+str(i%13);kind=MEASURED[i%4];cap="bench-"+sid if src==ENV[2] else ""
        if i%121==12:kind,src="platform_cache",ENV[1]
        if i%181==2:src,kind,sid=ENV[2],"dwell",""
        mhz=2412 if src in (ENV[1],ENV[2]) else 0
        yield(src,sid,"02:00:5E:00:00:%02X"%(i%41),1700000000000+i,kind,cap,-67+(i%7),1,str(i),mhz)

def check(path=None):
    with tempfile.TemporaryDirectory() as d:
        database=Path(d)/"analysis.sqlite";db=sqlite3.connect(database);db.executescript(DDL)
        if path: product,total=load_export(db,path)
        else:
            product="synthetic";total=200013
            db.executemany("INSERT INTO observation VALUES(?,?,?,?,?,?,?,?,?,?)",synthetic_rows())
        db.execute("INSERT INTO originals SELECT survey,min(sid) FROM observation WHERE src='Native Wi-Fi' AND kind='beacon' AND survey<>'' AND sid<>'' GROUP BY survey")
        db.execute("INSERT INTO beacon_keys SELECT DISTINCT sid,upper(addr),mhz FROM observation WHERE src='Native Wi-Fi' AND kind='beacon' AND sid<>''")
        db.execute("""CREATE VIEW measured AS SELECT o.*,
            CASE WHEN o.sid<>'' THEN 'survey/'||o.sid WHEN o.survey<>'' THEN coalesce('survey/'||b.sid,'capture/'||o.survey) ELSE '' END survey_key,
            CASE WHEN o.kind IN ('dwell','dwell_summary') AND k.sid IS NOT NULL THEN 'suppressed'
            WHEN o.sid='' AND o.survey='' THEN 'unresolved'
            WHEN o.kind IN ('advertisement','platform_update','beacon','classic_response','dwell','dwell_summary')
              OR (o.src='Bluetooth LE' AND o.kind='historical_import') THEN 'contributing' ELSE 'excluded' END disposition
            FROM observation o LEFT JOIN originals b ON o.survey=b.survey AND o.src='Native Wi-Fi'
            LEFT JOIN beacon_keys k ON k.sid=b.sid AND k.addr=upper(o.addr) AND k.mhz=o.mhz""")
        totals=Counter(dict(db.execute("SELECT disposition,count(*) FROM measured GROUP BY disposition")))
        sources=dict(db.execute("SELECT src,count(*) FROM observation GROUP BY src"))
        independent=Counter()
        native_keys={(survey,addr.upper(),mhz) for survey,addr,mhz in db.execute(
            "SELECT DISTINCT survey,addr,mhz FROM observation WHERE kind='beacon' AND src=? AND survey<>'' AND sid<>''",(ENV[2],))}
        with db:
            for src,sid,kind,survey,addr,mhz in db.execute("SELECT src,sid,kind,survey,addr,mhz FROM observation"):
                if src==ENV[2] and kind in ("dwell","dwell_summary") and (survey,addr.upper(),mhz) in native_keys:which="suppressed"
                elif not sid and not survey:which="unresolved"
                elif kind in MEASURED or kind in ("dwell","dwell_summary") or kind=="historical_import" and src==ENV[0]:which="contributing"
                else:which="excluded"
                independent[which]+=1
            db.execute("INSERT INTO assignments SELECT DISTINCT survey_key,'Synthetic review scope' FROM measured WHERE survey_key<>''")
            db.execute("INSERT OR IGNORE INTO assignments SELECT DISTINCT survey_key,'review scope' FROM measured WHERE survey_key<>''")
        assert totals==independent and sum(totals.values())==sum(sources.values())
        projected=list(db.execute("SELECT src,count(*),count(DISTINCT addr),count(DISTINCT survey_key),sum(samples) FROM measured JOIN assignments ON survey_key=assignments.sid WHERE disposition='contributing' GROUP BY src"))
        assert sum(a[1] for a in projected)==totals["contributing"]
        backup=sqlite3.connect(Path(d)/"consistent.sqlite");db.backup(backup);assert backup.execute("PRAGMA integrity_check").fetchone()==("ok",)
        before=backup.execute("SELECT count(*) FROM assignments").fetchone()
        try:
            with db:
                db.execute("UPDATE assignments SET site='Elsewhere'");raise RuntimeError("synthetic interruption")
        except RuntimeError:pass
        assert db.execute("SELECT count(*) FROM assignments WHERE site='Elsewhere'").fetchone()==(0,)
        assert db.execute("SELECT count(*) FROM assignments").fetchone()==before
        db.close();backup.close()
        print(json.dumps(dict(product=product,total_observation_store=total,environmental_rows=sources,by_disposition=totals,
              source_projection=[dict(source=x[0],rows=x[1],identities=x[2],surveys=x[3],samples=x[4]) for x in projected],
              reviewed_source_keys=before[0],online_backup="integrity_check ok",interruption="rolled back"),indent=2))

if __name__=="__main__":
    parser=argparse.ArgumentParser();parser.add_argument("--private-export",type=Path);args=parser.parse_args();check(args.private_export)
