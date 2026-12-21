"""Bounded, read-only extraction of Pocket's private ingestion ledger over the existing pinned SSH."""
import argparse
import fcntl
import collections
import contextlib
import json
import os
import re
import shlex
import sys
import time
from pathlib import Path

from history_store import backfill, backfill_analysis, connect, merge_isolation, merge_review, packed, sha, survey, write_block
import home_signals
import radio_index
from pocket_sync import Phone, config, write_atomic

DB='/data/data/com.digitaldropkick.pocket.internal/databases/rf-field-v1.db'
SITES=('home','car','brightview')
TABLES={
    'site_reference':('id','site','name','origin'),
    'site_expectation':('ref','protocol','addr','added','observed'),
    'site_edit':('id','ref','t','body','undone'), 'site_note':('ref','note'),
    'site_revision':('id','ref','t','body'), 'site_survey':('ref','sid','linked_at'),
    'site_wifi_frequency':('ref','addr','observed','mhz'),
    'field_run':('id','started','duration','sources','state','ended','measured'),
    'receiver_run':('id','started','ended','body'),
    'asset':('id','name'),
    'asset_identity':('protocol','addr','asset_id','confidence','disputed'),
    'familiar_identity':('protocol','addr','relationship'),
}

def query(phone,select,cols):
    # Android's system sqlite may lack JSON1, -json output and the Termux environment.
    expr=','.join("CASE WHEN "+v+" IS NULL THEN '-' ELSE hex(CAST("+v+" AS BLOB)) END" for v in cols)
    sql='SELECT '+expr+' FROM ('+select+')'
    data=phone.command('/system/bin/sqlite3 -readonly -batch -bail '+DB+' '+shlex.quote(sql),root=True,timeout=90)
    out=[]
    for line in data.splitlines():
        fields=line.split(b'|')
        if len(fields)!=len(cols):raise ValueError('Incomplete phone row')
        out.append([None if v==b'-' else bytes.fromhex(v.decode('ascii')).decode() for v in fields])
    return out

def context_snapshot(phone, previous=''):
    queries=[]
    for kind,cols in TABLES.items():
        enc="||'|'||".join("CASE WHEN "+v+" IS NULL THEN '-' ELSE hex(CAST("+v+" AS BLOB)) END" for v in cols)
        table=kind
        if kind=='asset_identity':
            table="""(SELECT i.protocol,i.addr,i.asset_id,i.confidence,EXISTS(SELECT 1 FROM receipt d
                 WHERE d.name='inventory-dispute/'||i.protocol||'/'||i.addr||'/'||i.asset_id) disputed
                 FROM asset_identity i)"""
        queries.append("SELECT '"+kind+"|'||"+enc+" FROM "+table+" ORDER BY "+','.join(cols))
    cond="(name LIKE 'inventory-location/v1/%' OR name LIKE 'inventory-collection-location/%' OR name LIKE 'inventory-legacy-survey/%' OR name LIKE 'location-gps-result/%' OR name LIKE 'beacon-complete/%' OR name LIKE 'ble-original/%' OR name GLOB 'coverage-owner/*' OR name GLOB 'isolation/v1/*' OR name GLOB 'inventory-share/v1/*' OR name='site-canonical/v1' OR name='site')"
    queries.append("SELECT 'receipt|'||hex(name)||'|'||hex(row) FROM receipt WHERE "+cond+" ORDER BY name")
    sql='BEGIN;'+ ';'.join(queries)+';COMMIT;'
    read='/system/bin/sqlite3 -readonly -batch -bail '+DB+' '+shlex.quote(sql)
    # Hash the same consistent snapshot format on the phone. Unchanged context costs
    # only the digest on the tailnet, even when the private registry is extensive.
    digest=phone.command('set -o pipefail; '+read+' | sha256sum',root=True,timeout=120).split(maxsplit=1)[0].decode('ascii')
    if not re.fullmatch('[a-f0-9]{64}',digest):raise ValueError('Invalid phone context digest')
    if digest==previous:return digest,None
    result=phone.command(read,root=True,timeout=120)
    if sha(result)!=digest:raise ValueError('Site context changed during extraction; retry pending')
    data={k:[] for k in (*TABLES,'receipt')}
    for line in result.splitlines():
        kind,*values=line.decode('ascii').split('|')
        cols=('name','row') if kind=='receipt' else TABLES[kind]
        if len(cols)!=len(values):raise ValueError('Incomplete site context')
        data[kind].append(dict(zip(cols,(None if v=='-' else bytes.fromhex(v).decode() for v in values))))
    return digest,data

