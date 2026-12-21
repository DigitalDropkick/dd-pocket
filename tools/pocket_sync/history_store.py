"""Private DD Pocket history index v1. Immutable input blocks and installation-scoped cursors."""
import hashlib
import json
import math
import os
import sqlite3
import shutil
import tempfile
import time
import zlib
from pathlib import Path

import home_signals
import radio_id
import radio_index
import review_projection
from reanalyze import bounded_lines, checked_archive, envelope, journal_lines

SCHEMA = """
CREATE TABLE IF NOT EXISTS installation(id TEXT PRIMARY KEY, cursor INTEGER NOT NULL DEFAULT 0);
CREATE TABLE IF NOT EXISTS block(id INTEGER PRIMARY KEY, digest TEXT UNIQUE NOT NULL, data BLOB NOT NULL);
CREATE TABLE IF NOT EXISTS reading(id INTEGER PRIMARY KEY, installation TEXT NOT NULL, cursor INTEGER NOT NULL,
 source TEXT NOT NULL, category TEXT NOT NULL, session TEXT NOT NULL, address TEXT NOT NULL,
 recorded INTEGER, event INTEGER, journal INTEGER, rssi REAL, receiver TEXT NOT NULL,
 latitude REAL, longitude REAL, accuracy REAL, block INTEGER NOT NULL, offset INTEGER NOT NULL,
 signature TEXT NOT NULL, UNIQUE(installation,cursor));
CREATE INDEX IF NOT EXISTS by_time ON reading(recorded,id);
CREATE INDEX IF NOT EXISTS by_event ON reading(event,id);
CREATE INDEX IF NOT EXISTS by_session ON reading(installation,session,source,category);
CREATE INDEX IF NOT EXISTS by_source ON reading(source,category,recorded);
CREATE INDEX IF NOT EXISTS by_block ON reading(block);
CREATE INDEX IF NOT EXISTS by_address ON reading(source,address,recorded);
CREATE INDEX IF NOT EXISTS packet_predecessor
 ON reading(installation,session,receiver,address,event,cursor)
 WHERE source='USB receiving radio' AND category='fresh';
CREATE TABLE IF NOT EXISTS packet_ref(
 ident INTEGER PRIMARY KEY,installation TEXT NOT NULL,session TEXT NOT NULL,
 source TEXT NOT NULL,event_seq INTEGER NOT NULL CHECK(event_seq>0));
CREATE INDEX IF NOT EXISTS packet_ref_lookup
 ON packet_ref(installation,session,event_seq,source);
CREATE TABLE IF NOT EXISTS survey(installation TEXT,session TEXT,kind TEXT,started INTEGER,ended INTEGER,
 receiver TEXT,antenna TEXT,body TEXT NOT NULL,PRIMARY KEY(installation,session,kind));
CREATE TABLE IF NOT EXISTS native_file(installation TEXT,capture TEXT,name TEXT,digest TEXT,bytes INTEGER,
 PRIMARY KEY(installation,capture,name));
CREATE TABLE IF NOT EXISTS capture_reading(ident INTEGER PRIMARY KEY,capture TEXT NOT NULL);
CREATE INDEX IF NOT EXISTS by_capture ON capture_reading(capture);
CREATE TABLE IF NOT EXISTS association(installation TEXT,session TEXT,site TEXT,evidence TEXT,
 PRIMARY KEY(installation,session));
CREATE TABLE IF NOT EXISTS segment(installation TEXT,session TEXT,lo INTEGER,hi INTEGER,site TEXT, PRIMARY KEY(installation,session,lo,hi));
CREATE TABLE IF NOT EXISTS expected(installation TEXT,site TEXT,protocol TEXT,address TEXT,
 PRIMARY KEY(installation,site,protocol,address));
CREATE TABLE IF NOT EXISTS registry_status(installation TEXT,protocol TEXT,address TEXT,status TEXT,
 PRIMARY KEY(installation,protocol,address));
CREATE TABLE IF NOT EXISTS review_status(installation TEXT,site TEXT,protocol TEXT,address TEXT,
 PRIMARY KEY(installation,site,protocol,address));
CREATE TABLE IF NOT EXISTS context(installation TEXT,kind TEXT,ident TEXT,body TEXT NOT NULL,
 PRIMARY KEY(installation,kind,ident));
CREATE TABLE IF NOT EXISTS context_checkpoint(installation TEXT PRIMARY KEY,digest TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS artifact(digest TEXT PRIMARY KEY,path TEXT NOT NULL,kind TEXT NOT NULL,rows INTEGER,t INTEGER);
CREATE TABLE IF NOT EXISTS period_scope(
 installation TEXT NOT NULL,session TEXT NOT NULL,artifact TEXT NOT NULL,
 lo INTEGER NOT NULL,hi INTEGER NOT NULL,rows INTEGER NOT NULL,
 header TEXT NOT NULL,clipped INTEGER,authoritative INTEGER NOT NULL,
 PRIMARY KEY(installation,session,artifact));
CREATE INDEX IF NOT EXISTS by_period ON period_scope(artifact);
CREATE TABLE IF NOT EXISTS run_scope(
 installation TEXT NOT NULL,session TEXT NOT NULL,artifact TEXT NOT NULL,owner TEXT NOT NULL,
 selection TEXT NOT NULL,entries INTEGER NOT NULL,header TEXT NOT NULL,authoritative INTEGER NOT NULL,
 PRIMARY KEY(installation,session,artifact));
CREATE INDEX IF NOT EXISTS by_run_artifact ON run_scope(artifact);
CREATE TABLE IF NOT EXISTS analysis_checked(digest TEXT PRIMARY KEY, revision INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS refresh(installation TEXT PRIMARY KEY,last_success INTEGER,outcome TEXT,session TEXT);
PRAGMA user_version=1;
"""

