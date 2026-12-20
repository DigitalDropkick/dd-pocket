"""Isolated Sweep reanalysis, receipt and private station comparison tests."""

import hashlib
import json
import sqlite3
import sys
import tempfile
import unittest
import zipfile
from contextlib import closing
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools/pocket_sync"))
import history_store
import sweep_audit

VECTOR = json.loads((ROOT / "tests/fixtures/rc3/radio-id.json").read_text())[0]


def observed(key, src="Bluetooth LE", session="local"):
    at = 1730000000000 + key
    data = {
        "src": src,
        "session": session,
        "at": at,
        "key": str(key),
        "class": {"Bluetooth LE": "advertisement", "LoRa": "fresh"}.get(src, "beacon"),
        "name": "Hidden fixture",
        "metadata": VECTOR["meta"],
    }
    return {"src": src, "t": at, "k": str(key), "sid": session, "row": data}


def event(seq):
    return {
        "seq": seq,
        "kind": "packet",
        "sid": "local",
        "t": 1730000000003,
        "row": {"class": "fresh", "rssi": -88},
    }


def station(r, n, inst):
    if "src" in r:
        k, src = "observation", r["src"]
    else:
        k, src = "receiver_event", "USB receiving radio"
    data = {
        "record_id": f"{inst}/{n}",
        "cursor": n,
        "kind": k,
        "source": src,
        "original_session_id": r["sid"],
        "journal_time_ms": r["t"],
        "measurement": {"retained_original": r["row"]},
    }
    if "seq" in r:
        data.update(event_type=r["kind"], event_seq=r["seq"])
    return data


class TestSweep(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.dir = Path(temporary.name)
        self.file = self.dir / "sweep.zip"
        self.history = self.dir / "history.sqlite3"
        self.private = self.dir / "derived"
        self.rows = [observed(1), observed(2, "LoRa")]
        self.events = [event(3)]
        self.meta = {
            "schema": "dd-pocket-sweep-v1",
            "run": "sample",
            "limitations": ["Private detail"],
            "counts": {
                "observations": 2,
                "receiver_events": 1,
                "writer_receipts": 0,
                "receiver_runs": 0,
                "field_runs": 0,
            },
        }

    def write(self, *, tamper=False, extra=None):
        body = {name: b"" for name in sweep_audit.REQUIRED}
        body["manifest.json"] = json.dumps(self.meta).encode()
        for name, rows in [
            ("observations.jsonl", self.rows),
            ("receiver-events.jsonl", self.events),
            ("ownership.jsonl", [{"name": "coverage-owner/sample/local", "row": {}}]),
        ]:
            body[name] = b"".join((json.dumps(v) + "\n").encode() for v in rows)
        body.update(extra or {})
        body["SHA256SUMS"] = "".join(
            f"{hashlib.sha256(data).hexdigest()}  {name}\n" for name, data in body.items()
        ).encode()
        if tamper:
            body["observations.jsonl"] += b" "
        with zipfile.ZipFile(self.file, "w") as z:
            for name, data in body.items():
                z.writestr(name, data)
        return hashlib.sha256(self.file.read_bytes()).hexdigest()

    def populate(self, rows, inst="unit"):
        with closing(history_store.connect(self.dir)) as db, db:
            blob = "".join(json.dumps(station(r, n + 1, inst)) + "\n" for n, r in enumerate(rows))
            history_store.write_block(db, blob.encode())

    def test_reproducible_private_facts_and_safe_counts(self):
        digest = self.write()
        result = sweep_audit.audit(self.file, private=self.private, expected=digest)
        self.assertEqual(result["usb_packets"], 1)
        self.assertEqual(result["normalized_copies"], 1)
        self.assertEqual(result["limitations"], 1)
        self.assertEqual(result["rules"]["apple.flex"], 1)
        for forbidden in ("Hidden fixture", "Private detail", "coverage-owner", "local", "sample"):
            self.assertNotIn(forbidden, json.dumps(result))
        facts = [json.loads(line) for line in self.private.read_text().splitlines()]
        self.assertEqual([f["receiver"] for f in facts], ["handset", None, None])
        self.assertEqual(facts[0]["interpretation"]["title"], VECTOR["title"])
        self.assertEqual(facts[0]["member"], "observations.jsonl")
        self.assertEqual(facts[0]["line"], 1)
        self.assertEqual(facts[0]["archive_sha256"], digest)
        self.assertEqual(self.private.stat().st_mode & 0o777, 0o600)
        with self.assertRaises(FileExistsError):
            sweep_audit.audit(self.file, private=self.private)
        self.assertEqual(result, sweep_audit.audit(self.file))
        self.assertEqual(hashlib.sha256(self.file.read_bytes()).hexdigest(), digest)

    def test_post_archive_rows_no_cursor_and_no_writes(self):
        self.write()
        self.populate(
            [*self.rows, *self.events, observed(4, "Native Wi-Fi"), observed(5, session="other")]
        )
        original = self.history.read_bytes()
        for _ in range(2):
            result = sweep_audit.audit(self.file, self.history)["comparison"]
            self.assertEqual(result["matched_rows"], 3)
            self.assertEqual(result["history_only_by_source"], {"Native Wi-Fi": 1})
            self.assertFalse(result["same_rows"])
            self.assertEqual(result["zip_only"], 0)
        self.assertEqual(original, self.history.read_bytes())
        with closing(sqlite3.connect(self.history)) as db:
            self.assertEqual(db.execute("SELECT count(*) FROM installation").fetchone(), (0,))

    def test_multiple_installations_and_session_collision(self):
        self.write()
        self.populate([observed(9)])
        self.assertEqual(
            sweep_audit.audit(self.file, self.history)["comparison"]["unverified_sessions"], 1
        )
        self.populate(self.rows + self.events, "second")
        self.assertTrue(sweep_audit.audit(self.file, self.history)["comparison"]["same_rows"])
        self.populate(self.rows + self.events, "third")
        result = sweep_audit.audit(self.file, self.history)["comparison"]
        self.assertFalse(result["same_rows"])
        self.assertEqual(result["unverified_zip_rows"], 3)

    def test_equal_counts_do_not_mask_different_originals(self):
        self.write()
        self.populate([self.rows[0], observed(7), self.events[0]])
        result = sweep_audit.audit(self.file, self.history)["comparison"]
        self.assertEqual(
            (result["matched_rows"], result["zip_only"], result["history_only"]), (2, 1, 1)
        )

    def test_same_content_receiver_events_have_multiplicity(self):
        self.events.append(event(4))
        self.meta["counts"]["receiver_events"] = 2
        self.write()
        self.populate(self.rows + [self.events[0]])
        result = sweep_audit.audit(self.file, self.history)["comparison"]
        self.assertEqual(result["matched_rows"], 3)
        self.assertEqual(result["zip_only"], 1)

    def test_refuse_inconsistent_archive_before_publishing(self):
        def reject(**kwargs):
            with self.assertRaises(ValueError):
                sweep_audit.audit(self.file, private=self.private, **kwargs)
            self.assertFalse(self.private.exists())

        self.write(tamper=True)
        reject()
        self.write(extra={"../traversal": b""})
        reject()
        self.write()
        reject(expected="0" * 64)
        self.meta["counts"]["observations"] = 3
        self.write()
        reject()
        self.meta["counts"]["observations"] = 2
        for second in [self.rows[0], observed(2, session="foreign"), dict(self.rows[1], t=2)]:
            self.rows[1] = second
            self.write()
            reject()
