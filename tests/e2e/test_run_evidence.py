"""Private per-source exports, synthetic Android and native payloads only."""

import json
import tempfile
import unittest
import zipfile
from pathlib import Path

from test_environment_replay import (
    ADDR,
    HEADER,
    STAMP,
    bundle,
    digest,
    frame,
    ie,
    packed,
    record,
    replay,
)
from run_evidence import ALL, BLE, GPS, NATIVE

SID = "a" * 32
OWNER = "b" * 32


def observation(seq, src=BLE, **extra):
    raw = dict(
        src=src, session=SID, key=str(seq), at=STAMP, addr=ADDR, rssi=-47, **extra
    )
    return dict(
        record_id=f"phone/{seq}",
        cursor=seq,
        original_session_id=SID,
        journal_time_ms=STAMP,
        kind="observation",
        source=src,
        measurement=dict(retained_original=raw),
    )


def selection(rows, source=BLE, **changes):
    scope = dict(
        version="run/1",
        kind="sweep",
        source=source,
        id=OWNER,
        sweep={"run": OWNER},
        sessions={SID: source},
        capture={"ble_no_buffer": len(rows)},
        limitations=[],
        native_requested=False,
        native_files=0,
    )
    scope.update(changes)
    return dict(
        schema="dd-pocket-analysis-v1",
        mode="run",
        installation_id="phone",
        privacy_mask=119 if scope["native_files"] else 23,
        run=scope,
        after_cursor=0,
        through_cursor=1000,
        records_exported=len(rows),
        indexed_in_range=len(rows),
        records_by_source={source: len(rows)} if rows else {},
    )


def save(path, rows, manifest, *, owner=None, files=None, receipt=None):
    parts = {
        f"context/{key}.jsonl": b""
        for key in ("field_run", "receiver_run", "write_health")
    }
    receipt = receipt or dict(
        name=f"coverage-owner/{OWNER}/{SID}",
        row=dict(source=owner or manifest["run"]["sessions"][SID]),
    )
    parts.update(
        {
            "context/receipt.jsonl": packed(receipt) + b"\n",
            "records.jsonl": b"".join(packed(r) + b"\n" for r in rows),
            "summary.txt": b"Synthetic\n",
            **(files or {}),
        }
    )
    manifest["entries"] = {
        k: len(v.splitlines()) if k.endswith(".jsonl") else 1 for k, v in parts.items()
    }
    data = bundle({"manifest.json": packed(manifest), **parts})
    path.write_bytes(data)
    return digest(data)