def packed(value):
    return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(',', ':'), allow_nan=False)

def sha(data):
    return hashlib.sha256(data).hexdigest()

def connect(folder):
    folder = Path(folder).expanduser()
    folder.mkdir(mode=0o700, parents=True, exist_ok=True)
    if folder.stat().st_mode & 0o077:
        raise ValueError('Pocket history requires an owner-private directory')
    db = sqlite3.connect(folder/'history.sqlite3', timeout=25)
    if db.execute('pragma user_version').fetchone()[0] not in (0,1):
        raise ValueError('Unsupported history index version')
    # The Observatory runs with ProtectHome=read-only. WAL readers can need to
    # create a shared-memory file after the last writer closes. A rollback
    # journal permits a genuine read-only connection between timer runs.
    if db.execute('PRAGMA journal_mode=DELETE').fetchone()[0].lower() != 'delete':
        db.close()
        raise ValueError('Read-only history publication is unavailable; retry after current readers')
    db.executescript(SCHEMA + home_signals.SCHEMA + radio_index.SCHEMA)
    return db

def number(v):
    return v if type(v) in (int,float) and math.isfinite(v) else None

def ms(v):
    n=number(v)
    return int(n if n>100000000000 else n*1000) if n and n>0 else None

def original(rec):
    m=rec.get('measurement') or {}
    return m.get('retained_original',m)

def reading_signature(kind, source, event, session, journal, original, removed=None):
    """Existing v1 identity, independent of export time, derived facts and storage offset."""
    return sha(packed([kind, source, event, session, journal, original, removed]).encode())

