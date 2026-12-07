"""Synthetic station imports. Tests never contact the phone or the operational MeshDeck."""
from contextlib import closing
import configparser
import copy
import hashlib
import json
from pathlib import Path
import sqlite3
import sys
import tempfile
import unittest
from unittest.mock import patch
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "tools/pocket_sync"))
import pocket_records as rec
import pocket_sync as sync
from restore_legacy import restore

SID = "a" * 32
RX = "!00000001"
TX = "!00000002"


def archive(path, packets=None, *, node=RX, checksum=None, extra=None):
    head = dict(schema="dd-pocket-survey-v1", source="receiver",
                session=dict(id=SID, node=node, ended=110.0, gps=1))
    body = [head]
    for seq, p in enumerate(packets if packets is not None else [packet()], 1):
        body.append(dict(kind="packet", seq=seq, record=p))
    raw = b"".join((json.dumps(r) + "\n").encode() for r in body)
    total = checksum or hashlib.sha256(raw).hexdigest()
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("survey.jsonl", raw)
        z.writestr("SHA256SUMS", total + "  survey.jsonl\n")
        if extra:
            z.writestr(extra, "x")
    return path


def packet():
    return {"class": "fresh", "via_mqtt": False, "transport": 1, "source": TX, "receiver_node": RX,
            "time": 100.8, "rx_time": 100, "gps_reason": "paired",
            "observer_gps": {"time": 100.4329, "lat": 1.0, "lon": 2.0, "accuracy_m": 3.5},
            "rssi": -73, "snr": -0.5, "hop_start": 4, "hop_limit": 2, "relay_node": 17,
            "packet_id": 512, "path": "relayed"}


def tables(path):
    with closing(sqlite3.connect(path)) as db, db:
        db.executescript("""
        CREATE TABLE network_observations(scope,ident,node,kind,observed,ingested,measurement_time,
        measurements,evidence,PRIMARY KEY(scope,ident));
        CREATE TABLE station_receipts(scope,event_ident,station_id,packet_key,observed,PRIMARY KEY(scope,event_ident));
        """)


def store(db, row):
    db.execute("INSERT OR IGNORE INTO network_observations VALUES(?,?,?,?,?,?,?,?,?)",
               (sync.SCOPE, row["ident"], row["node"], row["kind"], row["observed"], 120,
                row["measurement_time"], json.dumps(row["measurements"]), json.dumps(row["evidence"])))
    db.execute("INSERT OR IGNORE INTO station_receipts VALUES(?,?,?,NULL,?)",
               (sync.SCOPE, row["ident"], sync.SCOPE, row["observed"]))