def context_index(db,inst,data):
    refs={v['id']:v['site'].lower().strip() for v in data['site_reference']}
    canonical={v['site'].lower() for v in data['site_reference'] if v['origin']=='canonical'}
    assigns={};groups={}; linked=collections.defaultdict(set); hints={}; native=collections.defaultdict(set); originals={};legacy=[]
    notes={}
    for v in data['receipt']:
        name=v['name'];r=json.loads(v['row'])
        if name.startswith('inventory-location/v1/'):
            for change in r['changes']:
                if change['kind']=='assignment':assigns[change['key']]=change['after']
                elif change['kind']=='note' and change['key'].startswith('review/'):
                    notes[change['key']]=change['after']
                elif 'after_group' in change:groups[change['key']]=change['after_group']
        elif name.startswith('inventory-collection-location/'):
            hints['survey/'+name.split('/',1)[1]]=r.get('site','').lower()
        elif name.startswith('beacon-complete/') and r.get('survey'):
            native[r['survey']].add(name.split('/',1)[1])
        elif name.startswith('inventory-legacy-survey/'):
            legacy.append(r)
        elif name.startswith('ble-original/') and r.get('survey'):
            originals[name.split('/',1)[1]]=r['survey']
    for v in data['site_survey']:
        linked['survey/'+v['sid']].add(groups.get(refs.get(v['ref']),refs.get(v['ref'])))
    for item in legacy:
        cap=item.get('title',''); sid=item.get('session')
        if sid and cap: native[cap].add(sid)
        site=item.get('site','').strip().lower()
        if site in SITES and (cap or sid):
            linked['survey/'+sid if sid else 'capture/'+cap].add(site)

    def resolve(key):
        if key in assigns:
            return groups.get(assigns[key],assigns[key]),'reviewed assignment'
        sites=set(linked.get(key,()))
        if hints.get(key) in SITES: sites.add(hints[key])
        if len(sites)==1:
            return next(iter(sites)), ('linked site evidence' if key in linked else 'operator-selected recording location')
        return '', 'unassigned or conflicting'

    keys=set(assigns)|set(linked)|set(hints)
    resolved={key:resolve(key) for key in keys}
    # Only a one-to-one native title / session mapping supplies cross-representation evidence.
    peers=collections.defaultdict(set)
    for capture,sids in native.items():
        if len(sids)==1:
            a,b='capture/'+capture,'survey/'+next(iter(sids))
            peers[a].add(b); peers[b].add(a)
    for sid,original in originals.items():
        peers['survey/'+sid].add('survey/'+original)
    db.execute('DELETE FROM association WHERE installation=?',(inst,))
    db.execute('DELETE FROM segment WHERE installation=?',(inst,))
    for key in sorted(keys|set(peers)):
        site,proof=resolved.get(key,('',''))
        if key not in assigns and key in peers:
            sites={resolved[other][0] for other in peers[key] if other in resolved and resolved[other][0] in SITES}
            if site: sites.add(site)
            if len(sites)>1 or (key in linked and len(linked[key])>1):
                site=''
            elif len(sites)==1 and not site: site,proof=next(iter(sites)),'matching original capture or archive'
        if site not in SITES:continue
        if key.startswith('segment/'):
            _,sid,lo,hi=key.split('/')
            if int(lo)>=int(hi):raise ValueError('Invalid segment range')
            overlap=db.execute('SELECT 1 FROM segment WHERE installation=? AND session=? AND lo<? AND hi>?',(inst,sid,int(hi),int(lo))).fetchone()
            if overlap:raise ValueError('Conflicting segment assignments')
            db.execute('INSERT INTO segment VALUES(?,?,?,?,?)',(inst,sid,int(lo),int(hi),site))
        elif key.startswith(('survey/','capture/')):
            db.execute('INSERT INTO association VALUES(?,?,?,?)',(inst,key[7:] if key.startswith('survey/') else key,site,proof))
    db.execute('DELETE FROM expected WHERE installation=?',(inst,))
    db.execute('DELETE FROM registry_status WHERE installation=?',(inst,))
    db.execute('DELETE FROM review_status WHERE installation=?',(inst,))
    for row in data.get('familiar_identity',[]):
        db.execute('INSERT OR REPLACE INTO registry_status VALUES(?,?,?,?)',
                   (inst,row['protocol'],row['addr'],'operator familiarity'))
    for row in data.get('asset_identity',[]):
        db.execute('INSERT OR REPLACE INTO registry_status VALUES(?,?,?,?)',
                   (inst,row['protocol'],row['addr'],'disputed equipment assignment' if row['disputed']=='1'
                    else row['confidence']+' equipment association'))
    for key,value in notes.items():
        parts=key.split('/',2)
        if not value or len(parts)!=3 or parts[1] not in SITES or '|' not in parts[2]:continue
        protocol,address=parts[2].split('|',1)
        db.execute('INSERT OR IGNORE INTO review_status VALUES(?,?,?,?)',(inst,parts[1],protocol,address))
    canonical_ids={v['id'] for v in data['site_reference'] if v['origin']=='canonical'}
    for x in data['site_expectation']:
        site=groups.get(refs.get(x['ref']),refs.get(x['ref']))
        if site not in SITES or site in canonical and x['ref'] not in canonical_ids:continue
        db.execute('INSERT OR IGNORE INTO expected VALUES(?,?,?,?)',(inst,site,x['protocol'],x['addr'].upper()))
    for kind,rows in data.items():
        if kind in ('field_run','receiver_run'):
            for row in rows:
                for k in ('started','ended','measured','duration'):
                    if row.get(k) is not None:row[k]=int(row[k])
                survey(db,inst,kind,row)
        else:
            db.execute("DELETE FROM context WHERE installation=? AND kind=? AND "
                       "(kind<>'receipt' OR (ident NOT GLOB 'isolation/v1/*' AND ident NOT GLOB 'inventory-share/v1/*'))",(inst,kind))
            for x in rows:
                if kind=='receipt' and x['name'].startswith('isolation/v1/'):
                    merge_isolation(db,inst,x)
                    continue
                if kind=='receipt' and x['name'].startswith('inventory-share/v1/'):
                    merge_review(db,inst,x)
                    continue
                if kind=='receipt' and x['name'].startswith(('inventory-local-review/','inventory-review/')):
                    continue
                obj=packed(x);db.execute('INSERT INTO context VALUES(?,?,?,?)',(inst,kind,x.get('name') if kind=='receipt' else sha(obj.encode()),obj))

