"""Local only. Fabricated radio and receiver evidence."""

import hashlib
import json
import struct
import sys
import tempfile
import unittest
import zipfile
from io import BytesIO
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path[:0] = [str(ROOT / "tools/pocket_sync"), str(ROOT / "scripts")]
import dd_beacon
import environment_replay as replay
import radio_index
import survey_compare
import sweep_repeat
from beacon_fixture import ADDR, HEADER, frame, ie, record
from dd_wifi_frames import bss_load, reported_neighbors

LOAD = struct.pack("<HBH", 11, 0, 31250)
STAMP = 1700000000123


def digest(data):
    return hashlib.sha256(data).hexdigest()


def packed(row):
    return json.dumps(row).encode()


def bundle(files):
    data = BytesIO()
    with zipfile.ZipFile(data, "w") as out:
        sums = []
        for name, content in files.items():
            out.writestr(name, content)
            sums.append(digest(content) + "  " + name)
        out.writestr("SHA256SUMS", "\n".join(sums))
    return data.getvalue()


def synthetic(out, *, sample=None, extra=b"", seconds=5000, receipt=True, **changes):
    name = "0" * 32
    base = "beacons/" + name + "/"
    dwell = {
        "frequency_mhz": 2412,
        "requested_seconds": 5,
        "state": "complete",
        "listening_ms": seconds,
        "started_ms": STAMP - 10,
    }
    files = {
        "2412.beacons.pcap": HEADER
        + record(frame(extra=ie(11, LOAD) + extra, flags=0))
        + record(frame(flags=64))
    }
    if receipt:
        files["2412.dwell.json"] = packed(dwell)
    info = {
        "session_id": "survey",
        "title": "capture",
        "kind": "beacons",
        "id": name,
        "channel_plan": [dwell],
        "files": list(files),
    }
    native = bundle(
        {
            "manifest.json": packed(
                {"schema": "dd-pocket-retained-results-v1", "entries": [info]}
            ),
            **{base + k: v for k, v in files.items()},
        }
    )
    raw = {
        "class": "beacon",
        "session": "survey",
        "survey": "capture",
        "addr": ADDR,
        "mhz": 2412,
        "rssi": -47,
        "at": STAMP,
        "raw_ref": "capture/2412.beacons.pcap@24",
        **changes,
    }
    rec = {
        "record_id": "phone/1",
        "original_session_id": "survey",
        "cursor": 1,
        "kind": "observation",
        "source": "Native Wi-Fi",
        "journal_time_ms": STAMP,
        "measurement": {"retained_original": raw},
    }
    parts = {"termux/results.zip": native, "records.jsonl": packed(rec) + b"\n"}
    if sample:
        parts.update(sample)
    meta = {
        "schema": "dd-pocket-analysis-v1",
        "installation_id": "phone",
        "mode": "period",
        "after_cursor": 0,
        "through_cursor": 9,
        "window": {"start_ms": STAMP - 200, "end_exclusive_ms": STAMP + 10000},
        "privacy_mask": 127,
        "records_exported": 1,
        "indexed_in_range": 1,
        "entries": {k: 1 for k in parts},
    }
    data = bundle({"manifest.json": packed(meta), **parts})
    out.write_bytes(data)
    return digest(data)


