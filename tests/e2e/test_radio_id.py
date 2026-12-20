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


def archive(
    path,
    records,
    *,
    mode="complete",
    after=0,
    high=None,
    bad=False,
    private=True,
    manifest=None,
    extras=None,
):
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
    if mode == "diagnostic":
        m["entries"] = {}
    for k, v in (extras or {}).items():
        m["entries"][k] = len(v.splitlines()) if k.endswith(".jsonl") else 1
    m.update(manifest or {})
    data = {
        "manifest.json": json.dumps(m).encode(),
        **(extras or {}),
    }
    if mode != "diagnostic":
        data["records.jsonl"] = b"".join(json.dumps(v).encode() + b"\n" for v in records)
    checks = "".join(hashlib.sha256(v).hexdigest() + "  " + name + "\n" for name, v in data.items())
    if bad:
        # Keep the JSON valid so the streaming reader reaches the final hash.
        data["records.jsonl"] = b" " + data["records.jsonl"]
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
        self.assertEqual(set(radio_id.RULES), {k for v in CASES for k in v["rules"]})
        for case in CASES:
            with self.subTest(case["test"]):
                raw = record()["measurement"]["retained_original"]
                sample = case["row"] if "row" in case else dict(raw, metadata=case["meta"])
                facts = radio_id.decode(sample)
                self.assertEqual(case["state"], facts["state"])
                self.assertEqual(case["rules"], [h[0] for h in facts["facts"]])
                result = radio_id.present(facts)
                if "title" in case:
                    self.assertEqual(case["title"], result["title"])
                for text in ("Private field", raw["addr"]):
                    self.assertNotIn(text, json.dumps(result))

    def test_external_receiver_absence_is_not_a_handset(self):
        rows = []
        for n, src in enumerate(("LoRa", "USB receiving radio", "USB receiving radio"), 1):
            r = dict(record(n), source=src)
            raw = {"class": "fresh", "src": src}
            if n == 3:
                raw["receiver_node"] = "explicit-receiver"
            if n > 1:
                r.update(kind="receiver_event", event_type="packet", event_seq=n)
            r["measurement"] = {"retained_original": raw}
            rows.append(r)
        archive(self.z, rows)
        base = self.root / "receiver"
        result = reanalyze.analyze(self.z, private=base)
        self.assertEqual(result["unknown_external_receiver_rows"], 2)
        old = [json.loads(line) for line in base.read_text().splitlines()]
        self.assertEqual([r["receiver"] for r in old], [None, None, "explicit-receiver"])
        self.assertEqual(reanalyze.analyze(self.z, previous=base)["corrected_receiver_markers"], 0)
        for item in old[:2]:
            item["receiver"] = "handset"
        base.write_text("".join(json.dumps(r) + "\n" for r in old))
        report = reanalyze.analyze(self.z, previous=base)
        self.assertEqual(report["corrected_receiver_markers"], 2)
        self.assertEqual(report["changes"], {"unchanged": 3})
        old[-1]["receiver"] = "handset"
        base.write_text("".join(json.dumps(r) + "\n" for r in old))
        with self.assertRaises(ValueError):
            reanalyze.analyze(self.z, previous=base)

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

    def test_rule_rebuild_keeps_last_complete_publication_until_end(self):
        sha = archive(self.z, [record(1), record(2)])
        self.assertEqual(history_store.backfill_analysis(self.db, self.z, sha), 2)
        self.db.execute("INSERT OR REPLACE INTO broadcast_ready VALUES(1,'earlier')")
        self.db.commit()
        self.assertEqual(radio_index.refresh(self.db, 1), 1)
        saved = "SELECT revision FROM broadcast_ready WHERE singleton=1"
        self.assertEqual(self.db.execute(saved).fetchone()[0], "earlier")
        self.assertEqual(radio_index.refresh(self.db, 1), 1)
        self.assertEqual(self.db.execute(saved).fetchone()[0], radio_id.VERSION)
        self.assertEqual(radio_index.refresh(self.db), 0)
        self.assertEqual(self.db.execute("SELECT count(*) FROM installation").fetchone()[0], 0)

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

    def test_comparison_requires_complete_eligible_subset(self):
        wifi = dict(record(1), source="Native Wi-Fi")
        wifi["measurement"] = {"retained_original": {"src": wifi["source"], "class": "beacon"}}
        archive(self.z, [wifi, record(2), record(3)])
        base = self.root / "base"
        reanalyze.analyze(self.z, private=base)
        rows = base.read_text().splitlines(keepends=True)
        compared = self.root / "compared"
        self.assertEqual(reanalyze.analyze(self.z, previous=base)["changes"], {"unchanged": 3})
        old = [
            json.dumps(dict(r, interpretation=dict(r["interpretation"], v="radio/1.0"))) + "\n"
            for r in map(json.loads, rows[1:])
        ]
        base.write_text("".join(old))
        self.assertEqual(
            reanalyze.analyze(self.z, previous=base)["changes"],
            {"revision changed": 2, "new projection": 1},
        )
        altered = json.loads(rows[0])
        altered["interpretation"]["facts"] = [["untrusted", 0, 0]]
        for prior in (
            "",
            "null\nbad\n",
            "".join(rows[1:]),
            "".join(rows[:2]),
            rows[0] + rows[2],
            "".join(rows + [rows[-1]]),
            "".join(rows + ["null\n"]),
            old[0],
            old[1],
            old[0] + rows[-1],
            json.dumps(altered) + "\n" + "".join(rows[1:]),
            "".join(rows).replace('"receiver":"handset"', '"receiver":"other"'),
        ):
            with self.subTest(length=len(prior)):
                base.write_text(prior)
                with self.assertRaises(ValueError):
                    reanalyze.analyze(self.z, previous=base, private=compared)
                self.assertFalse(compared.exists())

    def reject_both(self, rows, **options):
        sha = archive(self.z, rows, **options)
        with self.assertRaises(ValueError):
            reanalyze.analyze(self.z)
        with self.assertRaises(ValueError):
            history_store.backfill_analysis(self.db, self.z, sha)
        for table in ("reading", "block", "artifact", "broadcast_fact", "installation"):
            self.assertEqual(self.db.execute("SELECT count(*) FROM " + table).fetchone()[0], 0)

    def test_bad_envelopes_and_delayed_transaction_failure(self):
        for fields in (
            {"measurement": {}},
            {"measurement": {"retained_original": None}},
            {"measurement": {"retained_original": []}},
            {"kind": "status"},
            {"journal_time_ms": True},
            {"event_seq": 7},
            {"source": []},
            {"original_session_id": None},
            {"session_ref": "unrelated"},
            {"interpretation": []},
            {"removed_record_id": "fixture/3"},
        ):
            with self.subTest(fields=fields):
                self.reject_both([dict(record(), **fields)])
                with self.assertRaises(ValueError), self.db:
                    history_store.write_block(
                        self.db, json.dumps(dict(record(), **fields)).encode()
                    )
        tomb = {
            "kind": "removed",
            "record_id": "fixture/2",
            "cursor": 2,
            "removed_record_id": "fixture/1",
        }
        self.reject_both([dict(record(2), **tomb)])
        for ref in ("foreign/1", "fixture/2", "fixture/01"):
            with self.assertRaises(ValueError):
                history_store.unpack(dict(tomb, removed_record_id=ref))
        self.reject_both([tomb], mode="period")
        self.reject_both([dict(tomb, journal_time_ms=1730000000002)], mode="period")
        self.reject_both(
            [record()],
            mode="period",
            manifest={"window": {"start_ms": True, "end_exclusive_ms": 1730000000003}},
        )
        self.reject_both([record()], manifest={"records_exported": True})
        self.reject_both([record()], manifest={"records_by_source": {"LoRa": 1}})
        self.reject_both([record()], manifest={"schema": "unknown"})
        rows = [record(n) for n in range(1, 258)]
        rows[0]["session_ref"] = hashlib.sha256(b"fixture\nsynthetic").hexdigest()
        self.reject_both(rows, bad=True)
        self.reject_both(rows, manifest={"records_by_source": {radio_id.BLE: 256}})
        self.reject_both([*rows[:-1], dict(rows[-1], measurement={})])
        sha = archive(self.z, rows, manifest={"records_by_source": {radio_id.BLE: 257}})
        self.assertEqual(history_store.backfill_analysis(self.db, self.z, sha), 257)
        self.assertEqual(history_store.backfill_analysis(self.db, self.z, sha), 0)
        self.assertEqual(self.db.execute("SELECT count(*) FROM installation").fetchone()[0], 0)

    def test_unselected_context_and_aggregate_diagnostics(self):
        for name in ("context/asset.jsonl", "context/operator-context.json", "termux/results.zip"):
            self.reject_both([record()], manifest={"privacy_mask": 23}, extras={name: b"{}\n"})
        for key in ("comparison/v1/item", "isolation/v1/item", "inventory-location/v1/item"):
            receipt = json.dumps({"name": key, "row": "{}"}).encode() + b"\n"
            self.reject_both(
                [record()], manifest={"privacy_mask": 23}, extras={"context/receipt.jsonl": receipt}
            )
        self.reject_both(
            [], mode="diagnostic", high=9, private=False, extras={"reports/private": b"private"}
        )
        archive(
            self.z, [], mode="diagnostic", high=9, private=False, manifest={"indexed_in_range": 9}
        )
        self.assertEqual(reanalyze.analyze(self.z)["rows"], 0)
        archive(
            self.z,
            [record()],
            manifest={"privacy_mask": 23},
            extras={"context/receipt.jsonl": b'{"name":"coverage"}\n'},
        )
        self.assertEqual(reanalyze.analyze(self.z)["rows"], 1)

    def test_delivery_caveats_never_add_measurements(self):
        rows = [record()]
        for n, extra in enumerate(
            [
                {},
                dict(
                    ble_overlap_version=1,
                    ble_overlap_callbacks=1,
                    ble_overlap_max_skew_ns=81000,
                ),
                dict(
                    ble_overlap_version=1,
                    ble_overlap_callbacks=2,
                    ble_overlap_max_skew_ns=81000,
                ),
                dict(
                    ble_overlap_version=1,
                    ble_overlap_callbacks=0,
                    ble_overlap_max_skew_ns=0,
                ),
                dict(
                    ble_overlap_version=True,
                    ble_overlap_callbacks=0,
                    ble_overlap_max_skew_ns=0,
                ),
                dict(session="other"),
            ],
            2,
        ):
            r = record(n)
            r.update(kind="receiver_event", source="Receiver journal", event_type="receipt")
            c = dict(
                session="synthetic",
                source=radio_id.BLE,
                state="complete",
                listener_registered=False,
                version=1,
                callbacks=2,
                filtered_callbacks=1,
                accepted=1,
                duplicates=0,
                rejected=0,
            )
            c.update(extra)
            r["measurement"] = dict(
                retained_original=dict(
                    receipt_id="capture_summary-synthetic",
                    state="capture_summary",
                    at=r["journal_time_ms"],
                    capture=c,
                )
            )
            rows.append(r)
        archive(self.z, rows)
        result = reanalyze.analyze(self.z)
        self.assertEqual(
            result["ble_receipts"],
            dict(
                possible_unaccounted_overlap=1,
                paired_overlaps_reported=1,
                overlap_check_clear=1,
                unverified=3,
            ),
        )
        self.assertEqual(sum(result["levels"].values()), 1)
        self.assertIsNone(reanalyze.ble_delivery(rows[1], None))
        self.assertNotIn("synthetic", json.dumps(result))

    def test_no_derivation_after_redaction(self):
        r = record()
        sha = archive(self.z, [r], private=False)
        with self.assertRaises(ValueError):
            history_store.backfill_analysis(self.db, self.z, sha)
        r["measurement"].pop("retained_original")
        self.reject_both([r], private=False)  # Private session ID still present.
        r.pop("original_session_id")
        self.reject_both([dict(r, event_seq=1)], private=False)
        self.reject_both([r], private=False, extras={"context/receipt.jsonl": b"{}\n"})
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