def unpack(rec):
    envelope(rec, private=True)
    inst,seq=rec['record_id'].rsplit('/',1)
    raw=original(rec)
    src=rec.get('source') or rec.get('kind',''); kind=rec['kind']
    cat=raw.get('class') or rec.get('event_type') or kind
    sid=rec.get('original_session_id')
    if sid is None and rec.get('session_ref'): raise ValueError('Private original session ID required for history')
    sid=sid or ''
    j=rec.get('journal_time_ms')
    address=raw.get('addr') or (raw.get('source') if src=='USB receiving radio' else '') or ''
    recorded=ms(raw.get('ingested_at')) or ms(raw.get('received')) or (ms(raw.get('time')) if kind=='receiver_event' else None) or j
    event=ms(raw.get('rx_time')) or j
    gps=raw if src=='Handset location provider' else (raw.get('observer_gps') or raw.get('fix') or {})
    lat=number(gps.get('lat')); lon=number(gps.get('lon'))
    if lat is None or lon is None or abs(lat)>90 or abs(lon)>180 or gps.get('mock'): lat=lon=None
    signature=reading_signature(kind,src,rec.get('event_type'),sid,j,raw,rec.get('removed_record_id'))
    return (inst,int(seq),src,cat,sid,str(address).upper(),recorded,event,j,number(raw.get('rssi')),
            raw.get('receiver_node') or '',lat,lon,number(gps.get('accuracy_m')),signature)

def packet_reference(db, ident, row, rec):
    """Optional private linkage. Never edit an immutable observation or its signature."""
    inst, _, src, _, sid = row[:5]
    if not sid:
        return
    if src == 'USB receiving radio':
        seq = rec.get('event_seq')
        if seq is None:  # Pre-linkage private archives have no event sequence.
            return
        if type(seq) is not int or not 0 < seq < 2**63:
            raise ValueError('Invalid USB event sequence')
    else:
        # RfEvidence.packet uses the session_event row ID, not the analysis cursor.
        raw = original(rec)
        prefix = sid + '/'
        key = raw.get('key')
        if (not isinstance(key, str) or not key.startswith(prefix)
                or raw.get('session') != sid):
            return
        value = key[len(prefix):]
        if not (0 < len(value) <= 19 and value.isascii() and value.isdecimal()
                and not value.startswith('0') and int(value) < 2**63):
            return
        seq = int(value)
    cur = db.execute('INSERT INTO packet_ref VALUES(?,?,?,?,?) ON CONFLICT(ident) DO NOTHING',
                     (ident, inst, sid, src, seq))
    if not cur.rowcount and db.execute(
            'SELECT event_seq FROM packet_ref WHERE ident=?', (ident,)).fetchone()[0] != seq:
        raise ValueError('Conflicting packet event sequence')

def write_block(db, blob, compressed=False):
    data=zlib.decompress(blob) if compressed else blob
    if len(data)>32*1024*1024: raise ValueError('Oversize journal block')
    lines=data.splitlines()
    rows=[unpack(json.loads(line)) for line in lines]
    if not rows: return 0
    sig=sha(data)
    db.execute('INSERT OR IGNORE INTO block(digest,data) VALUES(?,?)',(sig,blob if compressed else zlib.compress(data,3)))
    b=db.execute('SELECT id FROM block WHERE digest=?',(sig,)).fetchone()[0]
    n=0
    for pos,row in enumerate(rows):
        cur=db.execute('INSERT INTO reading(installation,cursor,source,category,session,address,recorded,event,journal,rssi,receiver,latitude,longitude,accuracy,signature,block,offset) VALUES('+','.join(['?']*17)+') ON CONFLICT(installation,cursor) DO NOTHING',(*row,b,pos))
        if cur.rowcount:
            n+=1
            ident=cur.lastrowid
            if radio_id.eligible(row[2],row[3]):
                radio_index.index(db,ident,json.loads(lines[pos]))
            if row[2]=='Native Wi-Fi':
                capture=original(json.loads(lines[pos])).get('survey')
                if isinstance(capture,str) and capture:
                    db.execute('INSERT INTO capture_reading VALUES(?,?)',(cur.lastrowid,capture))
        else:
            ident,signature=db.execute('SELECT id,signature FROM reading WHERE installation=? AND cursor=?',row[:2]).fetchone()
            if signature!=row[-1]:
                raise ValueError('Conflicting originals for the same installation and cursor')
        if row[2] in ('USB receiving radio','LoRa'):
            packet_reference(db,ident,row,json.loads(lines[pos]))
    if not n: db.execute('DELETE FROM block WHERE id=? AND NOT EXISTS(SELECT 1 FROM reading WHERE block=? LIMIT 1)',(b,b))
    return n