class TestSync(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)

    def test_pairing_roles_and_determinism(self):
        z = archive(self.root / "one.zip", [packet(), packet()])
        result = rec.read_survey(z, SID, RX)
        self.assertEqual((result.records, len(result.rows)), (3, 3))
        pos, first, second = result.rows.values()
        self.assertEqual(pos["node"], RX)
        self.assertEqual(first["node"], TX)
        self.assertEqual(first["measurements"]["receiver_position_id"], pos["ident"])
        self.assertTrue(pos["ident"].endswith("/receiver/100432"))
        self.assertEqual(first["evidence"]["relay_node"], 17)
        self.assertEqual(first["measurements"]["packet_id"], 512)
        self.assertNotIn("position", first["measurements"])
        self.assertEqual(rec.read_survey(z, SID, RX).rows, result.rows)

    def test_scope_missing_fixes_and_privacy(self):
        changes = [{"class":"historical"}, {"class":"local"}, {"via_mqtt":True}, {"via_mqtt":None},
                   {"source": RX}, {"transport":0}, {"observer_gps":None}, {"gps_reason":"stale"},
                   {"time":150}, {"rx_time":125}, {"rssi":None}]
        z = archive(self.root / "excluded.zip", [dict(packet(), **c) for c in changes])
        res = rec.read_survey(z, SID, RX)
        self.assertFalse(res.rows)
        self.assertEqual(sum(res.excluded.values()),len(changes))
        good = dict(packet(), private_text="synthetic secret", payload="synthetic content", snr=None)
        z = archive(self.root / "p.zip", [good])
        output = rec.encoded(rec.read_survey(z,SID,RX).rows)
        self.assertNotIn("synthetic",output)
        self.assertNotIn('"snr"',output)

    def test_conflicting_receivers_and_bad_archives(self):
        for name, options in [
            ("session",{"node":TX}), ("packet",{"packets":[dict(packet(),receiver_node=TX)]}),
            ("checksum",{"checksum":"0"*64}), ("path",{"extra":"../skip"}),
            ("bad field",{"packets":[dict(packet(),hop_start="2")]})]:
            with self.subTest(name=name):
                with self.assertRaises(rec.SyncError):
                    rec.read_survey(archive(self.root / (name+".zip"),**options),SID,RX)

    def test_legacy_fills_missing_only_preserving_ingestion(self):
        db, baseline = self.root/"history.sqlite3", self.root/"prior.sqlite3"
        rows = rec.read_survey(archive(self.root/"one.zip"),SID,RX).rows
        legacy = copy.deepcopy(list(rows.values())[-1])
        for k in ("packet_id","receiver_position_id","path"):
            del legacy["measurements"][k]
        legacy["measurements"]["antenna_label"]="fixture"
        for p in (db,baseline):
            tables(p)
            with closing(sqlite3.connect(p)) as cx, cx:
                store(cx,list(rows.values())[0]);store(cx,legacy)
        self.assertEqual(sync.fill_legacy(db,rows,baseline,self.root/"audit"),1)
        self.assertEqual(sync.fill_legacy(db,rows,baseline,self.root/"audit"),0)
        with closing(sqlite3.connect(db)) as cx, cx:
            self.assertEqual(sync.station_verify(cx,rows),(0,[]))
            self.assertEqual(cx.execute("select distinct ingested from network_observations").fetchall(),[(120,)])
            self.assertEqual(sync.existing(cx,legacy["ident"])["measurements"]["antenna_label"],"fixture")
            changed = copy.deepcopy(rows);changed[legacy["ident"]]["measurements"]["rssi"]=-49
            with self.assertRaises(rec.SyncError):sync.station_verify(cx,changed)
        body=json.loads(next((self.root/"audit").glob("*.json")).read_bytes())
        self.assertEqual(json.loads(body["before"]),legacy["measurements"])
        self.assertEqual(restore(db,baseline,self.root/"audit"),1)
        self.assertEqual(restore(db,baseline,self.root/"audit",True),1)
        self.assertEqual(restore(db,baseline,self.root/"audit",True),0)
        with closing(sqlite3.connect(db)) as cx:
            self.assertEqual(sync.existing(cx,legacy["ident"]),legacy)

    def test_offline_repeat_retained_versions_and_restore_readback(self):
        p = self.root; db=p/"history.sqlite3";tables(db)
        remote=archive(p/"remote.zip")
        stage=p/"staging";stage.mkdir()
        state=p/"state";state.mkdir()
        cfg=configparser.ConfigParser();cfg['sync']=dict(receiver=RX,staging=str(stage),database=str(db),
            legacy_backup=str(p/"backup.sqlite3"),meshdeck="/fixture/meshdeck",phone_status="no")
        class Source:
            online=True
            def inventory(self):
                if not self.online:raise rec.SyncError("Phone unreachable")
                return {SID:rec.digest(remote)}
            def pull(self,sid,sha,out):out.write(remote.read_bytes());out.flush()
        calls=[]
        def importer(args,**kwargs):
            self.assertEqual(args[-2:],["--station","dd-pocket"])
            rows=[json.loads(l) for l in Path(args[-3]).read_text().splitlines()]
            with closing(sqlite3.connect(db)) as cx, cx:
                before=cx.execute("select count(*) from network_observations").fetchone()[0]
                for row in rows:store(cx,row)
                added=cx.execute("select count(*) from network_observations").fetchone()[0]-before
            calls.append(added)
            return type("Result",(),dict(stdout=json.dumps(dict(station_scope=sync.SCOPE,imported_observations=added)),returncode=0))()
        source=Source()
        with patch.object(sync.subprocess,"run",side_effect=importer):
            dry=sync.run(cfg["sync"],source,state,True)
            self.assertEqual(dry['would_import'],2);self.assertFalse(calls);self.assertEqual(list(state.iterdir()),[])
            live=sync.run(cfg["sync"],source,state)
            self.assertEqual((live["imported"],live["positions"],len(calls)),(2,1,1))
            again=sync.run(cfg["sync"],source,state)
            self.assertEqual((again['transferred'],again['imported'],len(calls)),(0,0,1))
            source.online=False
            offline=sync.run(cfg['sync'],source,state)
            self.assertEqual(offline['result'],'retry pending');self.assertEqual(offline['last_success'],again['last_success'])
            source.online=True
            with closing(sqlite3.connect(db)) as cx, cx:
                cx.execute("DELETE FROM network_observations WHERE kind='packet'")
            repaired=sync.run(cfg['sync'],source,state)
            self.assertEqual(repaired['imported'],1)
            archive(remote,[packet(),dict(packet(),**{"class":"local"})])
            changed=sync.run(cfg['sync'],source,state)
            self.assertEqual((changed['transferred'],changed['imported']),(1,0))
            self.assertEqual(len(list((stage/'.pocket-sync/archives').glob('*.zip'))),2)
            previously_accepted=(state/'sessions'/(SID+'.json')).read_bytes()
            archive(remote,[])
            rejected=sync.run(cfg['sync'],source,state)
            self.assertEqual(rejected['result'],'partial')
            self.assertIn('retracts',rejected['errors'][0]['reason'])
            self.assertEqual((state/'sessions'/(SID+'.json')).read_bytes(),previously_accepted)
            self.assertEqual(rejected['database_packets'],1)
            receipt=next((state/'receipts').glob('*.json'))
            obj=json.loads(receipt.read_text());obj["records"]+=1
            with self.assertRaises(rec.SyncError):sync.receipt_check(obj,SID,obj["sha256"])


if __name__ == "__main__":
    unittest.main()
