"""Sealed synthetic Android recording evidence, including ambiguous second cycles."""

import hashlib
import json
import subprocess
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
TOOLS = ROOT / "tools/pocket_sync"
sys.path.insert(0, str(TOOLS))
import sweep_audit
from sweep_repeat import BLE, WIFI, Recording, timed_stop

EPOCH = 1750000000000


class Repeat(unittest.TestCase):
    def test_first_cycle_policy_is_separate_from_duration(self):
        m = dict(powered_guard=True, stop_basis="elapsed", planned_duration_ms=1800000,
                 elapsed_duration_ms=51000, outcome="Stopped and saved · External power lost",
                 thermal_policy="supervised_first_cycle", supervised_ms=1200000,
                 guard_battery_deci_c=394, guard_elapsed_ms=50900)
        result = timed_stop(m)
        self.assertEqual(result["state"], "external power")
        self.assertEqual(result["guard_battery_deci_c"], 394)
        limited = dict(m, guard_battery_deci_c=400, supervised_limit_deci_c=400,
                       outcome="Stopped and saved · Battery reached the supervised 40°C limit")
        self.assertEqual(timed_stop(limited)["state"], "supervised battery temperature")
        for change in [dict(guard_battery_deci_c=399), dict(supervised_limit_deci_c=401),
                       dict(supervised_ms=50900)]:
            self.assertEqual(timed_stop(limited | change)["state"], "unverified")
        for change in [dict(guard_elapsed_ms=51100), dict(thermal_policy="standard"),
                       dict(supervised_ms=1800001), dict(supervised_ms=True)]:
            self.assertEqual(timed_stop(m | change)["state"], "unverified")

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.path = Path(tmp.name) / "sweep.zip"
        self.data = {k: [] for k in sweep_audit.REQUIRED if k != "manifest.json"}
        self.meta = {
            "schema": "dd-pocket-sweep-v1",
            "run": "operator-only",
            "limitations": [],
            "started": EPOCH,
            "ended": EPOCH + 1500000,
            "classic_requested": False,
            "requested_repeat_minutes": 20,
            "cycle_minutes": 20,
        }
        for index in range(2):
            self.child(index, BLE)
            self.child(index, WIFI)

    def child(self, index, source):
        sid = "private-" + source.split()[0] + str(index)
        start = EPOCH + index * 1200000 + 40
        end = EPOCH + (1500000 if index else 1200000)
        state = "stopped" if index else "complete"
        self.data["ownership.jsonl"].append(
            {"name": "coverage-owner/operator-only/" + sid, "row": {"source": source}}
        )
        self.data["field-runs.jsonl"].append(
            {
                "id": sid,
                "sources": source,
                "started": start,
                "ended": end,
                "state": state,
                "measured": 1,
                "duration": 1200,
            }
        )
        self.data["writer-health.jsonl"].append(
            {"sid": sid, "inserted": 1, "duplicates": 0, "received": 1, "failed": 0}
        )
        at = start + 10000
        data = {
            "src": source,
            "key": sid,
            "session": sid,
            "at": at,
            "class": "platform_update",
            "callback_ms": at + 3,
        }
        if source == BLE:
            data.update(
                {
                    "class": "advertisement",
                    "screen_off": True,
                    "screen_state_basis": "callback",
                    "delivery_path": "filtered",
                    "timestamp_source": "Android ScanResult.timestampNanos",
                }
            )
        self.data["observations.jsonl"].append(
            {"sid": sid, "src": source, "k": sid, "t": at, "row": data}
        )
        capture = {
            "session": sid,
            "source": source,
            "state": state,
            "version": 1,
            "started_ms": start,
            "listener_registered": False,
            "interrupted": False,
            "callbacks": 1,
            "filtered_callbacks": 1,
            "accepted": 1,
            "inserted": 1,
            "duplicates": 0,
            "failed": 0,
            "cached": 0,
            "rejected": 0,
            "ble_overlap_version": 1,
            "ble_overlap_callbacks": 0,
            "ble_overlap_max_skew_ns": 0,
            "active_ms": end - start - 1,
            "ble_scan_gaps": 0,
        }
        self.data["receiver-events.jsonl"].append(
            {
                "sid": sid,
                "seq": len(self.data["receiver-events.jsonl"]) + 1,
                "kind": "receipt",
                "t": end,
                "row": {
                    "receipt_id": "capture_summary-" + sid,
                    "at": end,
                    "state": "capture_summary",
                    "capture": capture,
                },
            }
        )

    def write(self):
        self.meta["counts"] = {
            k: len(self.data[member]) for member, k in sweep_audit.TABLES.items()
        }
        content = {"manifest.json": json.dumps(self.meta).encode()}
        for key, rows in self.data.items():
            content[key] = b"".join(json.dumps(r).encode() + b"\n" for r in rows)
        with zipfile.ZipFile(self.path, "w") as z:
            for k, v in content.items():
                z.writestr(k, v)
            z.writestr(
                "SHA256SUMS",
                "".join(f"{hashlib.sha256(v).hexdigest()}  {k}\n" for k, v in content.items()),
            )

    def proof(self):
        self.write()
        report = sweep_audit.audit(self.path)
        text = json.dumps(report)
        for term in ("operator-only", "private-", "1750000", "unlisted-detail"):
            self.assertNotIn(term, text)
        return report["recording"]

    def cli(self, minutes):
        return subprocess.run(
            [
                sys.executable,
                "-B",
                str(TOOLS / "sweep_audit.py"),
                str(self.path),
                "--require-repeat",
                str(minutes),
            ],
            capture_output=True,
            check=False,
        )

    def test_repeat_requires_distinct_real_children_and_both_sources(self):
        p = self.proof()
        self.assertTrue(p["repeat_verified"])
        self.assertEqual(p["first_rollover"], {BLE: True, WIFI: True})
        self.assertEqual(p["instrument"]["count"], 0)
        self.assertEqual(p["issues"], {})
        self.assertEqual(self.cli(20).returncode, 0)
        self.assertEqual(self.cli(40).returncode, 1)
        for v in self.data.values():
            if v:
                v.pop()
        self.assertFalse(self.proof()["repeat_verified"])
        self.assertEqual(self.cli(20).returncode, 1)

    def test_blocked_wifi_keeps_ble_evidence_but_fails_mixed_acceptance(self):
        self.data["observations.jsonl"].pop()
        p = self.proof()
        self.assertFalse(p["repeat_verified"])
        self.assertEqual(p["first_rollover"], {BLE: True, WIFI: False})
        self.assertIn("no_fresh_measurements", p["issues"])

    def test_operating_readings_are_separate_from_observations(self):
        rows = self.data["receiver-events.jsonl"]
        for n, tick in enumerate((70000, 40000, 70000, 100000)):
            stamp = EPOCH + tick
            sample = {
                "state": "sweep_health",
                "version": 1,
                "elapsed_ms": tick,
                "at": stamp,
                "battery_pct": 69,
                "battery_deci_c": 350,
                "reported_current_ua": -32000,
                "thermal_status": 0,
                "plugged": 2,
                "interactive": False,
                "anchor": BLE,
                "sources": {BLE: {}},
                "detail": "unlisted-detail",
                "interval_ms": 30000,
                "app_cpu_ms": 1500,
            }
            if n == 3:
                sample["at"] += 1
            rows.append(
                {
                    "sid": rows[0]["sid"],
                    "seq": len(rows) + 1,
                    "kind": "receipt",
                    "t": stamp,
                    "row": sample,
                }
            )
        p = self.proof()
        h = p["instrument"]
        self.assertEqual((h["count"], h["ignored"]), (2, 2))
        self.assertEqual(h["app_cpu_one_core_pct"], 5.0)
        self.assertEqual(h["reported_current_ua"]["median"], -32000)
        self.assertEqual((h["external_power_count"], h["noninteractive_count"]), (2, 2))
        self.assertTrue(p["repeat_verified"])

    def test_elapsed_time_and_creation_alone_are_insufficient(self):
        self.meta["ended"] += 4 * 1200000
        for rows in self.data.values():
            del rows[2:]
        self.assertFalse(self.proof()["repeat_verified"])

    def test_filtered_is_not_screen_off_and_delayed_callback_is_not_fresh(self):
        second = self.data["observations.jsonl"][2]
        second["row"]["screen_off"] = False
        self.assertFalse(self.proof()["repeat_verified"])
        second["row"]["screen_off"] = True
        second["row"]["screen_state_basis"] = "unlisted-detail"
        self.assertFalse(self.proof()["repeat_verified"])
        second["row"]["screen_state_basis"] = "callback"
        second["t"] = second["row"]["at"] = EPOCH + 1199990
        self.assertFalse(self.proof()["repeat_verified"])

    def test_cache_or_prior_framework_measurement_cannot_establish_repeat(self):
        row = self.data["observations.jsonl"][3]
        row["t"] = row["row"]["at"] = EPOCH - 10000
        self.assertFalse(self.proof()["repeat_verified"])
        row["row"]["class"] = "platform_cache"
        self.data["field-runs.jsonl"][3]["measured"] = 0
        self.data["receiver-events.jsonl"][3]["row"]["capture"].update(
            cached=1, accepted=0, inserted=0
        )
        p = self.proof()
        self.assertEqual(p["issues"], {"no_fresh_measurements": 1})
        self.assertFalse(p["repeat_verified"])

    def test_partial_child_mismatched_receipts_and_missing_writer_override_parent(self):
        child = self.data["field-runs.jsonl"][2]
        child["state"] = "partial"
        self.data["writer-health.jsonl"][2].update(failed=1, received=2)
        self.data["receiver-events.jsonl"][2]["row"]["capture"]["session"] = "unlisted-detail"
        p = self.proof()
        self.assertFalse(p["repeat_verified"])
        self.assertEqual(
            set(p["issues"]),
            {"child_not_complete_or_stopped", "writer_unconfirmed", "capture_unconfirmed"},
        )
        self.data["writer-health.jsonl"].pop()
        self.assertEqual(self.proof()["issues"]["writer_unconfirmed"], 2)

    def test_no_receiver_or_child_failure_hidden_by_elapsed_label(self):
        self.data["receiver-runs.jsonl"].append(
            {
                "id": "private-gps",
                "started": EPOCH,
                "ended": EPOCH + 1500000,
                "body": {
                    "id": "private-gps",
                    "round_owner": "operator-only",
                    "state": "interrupted",
                },
            }
        )
        self.data["ownership.jsonl"].append(
            {"name": "coverage-owner/operator-only/private-gps", "row": {"source": "USB / GPS"}}
        )
        p = self.proof()
        self.assertEqual(p["receiver_outcomes"], {"interrupted": 1})
        self.meta["classic_requested"] = True
        self.assertFalse(self.proof()["repeat_verified"])
        self.meta["classic_requested"] = False
        self.data["field-runs.jsonl"][0]["ended"] += 7000
        self.assertFalse(self.proof()["repeat_verified"])

    def test_verified_group_must_start_in_second_window(self):
        group = {
            "sweep-native": {
                "channel_plan": [{"started_ms": EPOCH + 1100000}, {"started_ms": EPOCH + 1300000}]
            }
        }
        for count in (0, 1, 0):
            result = Recording(self.meta, {}).report({"one": group})
            self.assertEqual(count, result["native_groups_started_in_second_cycle"])
            del group["sweep-native"]["channel_plan"][:1]
