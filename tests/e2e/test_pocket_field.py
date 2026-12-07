"""Synthetic field screen. Only receiver location association and its accuracy may leave the index."""
from contextlib import closing
import json
from pathlib import Path
import sys
import tempfile
import time
import unittest
import sqlite3
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "tools/pocket_sync/screen"))
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "tools/pocket_sync"))
import server
import phone_activity
from test_pocket_sync import RX, TX, SID, archive, tables, store, rec, sync


class FieldTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.base = Path(tmp.name)
        self.path = self.base / "history.sqlite3"
        tables(self.path)
        self.survey = rec.read_survey(archive(self.base / "fixture.zip"), SID, RX)
        with closing(sync.sqlite3.connect(self.path)) as db, db:
            for row in self.survey.rows.values():
                store(db, row)
            for i, (node, observed, evidence) in enumerate([
                (TX, 100, {"transport":1, "payload":"private fixture"}),
                (RX, 102, {"transport":1}), (TX, 108, {"simulated":True}),
                (TX, 104, {"via_mqtt":True}), (TX, 2000, {"transport":1})]):
                db.execute("INSERT INTO network_observations VALUES(?,?,?,?,?,?,?,?,?)",
                           ("radio:"+RX, str(i), node, "packet", observed, 200, observed,
                            '{"rssi":-67}', json.dumps(evidence)))

    def test_real_clock_history_roles_bounds_and_privacy(self):
        data = server.feed(self.path, self.base/"status.json", RX, "all", "15m", current=120)
        self.assertEqual(data["totals"], {"radio":1, "pocket":2})
        self.assertEqual(data["newest"]["radio"], 100)
        self.assertEqual(sum(map(sum, data["buckets"].values())), 3)
        packet = next(e for e in data["events"] if e["source"]=="pocket" and e["kind"]=="packet")
        self.assertEqual((packet["node"],packet["receiver"],packet["accuracy"],packet["paired"]), (TX,RX,3.5,True))
        for field in ("latitude","longitude","private fixture","position_ref"):
            self.assertNotIn(field, json.dumps(data))
        self.assertEqual(server.feed(self.path,self.base/"status",RX,"pocket","15m",current=1800)["totals"],{"pocket":0})
        history=server.feed(self.path,self.base/"status",RX,"pocket","all",current=1800)
        self.assertEqual(history["totals"],{"pocket":2})
        old=server.feed(self.path,self.base/"status",RX,"pocket","15m",current=1800,until=101)
        self.assertTrue(old["history"])
        self.assertEqual((old["totals"],old["end"],old["generated"]),({"pocket":2},101,1800))
        self.assertEqual(server.feed(self.path,self.base/"status",RX,"radio","15m",current=1800,until=100)["totals"]["radio"],0)
        with self.assertRaises(ValueError):server.feed(self.path,self.base/"status",RX,"pocket","all",current=120,until=100)
        with closing(sync.sqlite3.connect(self.path)) as db, db:
            for n in range(150):
                db.execute("INSERT INTO network_observations VALUES(?,?,?,?,?,?,?,?,?)",
                           ("radio:"+RX,"large"+str(n),TX,"packet",100+n,300,100+n,'{"rssi":-80}','{"transport":1}'))
        data=server.feed(self.path,self.base/"status",RX,"radio","1h",current=500)
        self.assertEqual((data["totals"]["radio"],len(data["events"]),len(data["signals"])),(151,60,96))

    def test_archive_groups_do_not_duplicate_older_revisions_or_cache_as_live(self):
        sha="a"*64
        for sub in ("sessions","field-summaries"): (self.base/sub).mkdir()
        (self.base/"sessions"/(SID+".json")).write_text(json.dumps({"sha256":sha}))
        (self.base/"field-summaries"/(sha+".json")).write_text(json.dumps(dict(self.survey.summary,sha256=sha,records=2)))
        (self.base/"field-summaries"/("b"*64+".json")).write_text("unused old revision")
        out=server.archive_activity(self.base,None,200)
        self.assertEqual((out["sessions"],out["records"],out["pending"]),(1,2,0))
        self.assertEqual(server.archive_activity(self.base,120,200)["sessions"],0)
        group,rssi=rec.archive_group("android",{"kind":"observation","record":{"src":"Android Wi-Fi","class":"platform_cache","rssi":-70}})
        self.assertEqual((group,rssi),("Wi-Fi cached rows",None))
        (self.base/"sessions"/"missing.json").write_text('{"sha256":"../x"}')
        self.assertEqual(server.archive_activity(self.base,None,200)["pending"],1)

    def test_socket_peer_authorization_fails_closed(self):
        config={"allowed_ids":"owned-test-peer"}
        obj=object.__new__(server.FieldServer)
        obj.cfg=config;obj.peers={};obj.ids={"owned-test-peer"}
        with patch.object(server.subprocess,"run") as whois:
            whois.return_value.stdout=b'{"Node":{"StableID":"unlisted"}}'
            self.assertFalse(obj.verified_peer("100.64.0.12"))
            self.assertFalse(obj.verified_peer("127.0.0.1"))
            whois.return_value.stdout=b'{"Node":{"StableID":"owned-test-peer"}}'
            self.assertTrue(obj.verified_peer("100.64.0.11"))
            self.assertGreater(obj.peers["100.64.0.11"],time.monotonic())

    def test_active_handset_window_ignores_stale_runs_and_isolates_cache(self):
        with closing(sqlite3.connect(":memory:")) as db:
            db.executescript("""PRAGMA user_version=13;
                CREATE TABLE field_run(id,started,duration,state,ended);
                CREATE TABLE receiver_run(id,ended);
                CREATE TABLE observation(sid,t,src,category,signal);
                CREATE TABLE session_event(sid,t,kind);
                INSERT INTO field_run VALUES('active',1000,120,'collecting',NULL),('old',1000,1,'collecting',NULL);
                INSERT INTO observation VALUES('active',99100,'Bluetooth LE','advertisement',-62),
                ('active',99500,'Android Wi-Fi','platform_cache',-10),('old',99500,'Bluetooth LE','advertisement',-10),
                ('active',31000,'Bluetooth LE','advertisement',-10);
                INSERT INTO receiver_run VALUES('radio',NULL);
                INSERT INTO session_event VALUES('radio',99800,'fix'),('radio',99990,'packet');
            """)
            lines=[]
            for stmt in phone_activity.query(100000).split(';'):
                if stmt.strip():
                    cursor=db.execute(stmt)
                    lines.extend('|'.join("" if v is None else str(v) for v in row) for row in cursor)
            h=phone_activity.parse(lines,100)
            self.assertEqual((h["field_runs"],h["receiver_runs"]),(1,1))
            self.assertEqual(h["groups"]["BLE advertisements"],{"records":1,"last":99.1,"min":-62.0,"max":-62.0})
            self.assertNotIn("min",h["groups"]["Wi-Fi cached rows"])
            self.assertEqual(h["groups"]["Mesh packet journal rows"]["records"],1)
