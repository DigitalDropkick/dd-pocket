import contextlib
import json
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
                self.raw=b'asset_identity|626C65|41|7665726966696564|30\nasset_identity|77696669|43|7665726966696564|31\n'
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
            self.assertEqual(db.execute('SELECT address,status FROM registry_status ORDER BY address').fetchall(),
                             [('A','verified equipment association'),('C','disputed equipment assignment')])
            self.assertEqual(db.execute('SELECT site,address FROM review_status').fetchall(),[('home','B')])
            data['receipt'][0]['row']=packed({'changes':[{'kind':'note','key':'review/home/ble|B','after':''}]})
            context_index(db,'i',data)
            self.assertEqual(db.execute('SELECT count(*) FROM review_status').fetchone()[0],0)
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
