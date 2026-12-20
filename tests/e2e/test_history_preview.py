"""Read-only sampling boundary with in-memory Android and a temporary station folder."""

import io
import json
import os
import shlex
import sqlite3
import sys
import tempfile
import unittest
from contextlib import closing, redirect_stdout
from pathlib import Path
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "tools/pocket_sync"))
import preview


class Phone:
    """The fixture exposes only the same aggregate SELECT output as the device."""

    def __init__(self, now):
        self.now = now
        self.queries = []

    def command(self, script, root, timeout):
        self.queries.append(self.now())
        assert root and timeout == 7 and "-readonly" in script
        sql = shlex.split(script)[-1].replace(
            "(cast(strftime('%s','now') as integer)*1000+999)", str(round(self.now() * 1000))
        )
        assert "query_only=ON" in sql and "SELECT row" not in sql
        with closing(sqlite3.connect(":memory:")) as db:
            db.executescript("""
                PRAGMA user_version=13;
                CREATE TABLE field_run(id,started,duration,state,ended);
                CREATE TABLE receiver_run(id,ended);
                CREATE TABLE session_event(sid,t,kind,row);
                CREATE TABLE observation(sid,t,src,category,signal,row);
                INSERT INTO field_run VALUES('open',1000,300,'collecting',NULL),
                                            ('closed',1000,300,'saved',99000);
                INSERT INTO receiver_run VALUES('radio',NULL);
                INSERT INTO observation VALUES
                    ('open',99900,'Bluetooth LE','advertisement',-50,'private-a'),
                    ('open',99800,'Bluetooth LE','advertisement',2,'private-b'),
                    ('open',40000,'Bluetooth LE','advertisement',-99,'old'),
                    ('open',100001,'Bluetooth LE','advertisement',-98,'future'),
                    ('closed',99000,'Bluetooth LE','advertisement',-20,'closed'),
                    ('open',99990,'Android Wi-Fi','platform_cache',-30,'private-cache'),
                    ('native-journal',99999,'Native Wi-Fi','beacon',-55,'private-wifi'),
                    ('unrelated',99998,'Bluetooth LE','advertisement',-40,'private-other');
                INSERT INTO session_event VALUES('radio',99900,'fix','private-location'),
                                                ('radio',99930,'packet','private-payload');
            """)
            lines = [str(int(self.now()))]
            for statement in sql.split(";"):
                if statement.strip():
                    rows = db.execute(statement)
                    lines.extend("|".join("" if v is None else str(v) for v in row) for row in rows)
            assert db.execute("PRAGMA query_only").fetchone()[0] == 1
            return "\n".join(lines).encode()


class StationPreview(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)
        self.path = self.folder / preview.NAME
        self.t = 100
        self.phone = Phone(lambda: self.t)
        for mock in (
            patch.object(preview, "elapsed", lambda: self.t),
            patch.object(preview.time, "time", lambda: self.t),
            patch.object(preview.time, "sleep", self.advance),
        ):
            mock.start()
            self.addCleanup(mock.stop)

    def advance(self, seconds):
        self.t += seconds

    def run_sample(self, watch=False):
        self.output = io.StringIO()
        with redirect_stdout(self.output):
            return preview.run(self.phone, self.folder, watch)

    def test_default_single_sample_only_permitted_aggregates(self):
        self.assertTrue(self.run_sample())
        self.assertEqual(self.phone.queries, [100])
        self.assertEqual(self.path.stat().st_mode & 0o777, 0o600)
        self.assertEqual(list(self.folder.iterdir()), [self.path])
        text = self.path.read_text()
        self.assertNotIn("private", text + self.output.getvalue())
        self.assertNotIn("native-journal", text)
        data = json.loads(text)
        self.assertEqual((data["field_runs"], data["receiver_runs"]), (1, 1))
        self.assertEqual(data["expires_ms"] - data["checked_ms"], 30000)
        groups = {g["label"]: g for g in data["groups"]}
        self.assertEqual(groups["Native Wi-Fi beacons"]["records"], 1)
        self.assertEqual(groups["BLE advertisements"]["records"], 2)
        self.assertEqual(groups["BLE advertisements"]["max"], 2)
        self.assertIsNone(groups["Wi-Fi cached rows"]["max"])
        self.assertEqual(groups["Mesh packet journal rows"]["records"], 1)
        self.assertEqual(groups["Receiver fixes"]["records"], 1)

    def test_relay_sends_only_aggregate_without_local_publication(self):
        sent = []
        with redirect_stdout(io.StringIO()):
            self.assertTrue(preview.run(self.phone, self.folder, send=sent.append))
        self.assertFalse(self.path.exists())
        self.assertEqual(len(sent), 1)
        self.assertNotIn(b"private", sent[0])
        self.assertEqual(json.loads(sent[0])["window_s"], 60)

    def test_bounded_watch_and_suspended_clock_do_not_catch_up(self):
        self.assertTrue(self.run_sample(watch=True))
        self.assertEqual(self.phone.queries, list(range(100, 220, 15)))
        self.assertEqual(json.loads(self.path.read_text())["expires_ms"], 220000)
        self.phone.queries.clear()
        with patch.object(preview.time, "sleep", lambda delay: self.advance(170)):
            self.run_sample(watch=True)
        self.assertEqual(len(self.phone.queries), 1)

    def test_failure_removes_current_measurements_and_prevents_retries(self):
        self.assertTrue(self.run_sample())
        with patch.object(
            self.phone, "command", side_effect=preview.SyncError("private-failure")
        ) as f:
            self.assertFalse(self.run_sample(watch=True))
            self.assertEqual(f.call_count, 1)
        self.assertNotIn("private-failure", self.output.getvalue() + self.path.read_text())
        value = json.loads(self.path.read_text())
        self.assertEqual((value["state"], value["groups"]), ("disconnected", []))
        with patch.object(self.phone, "command", return_value=b"1\n"):
            self.assertFalse(self.run_sample())
        self.assertEqual(json.loads(self.path.read_text())["state"], "clock_uncertain")
        with patch.object(
            self.phone, "command", return_value=b"100\nV|13\nA|1\nU|1\nG|forbidden|1|99500||\n"
        ):
            self.assertFalse(self.run_sample())
        self.assertNotIn("forbidden", self.path.read_text())

    def test_unsafe_target_and_nonprivate_folder_are_rejected_before_query(self):
        self.path.symlink_to(self.folder / "untouched")
        with self.assertRaises(ValueError):
            self.run_sample()
        os.chmod(self.folder, 0o750)
        try:
            with self.assertRaises(ValueError):
                self.run_sample()
        finally:
            os.chmod(self.folder, 0o700)
        self.assertFalse(self.phone.queries)


if __name__ == "__main__":
    unittest.main()
