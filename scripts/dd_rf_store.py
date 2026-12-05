"""Private survey journal and allowlisted handset projections."""
import json
import math
import os
import re
import sqlite3
import tempfile
import time
from pathlib import Path

SID = re.compile(r"[0-9a-f]{32}")
ANTENNA = re.compile(r"[A-Za-z0-9][A-Za-z0-9_-]{0,39}")
TERMINAL = {"complete", "stopped", "interrupted", "unavailable", "failed", "wrong_radio", "insufficient", "partial"}
ACTIVE = ("opening", "listening", "disconnected", "awaiting_usb", "paused", "handshake")
ROOT = Path.home() / ".local/share/dd-pocket/lora-rc3"
REPORTS = Path.home() / "DD-Pocket-Reports"


def number(v):
    return type(v) in (int, float) and math.isfinite(v)


def db_open(root=ROOT):
    root.mkdir(mode=0o700, parents=True, exist_ok=True)
    db = sqlite3.connect(root / "surveys.sqlite3", timeout=5)
    db.row_factory = sqlite3.Row
    db.execute("PRAGMA journal_mode=WAL")
    db.executescript("""
    CREATE TABLE IF NOT EXISTS surveys(id TEXT PRIMARY KEY, started REAL NOT NULL, seconds INTEGER NOT NULL,
      antenna TEXT NOT NULL, gps INTEGER NOT NULL, state TEXT NOT NULL, control TEXT DEFAULT '',
      token TEXT DEFAULT '', node TEXT DEFAULT '', firmware TEXT DEFAULT '', heartbeat REAL NOT NULL,
      detail TEXT DEFAULT '', ended REAL, segments INTEGER DEFAULT 0);
    CREATE TABLE IF NOT EXISTS events(seq INTEGER PRIMARY KEY, sid TEXT NOT NULL, kind TEXT NOT NULL,
      ts REAL NOT NULL, body TEXT NOT NULL);
    CREATE TABLE IF NOT EXISTS link_health(id INTEGER PRIMARY KEY, sid TEXT NOT NULL, body TEXT NOT NULL);
    CREATE INDEX IF NOT EXISTS by_link ON link_health(sid,id);
    CREATE INDEX IF NOT EXISTS by_session ON events(sid,kind,seq);
    """)
    return db


def survey(db, sid):
    return db.execute("SELECT * FROM surveys WHERE id=?", (sid,)).fetchone()


def event(db,sid,kind,ts,body):
    db.execute("INSERT INTO events(sid,kind,ts,body) VALUES(?,?,?,?)",
               (sid,kind,ts,json.dumps(body,allow_nan=False,separators=(",",":"))))


def transition(db,sid,state,detail,now=None):
    now=time.time() if now is None else now
    with db:
        prev=survey(db,sid)
        if prev is None or prev["state"] in TERMINAL:
            return
        db.execute("UPDATE surveys SET state=?,detail=?,heartbeat=?,ended=? WHERE id=?",
                   (state,detail,now,now if state in TERMINAL else None,sid))
        if state!=prev["state"] or detail!=prev["detail"]:
            event(db,sid,"receipt",now,{"state":state,"detail":detail})


def control(db,sid,action):
    if not SID.fullmatch(sid) or action not in ("pause","resume","stop","authorize"):
        raise ValueError("Invalid session control")
    with db:
        row=survey(db,sid)
        if row is None or row["state"] in TERMINAL or row["control"]=="stop":
            raise ValueError("Session is no longer active")
        if action=="resume" and row["state"]!="paused":
            raise ValueError("Only a paused session can resume")
        if action=="authorize" and row["state"] not in ("awaiting_usb","disconnected"):
            raise ValueError("USB consent is not pending")
        db.execute("UPDATE surveys SET control=? WHERE id=?",(action,sid))


def classify(node, origin, mqtt, transport, rssi, rx_time, received, segment_start):
    if mqtt or transport==5: return "mqtt"
    if node==origin: return "local"
    if rssi is None or transport not in (1,2,3,4): return "unverified"
    if not rx_time: return "undated"
    age=received-rx_time
    if age < -2: return "clock_uncertain"
    return "fresh" if age<=10 and rx_time>=segment_start-1 else "historical"


