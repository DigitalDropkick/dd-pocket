"""Private history tests. All radios, sessions and timestamps are synthetic."""

import datetime as dt
import json
import shlex
import sqlite3
import subprocess
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path
from unittest.mock import patch
from zoneinfo import ZoneInfo

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "tools/pocket_sync"))
import history_pull as pull
import history_store as store
import home_signals as home


class Source:
    """Execute the real extraction SELECTs against an in-memory Android schema."""

    def __init__(self):
        self.db = sqlite3.connect(":memory:")
        self.db.executescript("""
            CREATE TABLE analysis_instance(id);
            INSERT INTO analysis_instance VALUES('phone');
            CREATE TABLE analysis_stream(seq INTEGER PRIMARY KEY AUTOINCREMENT,kind,src,k TEXT,
                                         UNIQUE(kind,src,k));
            CREATE TABLE observation(src,k TEXT,sid,t,row);
            CREATE TABLE session_event(seq INTEGER PRIMARY KEY,sid,t,kind,row);
        """)
        self.fail = False

    def add(self, *keys):
        for seq in keys:
            self.db.execute(
                "INSERT INTO analysis_stream VALUES(?,'observation','Bluetooth LE',?)",
                (seq, seq),
            )
            self.db.execute(
                "INSERT INTO observation VALUES('Bluetooth LE',?,'survey',?,?)",
                (
                    seq,
                    1700000000000 + seq,
                    '{"class":"advertisement","addr":"A","rssi":-50}',
                ),
            )

    def command(self, script, **kwargs):
        args = shlex.split(script)
        assert "-readonly" in args and args[-1].startswith("SELECT")
        if self.fail and "a.seq>512" in args[-1]:
            raise TimeoutError
        return "".join("|".join(row) + "\n" for row in self.db.execute(args[-1])).encode()


def observation(cursor, source="Bluetooth LE", kind="advertisement", **raw):
    return {
        "record_id": f"phone/{cursor}",
        "cursor": cursor,
        "source": source,
        "kind": "receiver_event" if source.startswith("USB") else "observation",
        "journal_time_ms": raw.get("at", 1700000000000),
        "original_session_id": "survey",
        "measurement": {"retained_original": {"class": kind, "addr": "A", **raw}},
    }


def journal(*records):
    return "".join(store.packed(r) + "\n" for r in records).encode()