class BeaconLoad(unittest.TestCase):
    def test_original_channel_reports_and_extensions(self):
        from dd_wifi_frames import inspect_frame

        extra = (
            ie(51, b"\x51\x01\x06\x0b")
            + ie(51, b"\x51")
            + ie(255, b"\x23\xa4")
            + ie(255, b"\xfe\x5a")
        )
        packet = frame(extra=extra, flags=0)
        row, _ = dd_beacon.beacon_record(STAMP, len(packet), packet, 2412, archival=True)
        report, short, known, other = inspect_frame(packet, len(packet), row, 24, {})["fields"][-4:]
        self.assertEqual(report["meaning"], "Operating class 81 · listed channels 1, 6, 11 · advertised only")
        self.assertEqual(short["meaning"], "Incomplete channel report")
        self.assertIn("HE capabilities", known["meaning"])
        self.assertIn("Unrecognized extension", other["meaning"])
        self.assertEqual(other["value_hex"], "fe5a")

    def test_ie(self):
        self.assertEqual(bss_load([bytes(5)], True)["stations"], 0)
        self.assertEqual(bss_load([LOAD], True)["admission_32us_per_s"], 31250)
        self.assertEqual(
            bss_load([struct.pack("<HBH", 513, 255, 0)], True)["stations"], 513
        )
        self.assertEqual(
            bss_load([bytes.fromhex("0000800000")], True)["utilization_percent"], 50.2
        )
        for elements, full, state in [
            ([], True, "absent"),
            ([bytes(4)], True, "malformed"),
            ([LOAD, LOAD], True, "ambiguous"),
            ([bytes(6)], True, "malformed"),
            ([LOAD], False, "truncated"),
            ([bytes([255]) * 5], True, "malformed"),
        ]:
            with self.subTest(state=state):
                self.assertEqual(
                    bss_load(elements, full), {"state": state, "version": "bss-load/1"}
                )
        self.assertEqual(
            replay.load_from_row({"advertisement": {"element_ids": [11]}})["state"],
            "summary",
        )

    def test_prefix_and_bad_trailer(self):
        for extra, delta in [(b"", 3), (b"\x01\x02", 0), (b"\x01", 0)]:
            packet = frame(extra=ie(11, LOAD) + extra)
            row, _ = dd_beacon.beacon_record(
                1, len(packet) + delta, packet, 2412, archival=True
            )
            self.assertEqual(row["advertisement"]["bss_load"]["state"], "truncated")
            self.assertIsNone(row["archive_details"]["ap_load"])
        field = bytes.fromhex("0007830500020000000001")
        self.assertEqual(
            reported_neighbors([field, field]),
            {"state": "reported", "six_ghz_references": 1},
        )
        self.assertEqual(reported_neighbors([field[:-1]])["state"], "truncated")
        self.assertEqual(
            reported_neighbors([field[:5] + bytes(6)])["state"], "malformed"
        )

    def test_projected_journal_time_mismatch(self):
        rec = {
            "journal_time_ms": 41,
            "measurement": {
                "retained_original": {"addr": ADDR, "at": 40, "rssi": -50, "mhz": 2412}
            },
        }
        with self.assertRaises(ValueError):
            replay.match(
                rec,
                {
                    "frame_kind": "beacon",
                    "bssid": ADDR,
                    "at": 40,
                    "rssi": -50,
                    "mhz": 2412,
                },
            )

    def test_pcap_timing_provenance_and_resume(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "private.zip"
            signature = synthetic(path)
            db = replay.store.connect(Path(tmp) / "stage")
            self.addCleanup(db.close)
            self.assertEqual(replay.store.backfill_analysis(db, path, signature), 1)
            for expected in [1, 0]:
                result = replay.replay(path, signature, db)
                self.assertEqual(result["counts"]["eligible"], 1)
                self.assertEqual(result["counts"]["added"], expected)
                self.assertEqual(result["counts"]["types_added"], expected)
                self.assertEqual(result["counts"]["policies_added"], expected)
                self.assertEqual(result["product_types"]["revision"], "wps-type/1")
                self.assertEqual(sum(result["product_types"]["bssids"].values()), 1)
                prior = db.execute(
                    "SELECT body FROM environment_fact WHERE revision='bss-load/1'"
                ).fetchone()[0]
                self.assertNotIn("wps_type", prior)
                self.assertEqual(result["holds"][0]["measured_dwell_ms"], 5000)
                self.assertEqual(result["states"], {"reported": 1})
            self.assertEqual(
                db.execute("select count(*) from installation").fetchone()[0], 0
            )
            self.assertEqual(
                db.execute("select count(*) from reading").fetchone()[0], 1
            )
            self.assertEqual(
                db.execute("select count(*) from environment_file").fetchone()[0], 1
            )
            db.execute("update environment_fact set body='{}'")
            with self.assertRaises(ValueError):
                replay.replay(path, signature, db)
            for kwargs, expected in [
                ({"seconds": 4999}, "interrupted or short"),
                ({"receipt": False}, "timing unavailable"),
            ]:
                signature = synthetic(path, **kwargs)
                self.assertEqual(
                    replay.replay(path, signature)["holds"][0]["coverage"], expected
                )
            for key, value in {
                "addr": "unknown",
                "mhz": 5200,
                "at": STAMP + 1,
                "rssi": -50,
                "session": "other",
                "raw_ref": "capture/2412.beacons.pcap@25",
            }.items():
                with self.subTest(key=key), self.assertRaises(ValueError):
                    replay.replay(path, synthetic(path, **{key: value}))
            with self.assertRaises(ValueError):
                replay.replay(path, "a" * 64)


class Comparison(unittest.TestCase):
    def test_quarters_use_recorded_listener_time_and_half_open_edges(self):
        span = [1000, 241003, 240003]
        c = {
            "source": "Bluetooth LE",
            "state": "complete",
            "inserted": 8,
            "interrupted": False,
            "omitted_intervals": 0,
            "intervals": [span],
            "active_ms": span[2],
        }
        times = [999, 1000, 1500, 60999, 61000, 181002, 241002, 241003]
        fn = sweep_repeat.delivery_quarters
        q = fn(c, len(times), iter(times))
        self.assertEqual([3, 1, 0, 2], [x["fresh"] for x in q])
        self.assertEqual([2, 1, 0, 2], [x["occupied_seconds"] for x in q])
        self.assertEqual([59499, 60001, 60001, 60000], [x["largest_gap_ms"] for x in q])
        self.assertEqual(span[2], sum(x["duration_ms"] for x in q))
        self.assertEqual([], fn(c, 9, iter(times)))
        self.assertEqual([], fn(c, 8, iter(reversed(times))))
        self.assertEqual([], fn(c, 8, iter(times[:-1])))
        for change in [
            {"intervals": [span, span]},
            {"interrupted": True},
            {"omitted_intervals": 1},
            {"intervals": [[1000, 260000, 240003]]},
            {"source": "Bluetooth Classic"},
            {"intervals": [[1000, None, 240003]]},
            {"active_ms": 0},
            {"state": "failed"},
        ]:
            self.assertEqual([], fn(dict(c, **change), 8, iter(times)))

    def test_timed_stop_needs_elapsed_evidence(self):
        meta = {
            "powered_guard": True,
            "stop_basis": "elapsed",
            "planned_duration_ms": 60000,
            "outcome": "Completed and saved · timed stop · partial coverage",
        }
        self.assertEqual(sweep_repeat.timed_stop(meta), {"state": "unverified"})
        meta["elapsed_duration_ms"] = 60200
        self.assertTrue(sweep_repeat.timed_stop(meta)["on_time"])
        for duration in [56000, 65000]:
            row = sweep_repeat.timed_stop(dict(meta, elapsed_duration_ms=duration))
            self.assertFalse(row["on_time"])
        meta["outcome"] = "Stopped and saved · External power lost"
        self.assertEqual(sweep_repeat.timed_stop(meta)["state"], "external power")
        self.assertFalse(sweep_repeat.timed_stop(meta)["on_time"])

    def test_window_and_context(self):
        row = survey_compare.stats(
            [(1000, -40), (1100, -41), (3000, -80), (4500, None)], 1000, 10000
        )
        self.assertEqual(
            (row["occupied_seconds"], row["median"], row["worst"]), (3, -41, 5500)
        )
        self.assertEqual(survey_compare.stats([], 0, 100)["worst"], 100)
        self.assertNotIn("worst", survey_compare.stats([], None, None))
        with self.assertRaises(ValueError):
            survey_compare.stats([(110, -55)], 1, 110)
        context = {
            "version": 1,
            "from_elapsed_ms": 0,
            "through_elapsed_ms": 10000,
            "samples": 15,
            "discarded": 0,
            "max_gap_ms": 1000,
            "sensor": "registered",
            "motion": "variation",
            "tilt": "similar",
            "position": "not_requested",
            "clock_change": False,
        }
        sample = {"receiver_context": context, "elapsed_ms": 10000}
        read = sweep_repeat.receiver_context
        self.assertEqual(read([sample])["motion"], {"variation": 1})
        self.assertEqual(read([sample, sample])["unverified"], 1)
        self.assertEqual(read([{"receiver_context": context}])["unverified"], 1)
        for change in [
            {"clock_change": True},
            {"discarded": 1},
            {"max_gap_ms": 7000},
        ]:
            self.assertEqual(
                read([dict(sample, receiver_context=dict(context, **change))])[
                    "motion"
                ],
                {"unknown": 1},
            )

    def test_period_and_authoritative_refresh(self):
        store = replay.store
        with tempfile.TemporaryDirectory() as tmp:
            db = store.connect(Path(tmp) / "stage")
            self.addCleanup(db.close)
            data = {
                "id": "first",
                "started": STAMP,
                "ended": STAMP + 2000,
                "duration": 2,
                "measured": 1,
                "sources": "Bluetooth LE",
                "state": "complete",
            }
            bad = dict(data, id="second", sources="Android Wi-Fi")
            two = packed(data) + b"\n" + packed(bad) + b"\n"
            name = "context/field_run.jsonl"
            header = {
                "installation_id": "receiver",
                "entries": {name: 2},
                "window": {"start_ms": STAMP + 1, "end_exclusive_ms": STAMP + 1000},
            }
            sessions = {k: (1, {"Bluetooth LE"}) for k in ("first", "second", "third")}
            with zipfile.ZipFile(BytesIO(bundle({name: two}))) as z:
                store.period_context(db, z, [name], header, "v1", sessions)
                initial = db.execute(
                    "select header,clipped,authoritative from period_scope order by session"
                ).fetchall()
                self.assertEqual(
                    initial,
                    [
                        ("field_run", 1, 0),
                        ("unverified", None, 0),
                        ("missing", None, 0),
                    ],
                )
                self.assertEqual(
                    db.execute("select count(*) from survey").fetchone()[0], 1
                )
                store.survey(
                    db, "receiver", "field_run", dict(data, ended=STAMP + 3000)
                )
                store.period_context(db, z, [name], header, "v2", sessions)
                self.assertEqual(
                    db.execute("select ended from survey").fetchone(), (STAMP + 3000,)
                )
                self.assertEqual(
                    db.execute(
                        "select sum(authoritative) from period_scope"
                    ).fetchone(),
                    (2,),
                )
                self.assertFalse(
                    store.period_header(
                        "field_run",
                        dict(data, state="mystery"),
                        {"Bluetooth LE"},
                        1,
                        STAMP + 1000,
                    )
                )
            self.assertEqual(
                db.execute("select count(*) from association").fetchone(), (0,)
            )

    def test_restartable_projection_and_local_comparison(self):
        with tempfile.TemporaryDirectory() as tmp:
            folder = Path(tmp) / "index"
            db = replay.store.connect(folder)
            self.addCleanup(db.close)
            z = Path(tmp) / "input.zip"
            sha = synthetic(z)
            replay.store.backfill_analysis(db, z, sha)
            replay.replay(z, sha, db)
            prior = '{"title":"previous fixture"}'
            db.execute("update broadcast_fact set revision='old',body=?", (prior,))
            db.commit()
            self.assertEqual(radio_index.refresh(db, 1, source="Native Wi-Fi"), 1)
            self.assertFalse(db.execute("select * from broadcast_progress").fetchall())
            self.assertEqual(radio_index.refresh(db, 1, source="Native Wi-Fi"), 0)
            db.close()
            db = replay.store.connect(folder)
            self.addCleanup(db.close)
            self.assertEqual(radio_index.refresh(db, 1), 1)
            self.assertEqual(radio_index.refresh(db, 1), 0)
            self.assertEqual(
                db.execute("select prior_body,reason from broadcast_change").fetchall(),
                [(prior, "decoder changed interpretation")],
            )
            self.assertEqual(
                db.execute("select count(*) from installation").fetchone(), (0,)
            )
            report = Path(tmp) / "comparison.html"
            rows = survey_compare.generate(folder, report)
            self.assertEqual(len(rows), 1)
            self.assertEqual(rows[0]["items"][0]["load"], [(11, 0, 31250)])
            self.assertNotIn(ADDR.upper(), report.read_text().upper())
            self.assertEqual(report.stat().st_mode & 0o077, 0)
            with self.assertRaises(FileExistsError):
                survey_compare.generate(folder, report)
            db.execute("update reading set rssi=-1")
            db.commit()
            with self.assertRaisesRegex(ValueError, "Mismatched original"):
                survey_compare.generate(folder, report.with_suffix(".recheck"))