def survey(db,inst,kind,raw,*,period=False):
    if not period:
        db.execute("UPDATE run_scope SET authoritative=1 WHERE installation=? AND session=? AND authoritative=0",
                   (inst,raw["id"]))
        db.execute("UPDATE period_scope SET authoritative=1 WHERE installation=? AND session=? AND authoritative=0",
                   (inst,raw["id"]))
    body=raw.get('body',{})
    if isinstance(body,str):body=json.loads(body)
    db.execute('INSERT OR REPLACE INTO survey VALUES(?,?,?,?,?,?,?,?)',
               (inst,raw['id'],kind,raw.get('started'),raw.get('ended'),body.get('node',''),body.get('antenna',''),packed(raw)))

def merge_review(db, inst, entry):
    # Partial period exports can arrive before or after the profile. Retain
    # immutable facts here. Only a complete ordered history can be presented.
    x = review_projection.validate(inst, entry)
    key = entry["name"]
    body = packed({"name":key,"row":packed(x)})
    db.execute("INSERT OR IGNORE INTO context VALUES(?,'receipt',?,?)",(inst,key,body))
    stored = db.execute("SELECT body FROM context WHERE installation=? AND kind='receipt' AND ident=?",
                        (inst,key)).fetchone()
    if not stored or stored[0] != body:
        raise ValueError("Conflicting equipment review")


def merge_isolation(db, inst, entry):
    """Accept later marks before sealing and append-only corrections after sealing."""
    key = entry['name']
    test = json.loads(entry['row'])
    marks, edits = test.get('marks'), test.get('edits', [])
    if (not test.get('id') or key != 'isolation/v1/' + test['id'] or not test.get('session')
            or not isinstance(marks, list) or not marks or not isinstance(edits, list)):
        raise ValueError('Invalid isolation receipt')
    for edit in edits:
        if (not isinstance(edit, dict) or type(edit.get('index')) is not int
                or not 0 <= edit['index'] < len(marks)
                or edit.get('action') not in ('correct', 'missed', 'undo')
                or type(edit.get('at')) is not int
                or edit['action'] == 'correct' and type(edit.get('actual_at')) is not int):
            raise ValueError('Invalid isolation correction')
    old = db.execute("SELECT body FROM context WHERE installation=? AND kind='receipt' AND ident=?",
                     (inst,key)).fetchone()
    if old:
        before = json.loads(json.loads(old[0])['row'])
        fields = ('id','session','started','items','references','timed','targets')
        if any(before.get(k) != test.get(k) for k in fields):
            raise ValueError('Conflicting isolation context')

        def extends(a, b):
            for field in ('marks', 'edits'):
                prefix = b.get(field, [])
                if a.get(field, [])[:len(prefix)] != prefix:
                    return False
            return ('ended' not in b or
                    (a.get('ended') == b['ended'] and a['marks'] == b['marks']))

        if extends(before, test):
            return
        if not extends(test, before):
            raise ValueError('Conflicting isolation markers or corrections')
    db.execute("INSERT OR REPLACE INTO context VALUES(?,'receipt',?,?)",(inst,key,packed(entry)))