class RunOriginals(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.path = Path(tmp.name) / "source.zip"
        self.base = Path(tmp.name) / "stage"
        self.db = replay.store.connect(self.base)
        self.addCleanup(self.db.close)
        self.db.execute("INSERT INTO installation VALUES('phone',4)")
        self.db.commit()

    def counts(self):
        return tuple(
            self.db.execute(f"SELECT count(*) FROM {name}").fetchone()[0]
            for name in (
                "reading",
                "block",
                "artifact",
                "run_scope",
                "analysis_checked",
            )
        )

    def load(self, rows, manifest, **kw):
        return replay.store.backfill_analysis(
            self.db, self.path, save(self.path, rows, manifest, **kw)
        )

    def test_legacy_combined_recording_and_phone_state(self):
        label = "BLE + Android Wi-Fi"
        rows = [
            observation(5),
            observation(8, "Android Wi-Fi"),
            observation(19, "Phone Bluetooth"),
        ]
        manifest = selection(
            rows,
            sessions={SID: label},
            capture=dict(ble_no_buffer=1, wifi_historical_summary=1),
        )
        manifest["records_by_source"] = {row["source"]: 1 for row in rows}
        manifest["run"]["source"] = ALL
        header = dict(
            id=SID,
            sources=label,
            state="complete",
            started=STAMP - 1,
            ended=STAMP + 1000,
            measured=3,
            duration=1,
        )
        self.assertEqual(
            self.load(
                rows, manifest, files={"context/field_run.jsonl": packed(header)}
            ),
            3,
        )
        self.assertEqual(
            self.db.execute("SELECT header FROM run_scope").fetchone(), ("field_run",)
        )

    def test_sparse_unmodified_repeat_and_conflict(self):
        rows = [
            observation(12, metadata=dict(raw_hex="04ff0100ff", raw_bytes=5)),
            observation(64),
        ]
        manifest = selection(rows, capture=dict(ble_buffer=1, ble_no_buffer=1))
        self.assertEqual(self.load(rows, manifest), 2)
        data = self.path.read_bytes()
        self.assertEqual(
            replay.store.backfill_analysis(self.db, self.path, digest(data)), 0
        )
        self.assertEqual(self.counts(), (2, 1, 1, 1, 1))
        kept = self.base / "original-runs" / (digest(data) + ".zip")
        self.assertEqual(kept.read_bytes(), data)
        self.assertEqual(kept.stat().st_mode & 0o077, 0)
        self.assertEqual(
            self.db.execute("SELECT * FROM installation").fetchall(), [("phone", 4)]
        )
        conflict = [observation(48), observation(64, changed=True)]
        with self.assertRaisesRegex(ValueError, "Conflicting"):
            self.load(conflict, selection(conflict))
        self.assertEqual(self.counts(), (2, 1, 1, 1, 1))
        kept.write_bytes(b"changed fixture")
        self.path.write_bytes(data)
        with self.assertRaisesRegex(ValueError, "Stored run checksum"):
            replay.store.backfill_analysis(self.db, self.path, digest(data))
        self.assertEqual(kept.read_bytes(), b"changed fixture")

    def test_unrelated_receipts_sessions_sources_open_header_and_totals(self):
        rows = [observation(12)]
        for r, m, kw in [
            (rows, selection(rows), dict(owner=GPS)),
            (rows, selection(rows, source=GPS), {}),
            (rows, selection(rows, capture=dict(ble_buffer=1)), {}),
            (
                rows,
                selection(rows),
                dict(receipt=dict(name="inventory-local/v1/" + SID, row={})),
            ),
            (
                rows,
                selection(rows),
                dict(
                    files={
                        "context/field_run.jsonl": packed(
                            dict(id=SID, ended=None, sources=BLE, state="collecting")
                        )
                    }
                ),
            ),
            (rows, selection(rows), dict(files={"native/" + SID + ".zip": b"foreign"})),
            ([dict(rows[0], original_session_id="different")], selection(rows), {}),
            (rows * 2, selection(rows * 2), {}),
        ]:
            with self.subTest(case=kw), self.assertRaises(ValueError):
                self.load(r, m, **kw)
            self.assertEqual(self.counts(), (0, 0, 0, 0, 0))

    def test_totals_disagree_after_first_insert_batch(self):
        rows = [observation(n) for n in range(1, 270)]
        with self.assertRaisesRegex(ValueError, "Capture totals"):
            self.load(rows, selection(rows, capture=dict(ble_no_buffer=256)))
        self.assertEqual(self.counts(), (0, 0, 0, 0, 0))

    def test_nested_pcap_id_digest_members_and_replay(self):
        rows = [
            observation(
                37,
                NATIVE,
                **{"class": "beacon"},
                mhz=2412,
                survey="capture",
                raw_ref="capture/2412.beacons.pcap@24",
            )
        ]
        manifest = selection(
            rows,
            NATIVE,
            native_requested=True,
            native_files=1,
            capture=dict(native_reference=1),
        )
        manifest["run"]["source"] = ALL
        name = f"native/{SID}.zip"
        unknown = ie(253, b"\x00\xff\x01")
        files = {
            "session.json": packed(dict(id=SID, survey="capture")),
            "2412.beacons.pcap": HEADER + record(frame(extra=unknown)),
        }
        for nested in [
            bundle(dict(files, **{"session.json": packed({"id": "other"})})),
            bundle(dict(files, **{"../bad": b"x"})),
            None,
        ]:
            with self.assertRaises(ValueError):
                self.load(rows, manifest, files={name: nested} if nested else {})
        inner = bundle(files)
        self.assertEqual(self.load(rows, manifest, files={name: inner}), 1)
        checksum = digest(self.path.read_bytes())
        for expected in (1, 0):
            result = replay.replay(self.path, checksum, self.db)
            self.assertEqual(result["counts"]["element_lists_added"], expected)
        body = self.db.execute(
            "SELECT body FROM environment_fact WHERE revision='beacon-elements/1'"
        ).fetchone()
        self.assertTrue(json.loads(body[0])["elements"]["hex"].endswith(unknown.hex()))
        with zipfile.ZipFile(self.path) as z:
            self.assertEqual(z.read(name), inner)