def gps_fix(raw,received):
    if raw.get("provider")!="gps": return None
    lat,lon,acc,age=(raw.get(k) for k in ("latitude","longitude","accuracy","elapsedMs"))
    if not all(number(v) for v in (lat,lon,acc,age)) or not (-90<=lat<=90 and -180<=lon<=180 and acc>=0 and 0<=age<=600000): return None
    return {"lat":lat,"lon":lon,"accuracy_m":acc,"time":received-age/1000}


def correlate(fix,classification,rx,received):
    if not fix or classification!="fresh" or not rx: return None
    if 0<=received-fix["time"]<=15 and abs(fix["time"]-rx)<=15: return fix
    return None


def gps_reason(fix, category, rx, received, enabled):
    if not enabled: return "gps_off"
    if category != "fresh": return "ineligible_" + category
    if not fix: return "awaiting_fix"
    return "paired" if correlate(fix, category, rx, received) else "fix_outside_window"


def path_evidence(start, left):
    if start is None or left is None or not 0 <= left <= start <= 7:
        return "unknown"
    return "relayed" if start > left else "no_hop_decrement"


def link_totals(db, sid):
    result = {"counts": {}, "last": {}, "attempts": 0}
    for raw, in db.execute("SELECT body FROM link_health WHERE sid=? ORDER BY id", (sid,)):
        part = json.loads(raw)
        result["attempts"] += 1
        for key, value in part.get("counts", {}).items():
            result["counts"][key] = result["counts"].get(key, 0) + value
        for key, value in part.get("last", {}).items():
            result["last"][key] = max(value, result["last"].get(key, 0))
        result["stage"] = part.get("stage", "opening")
    return result


def rows(db,sid,kind,limit):
    out=[]
    for row in db.execute("SELECT * FROM events WHERE sid=? AND kind=? ORDER BY seq DESC LIMIT ?",(sid,kind,limit)):
        out.append(dict(json.loads(row["body"]),seq=row["seq"],time=row["ts"],kind=kind))
    return out


def atomic(path,writer):
    path.parent.mkdir(parents=True,mode=0o700,exist_ok=True)
    with tempfile.NamedTemporaryFile(mode="w",dir=path.parent,delete=False) as f:
        try:
            writer(f);f.flush();os.fsync(f.fileno())
            os.replace(f.name,path)
        finally:
            if os.path.exists(f.name): os.unlink(f.name)


def summary(db,row):
    result={k:row[k] for k in ("id","started","seconds","antenna","gps","state","node","firmware","heartbeat","detail","ended","segments")}
    result["packets"]=db.execute("SELECT count(*) FROM events WHERE sid=? AND kind='packet'",(row["id"],)).fetchone()[0]
    return result


def publish(db,sid,reports=REPORTS):
    s=survey(db,sid)
    doc={"schema":"dd-pocket-lora-field-v1","session":summary(db,s),
         "packets":rows(db,sid,"packet",96),"fixes":rows(db,sid,"fix",64),
         "receipts":rows(db,sid,"receipt",12),"history":[summary(db,r) for r in db.execute(
             "SELECT * FROM surveys ORDER BY started DESC LIMIT 32")]}
    doc["usb_health"] = link_totals(db, sid)
    dbfile=Path(db.execute("PRAGMA database_list").fetchone()[2])
    doc["journal_bytes"]=sum(p.stat().st_size for p in (dbfile,Path(str(dbfile)+"-wal"),Path(str(dbfile)+"-shm")) if p.is_file())
    atomic(reports/"lora-field.json",lambda f:json.dump(doc,f,separators=(",",":")))


def export_session(db,sid,reports=REPORTS):
    if not SID.fullmatch(sid) or survey(db,sid) is None: raise ValueError("Unknown survey")
    def write(f):
        f.write(json.dumps({"schema":"dd-pocket-lora-session-v1","session":summary(db,survey(db,sid)),"usb_health":link_totals(db,sid)})+"\n")
        for r in db.execute("SELECT * FROM events WHERE sid=? ORDER BY seq",(sid,)):
            f.write(json.dumps(dict(json.loads(r["body"]),kind=r["kind"],seq=r["seq"],time=r["ts"]))+"\n")
    atomic(reports/("lora-"+sid+".jsonl"),write)