class PrivateWriter(unittest.TestCase):
    def setUp(self):
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.folder = Path(directory.name)
        self.db = store.connect(self.folder)
        self.addCleanup(self.db.close)
        self.source = Source()
        self.addCleanup(self.source.db.close)
        quiet = patch.object(pull, "context_snapshot", return_value=("same", None))
        quiet.start()
        self.addCleanup(quiet.stop)

    def rows(self, sql):
        return self.db.execute(sql).fetchall()

    def test_channel_receipts_use_private_metadata_path_without_journal_rows(self):
        root = self.folder / ".local/share/dd-pocket/rf-surveys"
        cap = root / "synthetic"
        cap.mkdir(parents=True)
        meta = dict(frequency_mhz=2412, requested_seconds=60,
                    started_ms=1700000000000, state="listening")
        path = cap / "2412.dwell.json"
        path.write_text(json.dumps(meta))
        (cap / "notes.json").write_text("{}")
        (cap / "packet.pcap").write_bytes(b"never transfer")
        (cap / "5240.dwell.json").symlink_to(path)
        (root / "other").symlink_to(cap, target_is_directory=True)
        (cap / "inventory.json").write_text("{}")
        def command(script):
            return subprocess.check_output(["sh", "-c", script], env={"HOME": str(self.folder), "PATH": "/usr/bin:/bin"})
        self.source.command = command
        def sync():
            return pull.native_files(self.db, self.source, "phone", self.folder)
        self.assertEqual(sync(), 1)
        meta.update(state="cancelled", listening_ms=18500)
        path.write_text(json.dumps(meta))
        self.assertEqual(sync(), 2)
        self.assertEqual(sync(), 2)
        self.assertEqual(self.rows("SELECT count(*) FROM reading"), [(0,)])
        self.assertEqual(self.rows("SELECT count(*) FROM native_file"), [(2,)])
        digest = store.sha(path.read_bytes())
        original = self.folder / "native" / digest
        self.assertEqual(original.read_bytes(), path.read_bytes())
        # The same content at another channel must be validated even on a cache hit.
        (cap / "2462.dwell.json").write_bytes(original.read_bytes())
        with self.assertRaisesRegex(ValueError, "channel"):
            sync()

    def test_untrusted_or_malformed_timing_data(self):
        good = dict(frequency_mhz=2412, requested_seconds=60, state="complete",
                    started_ms=1700000000000, listening_ms=60013)
        for extra in (dict(note="withheld"), dict(listening_ms=True),
                      dict(state="unrecognized"), dict(started_ms=None),
                      dict(requested_seconds=-1), dict(frequency_mhz=5000)):
            with self.subTest(extra=extra), self.assertRaises(ValueError):
                pull.sealed_dwell("2412.dwell.json", json.dumps(dict(good, **extra)))

    def test_unexplained_missing_cursor_and_later_tombstone(self):
        self.source.add(1, 3)
        with self.assertRaisesRegex(ValueError, "Unexplained"):
            pull.fetch(self.db, self.source)
        self.assertEqual(self.rows("SELECT * FROM installation"), [])
        self.source.db.execute("INSERT INTO analysis_stream VALUES(4,'removed','','2')")
        result = pull.fetch(self.db, self.source)
        self.assertEqual((result["cursor"], result["added"]), (4, 3))
        self.assertEqual(
            self.rows("SELECT cursor FROM reading ORDER BY cursor"), [(1,), (3,), (4,)]
        )
        self.assertEqual(pull.fetch(self.db, self.source)["added"], 0)
        # A new gap behind the checkpoint also fails until explained.
        self.source.db.execute("DELETE FROM analysis_stream WHERE seq=1")
        with self.assertRaisesRegex(ValueError, "Unexplained"):
            pull.fetch(self.db, self.source)
        self.source.db.execute("INSERT INTO analysis_stream VALUES(5,'removed','','1')")
        self.assertEqual(pull.fetch(self.db, self.source)["added"], 1)
        self.assertEqual(self.rows("SELECT count(*) FROM reading"), [(4,)])

    def test_interrupted_pull_restores_only_last_verified_batch(self):
        self.source.add(*range(1, 515))
        self.source.fail = True
        with self.assertRaises(TimeoutError):
            pull.fetch(self.db, self.source)
        self.assertEqual(self.rows("SELECT * FROM installation"), [("phone", 512)])
        self.assertEqual(self.rows("SELECT count(*) FROM reading"), [(512,)])
        self.assertFalse(self.rows("SELECT * FROM refresh"))
        self.source.fail = False
        result = pull.fetch(self.db, self.source)
        self.assertEqual((result["cursor"], result["added"]), (514, 2))
        self.assertEqual(pull.fetch(self.db, self.source)["added"], 0)
        self.assertEqual(self.rows("PRAGMA integrity_check"), [("ok",)])

    def test_batch_reordering_and_bad_removal_never_cover_missing_rows(self):
        self.source.add(1, 2)
        command = self.source.command

        def reorder(script, **kwargs):
            data = command(script, **kwargs)
            if "a.seq>0" in script:
                return b"\n".join(reversed(data.splitlines()))
            return data

        with (
            patch.object(self.source, "command", reorder),
            self.assertRaisesRegex(ValueError, "order"),
        ):
            pull.fetch(self.db, self.source)
        self.assertEqual(self.rows("SELECT count(*) FROM reading"), [(0,)])
        self.source.db.execute("INSERT INTO analysis_stream VALUES(4,'removed','','1')")
        with self.assertRaisesRegex(ValueError, "Unexplained"):
            pull.fetch(self.db, self.source)

    def test_live_usb_sequence_is_event_id_not_cursor(self):
        self.source.db.execute("INSERT INTO analysis_stream VALUES(1,'event','','71')")
        self.source.db.execute(
            "INSERT INTO session_event VALUES(71,'survey',1700000000000,'packet',?)",
            ('{"class":"fresh","source":"!00000001"}',),
        )
        self.assertEqual(pull.fetch(self.db, self.source)["added"], 1)
        self.assertEqual(self.rows("SELECT ident,event_seq FROM packet_ref"), [(1, 71)])

    def test_v1_replay_can_link_without_editing_originals(self):
        old = observation(1, "USB receiving radio", "fresh")
        normal = observation(2, "LoRa", "fresh", session="survey", key="survey/71")
        # Simulate the old projection before the additive table existed.
        self.db.execute("DROP TABLE packet_ref")
        self.db.executescript(store.SCHEMA)
        with self.db:
            self.assertEqual(store.write_block(self.db, journal(old, normal)), 2)
        original = self.rows("SELECT digest,data FROM block")
        self.assertEqual(self.rows("SELECT ident,event_seq FROM packet_ref"), [(2, 71)])
        enriched = dict(old, event_seq=71)
        with self.db:
            self.assertEqual(store.write_block(self.db, journal(enriched, normal)), 0)
            self.assertEqual(store.write_block(self.db, journal(old, normal)), 0)
        self.assertEqual(
            self.rows("SELECT ident,event_seq FROM packet_ref ORDER BY ident"),
            [(1, 71), (2, 71)],
        )
        with self.assertRaisesRegex(ValueError, "Conflicting packet"), self.db:
            store.write_block(self.db, journal(dict(old, event_seq=72)))
        self.assertEqual(self.rows("SELECT digest,data FROM block"), original)
        self.assertEqual(self.rows("PRAGMA user_version"), [(1,)])
        with self.assertRaisesRegex(ValueError, "journal identity"):
            store.unpack(dict(old, record_id="phone/01"))

    def test_measured_eastern_day_and_evidence_survive_delayed_ingest(self):
        self.db.execute("INSERT INTO association VALUES('phone','survey','home','operator')")
        t = int(
            dt.datetime(2026, 11, 1, 23, 59, 58, tzinfo=ZoneInfo("America/New_York")).timestamp()
            * 1000
        )
        with self.db:
            store.write_block(
                self.db,
                journal(
                    observation(1, at=t, ingested_at=t + 60000),
                    observation(2, at=t - 100),
                    observation(3, kind="cached", at=t),
                    observation(4, "Native Wi-Fi", "dwell_summary", at=t),
                    observation(5, "Bluetooth LE", "beacon", at=t),
                ),
            )
            home.project(self.db, "phone")
        with self.db:
            store.write_block(self.db, journal(observation(6, at=t - 2000)))
            home.project(self.db, "phone")
            home.project(self.db, "phone")
        self.assertEqual(
            self.rows("SELECT day,samples,first_ms,last_ms,evidence_id FROM home_signal_day"),
            [("2026-11-01", 3, t - 2000, t, 1)],
        )
        self.assertEqual(self.rows("SELECT count(*) FROM reading"), [(6,)])

    def archive(self, trial, *, damaged=False):
        path = self.folder / "fixture.zip"
        receipt = {"name": "isolation/v1/test", "row": store.packed(trial)}
        members = {
            "manifest.json": b'{"installation_id":"phone"}',
            "records.jsonl": b"",
            "context/receipt.jsonl": journal(receipt),
        }
        with zipfile.ZipFile(path, "w") as z:
            for name, data in members.items():
                z.writestr(name, data)
            z.writestr(
                "SHA256SUMS",
                "".join(
                    store.sha(b"bad" if damaged else data) + "  " + name + "\n"
                    for name, data in members.items()
                ),
            )
        return store.backfill_analysis(self.db, path, store.sha(path.read_bytes()))

    def test_zero_row_context_edit_log_is_monotonic_and_replay_safe(self):
        started = {
            "id": "test",
            "session": "s",
            "started": 100,
            "items": ["Fixture"],
            "timed": True,
            "targets": {"0": "A"},
            "references": ["B"],
            "marks": [{"at": 100}],
        }
        sealed = dict(
            started,
            ended=301,
            marks=[{"at": 100}, {"at": 201}, {"at": 301, "end": True}],
        )
        edited = dict(
            sealed,
            edits=[{"index": 1, "action": "correct", "at": 401, "actual_at": 202}],
        )
        for value in (started, sealed, edited, sealed, edited):
            self.assertEqual(self.archive(value), 0)
        data = {key: [] for key in (*pull.TABLES, "receipt")}
        data["receipt"] = [{"name": "isolation/v1/test", "row": store.packed(started)}]
        pull.context_index(self.db, "phone", data)
        self.db.commit()
        for conflict in (
            dict(edited, session="other"),
            dict(edited, ended=400),
            dict(edited, targets={"0": "D"}),
            dict(edited, edits=[{"index": 1, "at": 400, "action": "undo"}]),
        ):
            with self.assertRaisesRegex(ValueError, "Conflicting"):
                self.archive(conflict)
        with self.assertRaisesRegex(ValueError, "member hash"):
            self.archive(edited, damaged=True)
        (body,) = self.rows("SELECT body FROM context WHERE kind='receipt'")[0]
        self.assertEqual(json.loads(json.loads(body)["row"]), edited)
        self.assertFalse(self.rows("SELECT * FROM installation"))
        self.assertFalse(self.rows("SELECT * FROM reading"))


if __name__ == "__main__":
    unittest.main()
