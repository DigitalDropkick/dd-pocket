import contextlib
import json
import shlex
import sqlite3
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[2]/'tools/pocket_sync'))
from history_store import *
from history_pull import context_index, context_snapshot, TABLES

def record(seq,sid='test',t=1000):
    return {'record_id':'synthetic-install/'+str(seq),'cursor':seq,'source':'Bluetooth LE','kind':'observation',
            'journal_time_ms':t,'original_session_id':sid,'measurement':{'retained_original':{'at':t,'addr':'02:00:5E:00:53:01','class':'advertisement','rssi':-55}}}

class History(unittest.TestCase):
    def test_context_digest_and_private_review(self):
        class Source:
            def __init__(self):
                self.calls=0
                self.raw=(b'asset|78|42656E6368\n'
                          b'asset_identity|626C65|41|78|7665726966696564|30\n'
                          b'asset_identity|77696669|43|78|7665726966696564|31\n')
            def command(self,cmd,**kwargs):
                self.calls+=1
                return (sha(self.raw)+'  -\n').encode() if cmd.endswith('| sha256sum') else self.raw
        source=Source()
        digest,data=context_snapshot(source)
        self.assertEqual(source.calls,2)
        self.assertEqual(context_snapshot(source,digest),(digest,None))
        self.assertEqual(source.calls,3)
        data['receipt']=[dict(name='inventory-location/v1/1',row=packed({'changes':[
            {'kind':'note','key':'review/home/ble|B','after':'reviewed'}]}))]
        with tempfile.TemporaryDirectory() as folder,contextlib.closing(connect(folder)) as db:
            context_index(db,'i',data)
            self.assertEqual(json.loads(db.execute("SELECT body FROM context WHERE kind='asset'").fetchone()[0])['name'],'Bench')
            self.assertEqual(db.execute('SELECT address,status FROM registry_status ORDER BY address').fetchall(),
                             [('A','verified equipment association'),('C','disputed equipment assignment')])
            self.assertEqual(db.execute('SELECT site,address FROM review_status').fetchall(),[('home','B')])
            data['receipt'][0]['row']=packed({'changes':[{'kind':'note','key':'review/home/ble|B','after':''}]})
            context_index(db,'i',data)
            self.assertEqual(db.execute('SELECT count(*) FROM review_status').fetchone()[0],0)
    def test_cycle_membership_receipts_reach_the_read_only_station_index(self):
        class Source:
            def command(self,cmd,**kwargs):
                key="coverage-owner/test-cycle/second-ble"
                row=packed({"source":"Bluetooth LE"})
                raw=("receipt|"+key.encode().hex()+"|"+row.encode().hex()+"\n").encode()
                read=cmd.removeprefix('set -o pipefail; ').removesuffix(' | sha256sum')
                if "name GLOB 'coverage-owner/*'" not in shlex.split(read)[-1]:
                    raw=b''
                return (sha(raw)+'  -\n').encode() if cmd.endswith('| sha256sum') else raw
        _,data=context_snapshot(Source())
        with tempfile.TemporaryDirectory() as folder,contextlib.closing(connect(folder)) as db:
            context_index(db,'installation',data)
            record=db.execute("SELECT body FROM context WHERE installation=? AND kind='receipt' AND ident=?",
                              ('installation','coverage-owner/test-cycle/second-ble')).fetchone()
            self.assertIsNotNone(record)
            self.assertEqual(json.loads(json.loads(record[0])['row']),{'source':'Bluetooth LE'})

    def test_late_overlap_conflict_and_restart(self):
        with tempfile.TemporaryDirectory() as folder:
            path=Path(folder)
            with contextlib.closing(connect(path)) as db:
                with db:self.assertEqual(write_block(db,packed(record(2,t=20)).encode()),1)
                with db:self.assertEqual(write_block(db,('\n'.join(map(packed,[record(1,t=30),record(2,t=20)]))).encode()),1)
                with self.assertRaises(ValueError),db:write_block(db,packed(record(2,t=29)).encode())
                r=record(1,t=30);body=(packed(r)+'\n').encode();pack=path/'period.zip'
                with zipfile.ZipFile(pack,'w') as z:
                    z.writestr('records.jsonl',body);z.writestr('SHA256SUMS',sha(body)+'  records.jsonl\n')
                self.assertEqual(backfill_analysis(db,pack,sha(pack.read_bytes())),0)
                self.assertEqual(backfill_analysis(db,pack,sha(pack.read_bytes())),0)
                self.assertFalse(db.execute('SELECT * FROM installation').fetchall())
            with contextlib.closing(connect(path)) as db:
                self.assertEqual(db.execute('SELECT count(*) FROM reading').fetchone()[0],2)
            with contextlib.closing(sqlite3.connect((path/'history.sqlite3').as_uri()+'?mode=ro',uri=True)) as reader:
                self.assertEqual(reader.execute('pragma journal_mode').fetchone()[0],'delete')
                self.assertEqual(reader.execute('SELECT count(*) FROM reading').fetchone()[0],2)
                self.assertFalse((path/'history.sqlite3-shm').exists())

    def test_declared_site_removal_and_segment(self):
        d={k:[] for k in (*TABLES,'receipt')}
        d['site_reference']=[dict(id='1',site='Home',origin='local'),dict(id='2',site='Acceptance',origin='local')]
        d['site_survey']=[dict(ref='1',sid='home-x'),dict(ref='2',sid='unknown')]
        d['receipt']=[dict(name='inventory-location/v1/1',row=json.dumps({'changes':[
            dict(kind='assignment',key='survey/removed',after=''),dict(kind='assignment',key='segment/home-x/1000/2000',after='car')]})),
            dict(name='inventory-collection-location/removed',row='{"site":"home"}')]
        with tempfile.TemporaryDirectory() as folder,contextlib.closing(connect(folder)) as db:
            context_index(db,'i',d);context_index(db,'i',d)
            self.assertEqual(db.execute('SELECT session,site FROM association').fetchall(),[('home-x','home')])
            self.assertEqual(db.execute('SELECT site,lo,hi FROM segment').fetchall(),[('car',1000,2000)])

    def test_home_days_incremental_late_readings_and_reviewed_moves(self):
        import datetime as dt
        import home_signals
        start=int(dt.datetime.fromisoformat('2026-03-08T04:59:57+00:00').timestamp()*1000)
        with tempfile.TemporaryDirectory() as folder,contextlib.closing(connect(folder)) as db:
            def add(seq,t,source,category,session='home-run'):
                item=record(seq,session,t)
                item['source']=source
                item['measurement']['retained_original']['class']=category
                if source=='Native Wi-Fi':
                    item['measurement']['retained_original']['survey']='held'
                write_block(db,packed(item).encode())
            db.execute("INSERT INTO association VALUES('synthetic-install','home-run','home','fixture')")
            db.execute("INSERT INTO association VALUES('synthetic-install','capture/held','home','fixture')")
            add(1,start+4000,'Bluetooth LE','advertisement')
            add(2,start+5000,'Android Wi-Fi','platform_cache')
            add(3,start+6000,'Native Wi-Fi','beacon','native-only')
            add(4,start+7000,'Android Wi-Fi','platform_update')
            add(5,start+8000,'Bluetooth LE','historical_import')
            home_signals.project(db,'synthetic-install')
            self.assertEqual(db.execute('SELECT sum(samples) FROM home_signal_day').fetchone()[0],3)
            add(6,start,'Bluetooth LE','advertisement')
            home_signals.project(db,'synthetic-install')
            home_signals.project(db,'synthetic-install')
            self.assertEqual(db.execute("SELECT day,samples FROM home_signal_day WHERE protocol='ble' ORDER BY day").fetchall(),
                [('2026-03-07',1),('2026-03-08',1)])
            db.commit()
            with self.assertRaises(RuntimeError), db:
                db.execute("INSERT INTO segment VALUES('synthetic-install','home-run',?,?,'car')",(start,start+5000))
                home_signals.project(db,'synthetic-install')
                raise RuntimeError('interrupted transaction')
            self.assertEqual(db.execute('SELECT sum(samples) FROM home_signal_day').fetchone()[0],4)
            with db:
                db.execute("UPDATE association SET site='car' WHERE session='home-run'")
                home_signals.project(db,'synthetic-install')
            self.assertEqual(db.execute('SELECT source,samples FROM home_signal_day').fetchall(),[('Native Wi-Fi',1)])
            self.assertEqual(db.execute('SELECT count(*) FROM reading').fetchone()[0],6)

class IsolationImport(unittest.TestCase):
    def test_repeat_and_older_copy(self):
        with tempfile.TemporaryDirectory() as folder,contextlib.closing(connect(folder)) as db:
            for n in (2,1):
                receipt={'name':'isolation/v1/example','row':packed(dict(id='example',session='test',marks=[dict(at=i) for i in range(n)]))}
                files={'records.jsonl':(packed(record(1))+'\n').encode(),'context/receipt.jsonl':(packed(receipt)+'\n').encode()}
                path=Path(folder)/'test.zip'
                with zipfile.ZipFile(path,'w') as z:
                    for k,v in files.items():z.writestr(k,v)
                    z.writestr('SHA256SUMS',''.join(sha(v)+'  '+k+'\n' for k,v in files.items()))
                digest=sha(path.read_bytes())
                self.assertEqual(backfill_analysis(db,path,digest),int(n==2))
                self.assertEqual(backfill_analysis(db,path,digest),0)
            self.assertEqual(len(json.loads(json.loads(db.execute("SELECT body FROM context").fetchone()[0])['row'])['marks']),2)