def sealed_dwell(name, data):
    """Allow only final receiver timing fields from dd_beacon_dwell.py."""
    doc = json.loads(data)
    required = {"frequency_mhz", "state", "requested_seconds", "listening_ms"}
    if not isinstance(doc, dict) or doc.keys() - required - {"started_ms"}:
        raise ValueError("Unexpected dwell fields")
    frequency, seconds = doc.get("frequency_mhz"), doc.get("requested_seconds")
    state, duration = doc.get("state"), doc.get("listening_ms")
    started = doc.get("started_ms", 0)
    if (type(frequency) is not int or name != f"{frequency}.dwell.json"
            or type(seconds) is not int or not 5 <= seconds <= 900
            or type(started) is not int or not 0 <= started <= 253402300799999):
        raise ValueError("Invalid dwell channel or interval")
    if state == "listening" and "listening_ms" not in doc:
        # Mutable. The next private refresh will pick up the final receipt.
        return False
    if (state not in ("complete", "cancelled", "low_storage", "capture_failed")
            or type(duration) is not int or not 0 <= duration <= 86400000
            or ((duration or state == "complete") and not started)):
        raise ValueError("Invalid dwell outcome")
    return True


def native_files(db,phone,inst,folder):
    root='"$HOME/.local/share/dd-pocket/rf-surveys"'
    listing = phone.command(
        'd=' + root + '; [ -d "$d" ] || exit 0; cd "$d" || exit 1; '
        'for f in */inventory.json */coverage.csv */recovery.json */wifi-hold.json '
        '*/[0-9][0-9][0-9][0-9].dwell.json; do '
        '[ ! -L "${f%/*}" ] && [ -f "$f" ] && [ ! -L "$f" ] || continue; '
        'sha256sum -- "$f" || exit 1; done'
    ).decode()
    saved = folder / 'native'
    saved.mkdir(mode=0o700, exist_ok=True)
    if saved.is_symlink():
        raise ValueError("Native report directory cannot be a link")
    verified = 0
    for line in listing.splitlines():
        digest, name = line.split(None, 1)
        parts = name.split('/')
        if (len(parts) != 2 or not re.fullmatch(r'[A-Za-z0-9_-]{1,96}', parts[0])
                or not re.fullmatch('[0-9a-f]{64}', digest)):
            raise ValueError('Unexpected native metadata path or digest')
        dwell = bool(re.fullmatch(r'[0-9]{4}[.]dwell[.]json', parts[1]))
        if not dwell and parts[1] not in ('inventory.json','coverage.csv','recovery.json','wifi-hold.json'):
            raise ValueError('Unexpected native metadata file')
        path = saved / digest
        limit = 4096 if dwell else 8388608
        if path.is_symlink():
            raise ValueError("Native report cannot be a link")
        if not path.is_file():
            data = phone.command(
                'p=' + root + '/' + shlex.quote(name) + '; [ ! -L "${p%/*}" ] && '
                '[ -f "$p" ] && [ ! -L "$p" ] && [ "$(wc -c < "$p")" -le '
                + str(limit) + ' ] && cat -- "$p"')
            if len(data) > limit or sha(data) != digest:
                raise ValueError('Native source changed; retry pending')
            if dwell and not sealed_dwell(parts[1], data):
                continue
            if parts[1].endswith('.json'):
                json.loads(data)
            write_atomic(path, data)
        if path.stat().st_size > limit:
            raise ValueError('Oversize native report')
        data = path.read_bytes()
        if sha(data) != digest:
            raise ValueError('Native original failed station readback')
        if dwell and not sealed_dwell(parts[1], data):
            continue
        with db:
            db.execute('INSERT OR IGNORE INTO artifact VALUES(?,?,?,?,?)',
                       (digest, str(path), 'native metadata', None, int(time.time()*1000)))
            db.execute('INSERT OR REPLACE INTO native_file VALUES(?,?,?,?,?)',
                       (inst, *parts, digest, len(data)))
        verified += 1
    return verified