def period_header(kind, row, sources, lo, hi):
    """Accept only closed, overlapping headers consistent with that session's exported rows."""
    start, end = row.get("started"), row.get("ended")
    if not (type(start) is int and type(end) is int and 0 < start <= end < 2**63
            and start < hi and end >= lo):
        return False
    if kind == "field_run":
        source = row.get("sources")
        allowed = {
            "Bluetooth LE": {"Bluetooth LE", "Phone Bluetooth"},
            "Bluetooth Classic": {"Bluetooth Classic", "Phone Bluetooth"},
            "Android Wi-Fi": {"Android Wi-Fi"},
            "BLE + Android Wi-Fi": {"Bluetooth LE", "Android Wi-Fi", "Phone Bluetooth"},
        }
        return (source in allowed and sources <= allowed[source] | {"Receiver journal"}
                and row.get("state") in ("complete","stopped","partial","interrupted",
                                        "low_battery","failed","insufficient")
                and all(type(row.get(key)) is int and 0 <= row[key] < 2**63
                        for key in ("duration","measured")))
    body = row.get("body", {})
    if isinstance(body, str):
        body = json.loads(body)
    return (isinstance(body,dict) and body.get("id") == row["id"]
            and sources <= {"Receiver journal","Handset location provider","USB receiving radio","LoRa"}
            and all(number(body.get(k)) is not None and abs(body[k]*1000-row[k]) < 1
                    for k in ("started","ended"))
            and all(isinstance(body.get(k,""),str) for k in ("node","antenna")))


def period_context(db,z,checks,manifest,digest,sessions):
    """A clipped export is a slice of a recording. Never reconstruct ownership or a site."""
    inst = manifest["installation_id"]
    lo, hi = (manifest["window"][k] for k in ("start_ms","end_exclusive_ms"))
    candidates = {}
    for kind in ("field_run","receiver_run"):
        name = "context/"+kind+".jsonl"
        if name not in checks:
            continue
        count = 0
        with z.open(name) as f:
            for line in bounded_lines(f):
                count += 1
                raw = json.loads(line)
                if not isinstance(raw,dict) or not isinstance(raw.get("id"),str):
                    raise ValueError("Invalid period header")
                sid = raw["id"]
                if sid not in sessions:
                    continue
                if sid in candidates:
                    raise ValueError("Ambiguous period header")
                candidates[sid]=(kind,raw)
        if count != manifest["entries"][name]:
            raise ValueError("Period header count mismatch")
    for sid,(n,sources) in sessions.items():
        existing = db.execute("SELECT kind,started FROM survey WHERE installation=? AND session=?",
                              (inst,sid)).fetchall()
        previous = db.execute("SELECT max(authoritative) FROM period_scope WHERE installation=? AND session=?",
                              (inst,sid)).fetchone()[0]
        authoritative = bool(existing) and previous != 0 and not db.execute(
            "SELECT 1 FROM run_scope WHERE installation=? AND session=? AND authoritative=0",
            (inst,sid)).fetchone()
        header, clipped = "missing", None
        if sid in candidates:
            kind,row = candidates[sid]
            if not period_header(kind,row,sources,lo,hi):
                header = "unverified"
            elif existing and (len(existing)!=1 or tuple(existing[0]) != (kind,row["started"])):
                header = "conflicting"
            else:
                clipped = int(row["started"]<lo or row["ended"]>=hi)
                header = kind
                if not existing:
                    survey(db,inst,kind,row,period=True)
        db.execute("INSERT OR IGNORE INTO period_scope VALUES(?,?,?,?,?,?,?,?,?)",
                   (inst,sid,digest,lo,hi,n,header,clipped,int(authoritative)))


