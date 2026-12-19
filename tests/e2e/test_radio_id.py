"""Common fixtures, offline redaction and disposable v1 writer regression tests."""

import hashlib
import json
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools/pocket_sync"))
import history_store
import radio_id
import radio_index
import reanalyze

CASES = json.loads((ROOT / "tests/fixtures/rc3/radio-id.json").read_text())


def record(n=1):
    return {
        "record_id": f"fixture/{n}",
        "cursor": n,
        "original_session_id": "synthetic",
        "kind": "observation",
        "source": radio_id.BLE,
        "journal_time_ms": 1730000000000 + n,
        "measurement": {
            "class": "advertisement",
            "retained_original": {
                "class": "advertisement",
                "src": radio_id.BLE,
                "metadata": CASES[0]["meta"],
                "name": "Private field",
                "addr": "C2:00:5E:00:53:31",
                "rssi": -54,
            },
        },
    }


def archive(path, records, *, mode="complete", after=0, high=None, bad=False, private=True):
    high = records[-1]["cursor"] if high is None else high
    m = {
        "mode": mode,
        "schema": "dd-pocket-analysis-v1",
        "after_cursor": after,
        "through_cursor": high,
        "records_exported": len(records),
        "indexed_in_range": len(records),
        "installation_id": "fixture",
        "entries": {"records.jsonl": len(records)},
        "privacy_mask": 31 if private else 0,
        "window": {"start_ms": 1730000000001, "end_exclusive_ms": 1730000000005},
    }
    data = {
        "manifest.json": json.dumps(m).encode(),
        "records.jsonl": b"".join(json.dumps(v).encode() + b"\n" for v in records),
    }
    checks = "".join(hashlib.sha256(v).hexdigest() + "  " + name + "\n" for name, v in data.items())
    if bad:
        data["records.jsonl"] += b" "
    with zipfile.ZipFile(path, "w") as z:
        z.writestr("SHA256SUMS", checks)
        for name, v in data.items():
            z.writestr(name, v)
    return hashlib.sha256(path.read_bytes()).hexdigest()


class TestRadio(unittest.TestCase):
    def setUp(self):
        work = tempfile.TemporaryDirectory()
        self.addCleanup(work.cleanup)
        self.root = Path(work.name)
        self.z = self.root / "probe.zip"
        self.db = history_store.connect(self.root)
        self.addCleanup(self.db.close)

    def test_common(self):
        for case in CASES:
            with self.subTest(case["test"]):
                raw = record()["measurement"]["retained_original"]
                facts = radio_id.decode(dict(raw, metadata=case["meta"]))
                self.assertEqual(case["state"], facts["state"])
                self.assertEqual(case["rules"], [h[0] for h in facts["facts"]])
                result = radio_id.present(facts)
                if "title" in case:
                    self.assertEqual(case["title"], result["title"])
                for text in ("Private field", raw["addr"]):
                    self.assertNotIn(text, json.dumps(result))

    def test_private_and_upgrade(self):
        r = record()
        r["interpretation"] = radio_id.classify(r)
        sha = archive(self.z, [r])
        path = self.root / "private"
        result = reanalyze.analyze(self.z, path, sha)
        self.assertEqual(result["parity_matches"], 1)
        self.assertEqual(path.stat().st_mode & 0o077, 0)
        self.assertEqual(reanalyze.analyze(self.z, previous=path)["changes"], {"unchanged": 1})
        self.assertEqual(hashlib.sha256(self.z.read_bytes()).hexdigest(), sha)
        with self.assertRaises(FileExistsError):
            reanalyze.analyze(self.z, path)
        self.assertEqual(history_store.backfill_analysis(self.db, self.z, sha), 1)
        self.assertEqual(history_store.backfill_analysis(self.db, self.z, sha), 0)
        self.assertEqual(self.db.execute("SELECT count(*) FROM installation").fetchone()[0], 0)
        before = self.db.execute("SELECT * FROM block").fetchall()
        self.db.execute("UPDATE broadcast_fact SET revision='old',body='{}'")
        self.db.execute("INSERT OR REPLACE INTO broadcast_progress VALUES(1,'old',400)")
        self.db.commit()
        self.assertEqual(radio_index.refresh(self.db), 1)
        self.assertEqual(radio_index.refresh(self.db), 0)
        self.assertEqual(
            json.loads(self.db.execute("SELECT body FROM broadcast_fact").fetchone()[0]),
            r["interpretation"],
        )
        self.assertEqual(before, self.db.execute("SELECT * FROM block").fetchall())
        self.assertEqual(self.db.execute("PRAGMA user_version").fetchone()[0], 1)

    def test_sparse_and_damaged(self):
        archive(self.z, [record(1), record(4)], mode="period", high=9)
        self.assertEqual(reanalyze.analyze(self.z)["rows"], 2)
        archive(self.z, [record(5)], mode="period")
        with self.assertRaises(ValueError):
            reanalyze.analyze(self.z)
        for rows in ([record(2)], [record(2), record(1)], [record(1), record(1)]):
            sha = archive(self.z, rows)
            with self.assertRaises(ValueError):
                history_store.backfill_analysis(self.db, self.z, sha)
            self.assertEqual(self.db.execute("SELECT count(*) FROM reading").fetchone()[0], 0)
        tomb = {
            "record_id": "fixture/3",
            "cursor": 3,
            "kind": "removed",
            "removed_record_id": "fixture/1",
        }
        archive(self.z, [record(2), tomb])
        self.assertEqual(reanalyze.analyze(self.z)["rows"], 2)
        archive(self.z, [record(2)], mode="incremental", after=1)
        self.assertEqual(reanalyze.analyze(self.z)["rows"], 1)
        sha = archive(self.z, [record()], bad=True)
        with self.assertRaises(ValueError):
            history_store.backfill_analysis(self.db, self.z, sha)
        with self.assertRaises(ValueError):
            reanalyze.analyze(self.z, self.root / "failed")
        self.assertFalse((self.root / "failed").exists())

    def test_no_derivation_after_redaction(self):
        r = record()
        sha = archive(self.z, [r], private=False)
        with self.assertRaises(ValueError):
            history_store.backfill_analysis(self.db, self.z, sha)
        r["measurement"].pop("retained_original")
        r["measurement"]["name"] = "Beats Flex"
        r["measurement"]["metadata"] = CASES[0]["meta"]
        archive(self.z, [r], private=False)
        summary = reanalyze.analyze(self.z)
        self.assertEqual(summary["states"], {"withheld": 1})
        self.assertNotIn("Beats", json.dumps(summary))
        self.assertEqual(summary["rules"], {})
        r["interpretation"] = {"title": "stale"}
        archive(self.z, [r], private=False)
        with self.assertRaises(ValueError):
            reanalyze.analyze(self.z)