def verify_gaps(phone, after, last, count, ceiling):
    # AnalysisExport.deletion replaces an original with a later removal row.
    # Never skip an unexplained hole, even when the remaining IDs are ordered.
    missing = last - after - count
    if not missing:
        return
    if missing < 0:
        raise ValueError('Invalid phone journal bounds')
    sql = f"""SELECT count(*) AS n FROM analysis_stream tomb
              WHERE tomb.kind='removed' AND tomb.src='' AND tomb.seq<={ceiling}
              AND tomb.k=CAST(CAST(tomb.k AS INTEGER) AS TEXT)
              AND CAST(tomb.k AS INTEGER) BETWEEN {after+1} AND {last}
              AND CAST(tomb.k AS INTEGER)<tomb.seq
              AND NOT EXISTS(SELECT 1 FROM analysis_stream a
                             WHERE a.seq=CAST(tomb.k AS INTEGER))"""
    if query(phone, sql, ('n',)) != [[str(missing)]]:
        raise ValueError('Unexplained phone journal gap')

def fetch(db,phone,batches=24,folder=None):
    inst,high,total=query(phone,'SELECT (SELECT id FROM analysis_instance) AS install,max(seq) AS high,count(*) AS n FROM analysis_stream',('install','high','n'))[0]
    high=int(high or 0)
    if not inst or not 1<=len(inst)<=80: raise ValueError('Missing installation identity')
    known=db.execute('SELECT id,cursor FROM installation').fetchall()
    if known and not any(k==inst for k,v in known):raise ValueError('Phone installation differs from configured archive')
    after=dict(known).get(inst,0); new=0
    if high<after: raise ValueError('Phone journal cursor is behind verified station history')
    verify_gaps(phone,0,high,int(total),high)
    for batch in range(batches):
        if after>=high:break
        sql=f"""SELECT a.seq seq,a.kind kind,a.k k,coalesce(o.sid,e.sid,'') sid,
        coalesce(o.t,e.t) t,coalesce(o.row,e.row) raw,e.kind event,o.src src
        FROM analysis_stream a LEFT JOIN observation o ON a.kind='observation' AND o.src=a.src AND o.k=a.k
        LEFT JOIN session_event e ON a.kind='event' AND e.seq=CAST(a.k AS INTEGER)
        WHERE a.seq>{after} AND a.seq<={high} ORDER BY a.seq LIMIT 512"""
        records=[]
        for seq,kind,key,sid,t,raw,event,src in query(phone,sql,('seq','kind','k','sid','t','raw','event','src')):
            seq=int(seq)
            if not (records[-1]['cursor'] if records else after) < seq <= high:
                raise ValueError('Out-of-order phone journal cursor')
            r={'record_id':inst+'/'+str(seq),'cursor':seq,'kind':kind}
            if kind=='removed':r['removed_record_id']=inst+'/'+key
            else:
                if not raw or not t:raise ValueError('Original unavailable at journal cursor')
                source=src if kind=='observation' else {'packet':'USB receiving radio','fix':'Handset location provider'}.get(event,'Receiver journal')
                r.update(kind='observation' if kind=='observation' else 'receiver_event',source=source,
                         original_session_id=sid,session_ref=sha((inst+'\n'+sid).encode()) if sid else '',
                         journal_time_ms=int(t),measurement={'retained_original':json.loads(raw)})
                if event:r['event_type']=event
                if source=='USB receiving radio':r['event_seq']=int(key)
            records.append(r)
        if not records:raise ValueError('Journal ended before verified upper cursor')
        last=records[-1]['cursor']
        verify_gaps(phone,after,last,len(records),high)
        with db:
            new+=write_block(db,('\n'.join(map(packed,records))+'\n').encode())
            # A legitimate removal may leave an older original in this private
            # archive. Check only the cursors supplied by this batch.
            keys=[r['cursor'] for r in records]
            placeholders=','.join('?' for _ in keys)
            if db.execute(f'SELECT count(*) FROM reading WHERE installation=? AND cursor IN ({placeholders})',(inst,*keys)).fetchone()[0]!=len(records):
                raise ValueError('Batch verification failed')
            db.execute('INSERT OR REPLACE INTO installation VALUES(?,?)',(inst,last));after=last
    native_count=native_files(db,phone,inst,folder) if folder is not None else None
    previous=db.execute('SELECT digest FROM context_checkpoint WHERE installation=?',(inst,)).fetchone()
    digest,ctx=context_snapshot(phone,previous[0] if previous else '')
    with db:
        if ctx is not None:
            context_index(db,inst,ctx)
            db.execute('INSERT OR REPLACE INTO context_checkpoint VALUES(?,?)',(inst,digest))
        home_signals.project(db,inst)
        latest=db.execute("SELECT session FROM survey WHERE installation=? AND ended>0 ORDER BY ended DESC LIMIT 1",(inst,)).fetchone()
        result='catching up' if after<high else 'verified' if new else 'nothing new'
        db.execute('INSERT OR REPLACE INTO refresh VALUES(?,?,?,?)',(inst,int(time.time()*1000),result,latest[0] if latest else ''))
    radio_index.refresh(db)
    return dict(outcome=result,cursor=after,phone_cursor=high,added=new,phone_rows=int(total),
                verified_native_files=native_count,site_context='updated' if ctx is not None else 'unchanged')

