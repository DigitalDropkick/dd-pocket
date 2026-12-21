"""All rows in these tests are fabricated."""

import json
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "tools/pocket_sync"))

from receiver_pair import WIFI, compare, overlap
from survey_compare import delivery_screen
from test_run_evidence import BLE, SID, STAMP, observation, packed, save, selection


class ReceiverPair(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.dir = Path(tmp.name)

    def sample(self, name, start=0, signal=-60, source=BLE, frequency=2412):
        rows = []
        for i, at in enumerate((start, 10, 20, 30, 40), 1):
            row = observation(i, source)
            row.update(record_id=f"{name}/{i}", journal_time_ms=STAMP + 1000 * at)
            raw = row["measurement"]["retained_original"]
            raw.update(at=row["journal_time_ms"], rssi=signal, screen_off=(i != 1))
            raw.update(
                screen_state_basis="callback", callback_ms=row["journal_time_ms"] + 55
            )
            raw["class"] = "advertisement"
            if source == WIFI:
                raw.update(mhz=frequency)
                raw["class"] = "platform_cache" if i == 2 else "platform_update"
            rows.append(row)
        manifest = selection(
            rows,
            source,
            capture=(
                {"ble_no_buffer": 5}
                if source == BLE
                else {"wifi_historical_summary": 5, "wifi_cache": 1}
            ),
        )
        manifest["installation_id"] = name
        path = self.dir / (name + ".zip")
        header = {
            "id": SID,
            "sources": source,
            "state": "complete",
            "started": STAMP + 1000 * start,
            "ended": STAMP + 40000,
            "duration": 40,
            "measured": 5,
        }
        save(path, rows, manifest, files={"context/field_run.jsonl": packed(header)})
        z = zipfile.ZipFile(path)
        self.addCleanup(z.close)
        return z

    def test_common_half_open_intervals_without_gap_filling(self):
        self.assertEqual(
            overlap([(1, 5), (3, 6), (10, 16)], [(2, 15), (18, 20)]), [(2, 6), (10, 15)]
        )
        self.assertEqual(overlap([(1, 6)], [(6, 10)]), [])
        first = self.sample("first")
        second = self.sample("second", start=5, signal=-76)
        report = compare(first, second)
        self.assertNotIn("02:00:", json.dumps(report))
        self.assertNotIn("first", json.dumps(report))
        view = report["source"][BLE]
        self.assertEqual(view["common_ms"], 35000)
        self.assertEqual(view["a_only_ms"], 5000)
        self.assertEqual(view["a"]["fresh"], 3)
        self.assertEqual(view["a"]["delivery_screen"], {"off": 3})
        self.assertEqual(view["b"]["delivery_screen"], {"off": 3, "on": 1})
        self.assertEqual(
            view["a"]["excluded"],
            {"outside_header_or_time_conflict": 1, "outside_overlap": 1},
        )
        self.assertEqual(view["paired"]["median_b_minus_a_db"], -16)
        self.assertEqual(view["a"]["worst_gap_ms"], 10000)
        self.assertIsNone(report["source"][WIFI]["paired"])
        with self.assertRaisesRegex(ValueError, "independent"):
            compare(first, first)

    def test_independent_clock_offset_only_shifts_comparison(self):
        a, b = self.sample("a"), self.sample("b")
        for offset in (-1200, 1200):
            report = compare(a, b, b_minus_a_ms=offset)
            self.assertEqual(report["b_clock_minus_a_ms"], offset)
            self.assertEqual(report["source"][BLE]["common_ms"], 38800)
            self.assertEqual(
                report["source"][BLE]["b" if offset > 0 else "a"]["fresh"], 3
            )
        self.assertEqual(compare(a, b)["source"][BLE]["common_ms"], 40000)
        with self.assertRaises(ValueError):
            compare(a, b, b_minus_a_ms=61000)

    def test_callback_basis_required_even_after_clock_adjustment(self):
        self.assertEqual(delivery_screen({"screen_off": False}, STAMP), "unknown")
        frame = {
            "screen_off": True,
            "screen_state_basis": "callback",
            "callback_ms": STAMP - 1200,
        }
        self.assertEqual(delivery_screen(frame, STAMP), "unknown")
        self.assertEqual(delivery_screen(frame, STAMP - 1300), "off")

    def test_cache_and_frequency_match(self):
        first = self.sample("one", source=WIFI)
        second = self.sample("two", source=WIFI, frequency=5180)
        row = compare(first, second)["source"][WIFI]
        self.assertEqual(row["a"]["fresh"], 3)
        self.assertEqual(row["a"]["excluded"]["cached"], 1)
        self.assertEqual(row["paired"]["common_interfaces"], 0)
        self.assertIsNone(row["paired"]["median_b_minus_a_db"])