def _run_context(db, z, manifest, digest, sessions):
    """A scoped original can index its own header. It cannot supersede full history."""
    inst, scope = manifest["installation_id"], manifest["run"]
    candidates = {}
    for kind in ("field_run", "receiver_run"):
        with z.open("context/" + kind + ".jsonl") as source:
            for line in bounded_lines(source):
                raw = json.loads(line)
                sid = raw["id"]
                if sid in candidates:
                    raise ValueError("Ambiguous recording header")
                candidates[sid] = kind, raw
    for sid in scope["sessions"]:
        n, sources = sessions.get(sid, (0, set()))
        existing = db.execute("SELECT kind,started FROM survey WHERE installation=? AND session=?",
                              (inst, sid)).fetchone()
        partial = db.execute("SELECT 1 FROM period_scope WHERE installation=?1 AND session=?2 AND authoritative=0 "
                             "UNION ALL SELECT 1 FROM run_scope WHERE installation=?1 AND session=?2 AND authoritative=0",
                             (inst, sid)).fetchone()
        header = "missing"
        if sid in candidates:
            kind, row = candidates[sid]
            if not period_header(kind, row, sources, 0, 2**63):
                header = "unverified"
            elif existing and tuple(existing) != (kind, row["started"]):
                header = "conflicting"
            else:
                header = kind
                if not existing:
                    survey(db, inst, kind, row, period=True)
        db.execute("INSERT OR IGNORE INTO run_scope VALUES(?,?,?,?,?,?,?,?)",
                   (inst, sid, digest, scope["id"], scope["source"], n, header,
                    int(bool(existing) and not partial)))


def _retain_run(db, stream, digest):
    """Preserve the exact input, including attachments, independently of the source file."""
    database = db.execute("PRAGMA database_list").fetchone()[2]
    if not database:
        raise ValueError("Run originals require an on-disk history folder")
    parent = Path(database).parent / "original-runs"
    parent.mkdir(mode=0o700, exist_ok=True)
    if parent.is_symlink() or parent.stat().st_mode & 0o077:
        raise ValueError("Originals require a private history directory")
    target = parent / (digest + ".zip")
    if not target.exists():
        with tempfile.NamedTemporaryFile(dir=parent) as temp:
            stream.seek(0)
            shutil.copyfileobj(stream, temp)
            temp.flush()
            os.fsync(temp.fileno())
            temp.seek(0)
            if stream_hash(temp) != digest:
                raise ValueError("Run source changed")
            try:
                os.link(temp.name, target)
            except FileExistsError:
                pass
    if target.is_symlink() or not target.is_file() or target.stat().st_mode & 0o077:
        raise ValueError("Invalid original path")
    with target.open("rb") as kept:
        if stream_hash(kept) != digest:
            raise ValueError("Stored run checksum mismatch")
    return target


def backfill_analysis(db,path,expected_sha):
    import zipfile
    path=Path(path).resolve()
    with path.open('rb') as f:
        digest=stream_hash(f)
        if expected_sha!=digest:raise ValueError('Analysis ZIP hash mismatch')
        prior=db.execute("SELECT revision FROM analysis_checked WHERE digest=? AND revision>=1",(digest,)).fetchone()
        if prior:
            if prior[0] == 2:
                _retain_run(db, f, digest)
            return 0
        with zipfile.ZipFile(f) as z, db:
            return _ingest_analysis(db, path, digest, z)