def main():
    p=argparse.ArgumentParser();p.add_argument('--analysis',type=Path);p.add_argument('--folder',type=Path);p.add_argument('--reference',type=Path);p.add_argument('--sha256');p.add_argument('--status',action='store_true')
    p.add_argument('--reindex',action='store_true',help='Resume local broadcast interpretation without contacting the handset')
    p.add_argument('--reindex-source',help='Only refresh this receiver source, keeping publication pending')
    p.add_argument('--max-rows',type=int,help='Pause after this many rows. Repeat to resume.')
    args=p.parse_args()
    if (args.reindex_source or args.max_rows is not None) and not args.reindex:
        p.error('Choose --reindex to bound or scope reinterpretation')
    if args.max_rows is not None and args.max_rows <= 0:
        p.error('--max-rows must be positive')
    if sum(bool(x) for x in (args.reindex,args.status,args.reference,args.analysis))>1:
        p.error('Choose a single operation')
    os.umask(0o077)
    offline=args.reindex or args.analysis or args.reference
    c=None if args.folder and offline else config()
    folder=args.folder or Path(c.get('history_directory',fallback='~/.local/share/meshdeck/pocket-history')).expanduser()
    status=folder/'status.json'
    if args.status:
        summary=json.loads(status.read_text()) if status.is_file() else {'outcome':'awaiting first verified refresh'}
        primary=Path.home()/'.local/state/dd-pocket-sync/status.json'
        if primary.is_file():
            original=json.loads(primary.read_text())
            summary['station_import']={k:original[k] for k in ('result','checked_at','last_success') if k in original}
        print(packed(summary));return
    folder.mkdir(mode=0o700,parents=True,exist_ok=True)
    if folder.stat().st_mode & 0o077:raise ValueError('History folder must be owner-private')
    with (folder/'write.lock').open('a') as lock:
        fcntl.flock(lock,fcntl.LOCK_EX | fcntl.LOCK_NB)
        with contextlib.closing(connect(folder)) as db:
            if args.reindex:
                total=0
                while args.max_rows is None or total < args.max_rows:
                    n=min(8192,args.max_rows-total) if args.max_rows is not None else 8192
                    processed=radio_index.refresh(db,n,source=args.reindex_source)
                    if not processed:break
                    total+=processed
                print('Journal rows checked:',total)
                return
            if args.reference or args.analysis:
                if not args.sha256: p.error('--sha256 is required')
                print('Verified rows added:',(backfill if args.reference else backfill_analysis)(db,args.reference or args.analysis,args.sha256));return
            try: info=fetch(db,Phone(c),folder=folder)
            except Exception as e:
                last=json.loads(status.read_bytes()) if status.exists() else {}
                last.update(outcome='retry pending',error=type(e).__name__,attempt_ms=int(time.time()*1000))
                write_atomic(status,packed(last).encode());raise
            info.update(last_success_ms=int(time.time()*1000));write_atomic(status,packed(info).encode());print(packed(info))

if __name__=='__main__':main()