def _ingest_analysis(db, path, digest, z):
    # An incremental export can carry corrected context with zero new readings.
    # Pre-manifest archives establish the installation from their original rows.
    checks, manifest, continuity = checked_archive(z, legacy=True)
    inst = manifest.get('installation_id')
    if inst is not None and (not isinstance(inst, str) or not 1 <= len(inst) <= 80):
        raise ValueError('Invalid analysis installation')
    if continuity and not continuity.private:
        raise ValueError('Only private original exports can populate journal history')
    count = added = 0
    period = bool(continuity and continuity.mode=="period")
    scoped = bool(continuity and continuity.mode=="run")
    sessions = {}
    batch = []
    for r, line in journal_lines(z, checks, continuity):
        current = r['record_id'].rsplit('/', 1)[0]
        if inst is not None and current != inst:
            raise ValueError('Mixed installations')
        inst = current
        if (period or scoped) and r.get("original_session_id"):
            sid = r["original_session_id"]
            entry = sessions.setdefault(sid,[0,set()])
            entry[0] += 1
            entry[1].add(r["source"])
        count += 1
        batch.append(line)
        if len(batch) == 256:
            added += write_block(db, b''.join(batch))
            batch = []
    if batch:
        added += write_block(db, b''.join(batch))
    if period:
        period_context(db,z,checks,manifest,digest,sessions)
    if inst and 'context/receipt.jsonl' in checks:
        with z.open('context/receipt.jsonl') as receipts:
            for line in bounded_lines(receipts):
                entry = json.loads(line)
                if not isinstance(entry, dict) or not isinstance(entry.get('name'), str) or not entry['name']:
                    raise ValueError('Invalid receipt envelope')
                if entry['name'].startswith('isolation/v1/'):
                    merge_isolation(db, inst, entry)
                elif entry['name'].startswith(review_projection.PREFIX):
                    merge_review(db, inst, entry)
    if scoped:
        _run_context(db, z, manifest, digest, sessions)
        path = _retain_run(db, z.fp, digest)
    # Manual backfills never advance the live ingestion checkpoint.
    db.execute('INSERT OR IGNORE INTO artifact VALUES(?,?,?,?,?)',
               (digest, str(path), 'run original' if scoped else 'analysis export', count, int(time.time() * 1000)))
    db.execute('INSERT OR REPLACE INTO analysis_checked VALUES(?,?)',(digest,2 if scoped else 1))
    return added

def backfill(db,path,expected_sha):
    path=Path(path).resolve()
    with path.open('rb') as f:
        digest=hashlib.file_digest(f,'sha256').hexdigest() if hasattr(hashlib,'file_digest') else stream_hash(f)
    if digest!=expected_sha: raise ValueError('Reference checksum mismatch')
    if db.execute('SELECT 1 FROM artifact WHERE digest=?',(digest,)).fetchone(): return 0
    import contextlib
    with contextlib.closing(sqlite3.connect(path.as_uri()+'?mode=ro&immutable=1',uri=True)) as src, db:
        if src.execute('pragma integrity_check').fetchone()!=('ok',): raise ValueError('Invalid reference database')
        count=added=0; first=None; last=0
        index=iter(src.execute('SELECT block,offset,t,source,class,session FROM journal ORDER BY id'))
        for b,raw in src.execute('select rowid,raw from blocks order by rowid'):
            lines=zlib.decompress(raw).splitlines()
            for expected_offset,line in enumerate(lines):
                index_block,pos,t,source,category,sid=next(index)
                if index_block!=b: raise ValueError('Reference block order mismatch')
                r=json.loads(line); inst=r['record_id'].rsplit('/',1)[0]
                if first is None: first=inst
                if first!=inst or (r.get('journal_time_ms'),r.get('source'),r.get('original_session_id'))!=(t,source,sid):
                    raise ValueError('Reference index disagrees with retained original')
                if r['cursor']!=last+1 or pos!=expected_offset:
                    raise ValueError('Reference is not a contiguous complete checkpoint')
                last=r['cursor'];count+=1
            added+=write_block(db,raw,True)
        if next(index,None) is not None or not first or src.execute('select count(*) from journal').fetchone()[0]!=count: raise ValueError('Reference row count mismatch')
        for kind,raw in src.execute('select kind,raw from sessions'): survey(db,first,kind,json.loads(raw))
        if db.execute('select count(*) from reading where installation=? and cursor<=?',(first,last)).fetchone()[0]!=count: raise ValueError('History readback mismatch')
        db.execute('INSERT INTO installation VALUES(?,?) ON CONFLICT(id) DO UPDATE SET cursor=max(cursor,excluded.cursor)',(first,last))
        db.execute('INSERT INTO artifact VALUES(?,?,?,?,?)',(digest,str(path),'reference',count,int(time.time()*1000)))
    return added

def stream_hash(f):
    h=hashlib.sha256()
    for data in iter(lambda:f.read(1024*1024),b''): h.update(data)
    return h.hexdigest()
