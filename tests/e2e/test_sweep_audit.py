"""Isolated Sweep reanalysis, receipt and private station comparison tests."""

import hashlib
import io
import json
import sqlite3
import struct
import subprocess
import sys
import tempfile
import unittest
import zipfile
from contextlib import closing
from pathlib import Path
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools/pocket_sync"))
import history_store
import sweep_audit
import sweep_native

VECTOR = json.loads((ROOT / "tests/fixtures/rc3/radio-id.json").read_text())[0]


def encoded(obj):
    return json.dumps(obj).encode() + b"\n"


def checksums(files):
    return "".join(
        f"{hashlib.sha256(data).hexdigest()}  {name}\n" for name, data in files.items()
    ).encode()


def beacon_pcap():
    # Two complete radiotap packets. Only the second is a usable beacon.
    address = bytes.fromhex("02005e005307")
    frame = b"\x80\0\0\0" + b"\xff" * 6 + address * 2 + bytes(14)
    header = struct.pack("<IHHIIII", 0xA1B2C3D4, 2, 4, 0, 0, 65535, 127)
    packets = []
    for flags in (0x40, 0):  # First frame has bad FCS.
        rt = struct.pack("<BBHIBxHHbb", 0, 0, 16, 106, flags, 2412, 0, -71, -99)
        n = len(rt) + len(frame)
        packets.append(struct.pack("<IIII", 1730000000, 1000, n, n) + rt + frame)
    return header + b"".join(packets), len(header) + len(packets[0])


class Native:
    """Synthetic single-channel custom group with a terminal receipt and original archive."""

    def __init__(self, sid="a" * 32, state="complete"):
        self.sid = sid
        self.name = f"native/{sid}.zip"
        self.owner = {"name": "coverage-owner/sample/" + sid, "row": {"source": "Native Wi-Fi"}}
        survey = "20250101-120000-Sample"
        self.dwell = {
            "frequency_mhz": 2412,
            "requested_seconds": 60,
            "state": "complete",
            "started_ms": 1730000000000,
            "listening_ms": 60002,
        }
        self.session = {
            "id": sid,
            "survey": survey,
            "state": state,
            "planned": 1,
            "requested_seconds": 60,
            "profile": "custom-60" + "-0" * 11,
            "recovery": {"outcome": "verified"},
            "channel_plan": [{"frequency_mhz": 2412, "requested_seconds": 60}],
        }
        self.receipt = dict(self.session, channel_plan=[self.dwell], originals="available")
        self.completion = {
            "session": sid,
            "survey": survey,
            "state": state,
            "seq": 1,
            "frames": 2,
            "committed_bytes": 900,
        }
        self.obs = observed(1, "Native Wi-Fi", sid)
        self.obs["k"] = sid + "/1"
        self.pcap, pos = beacon_pcap()
        self.obs["row"].update(
            key=self.obs["k"],
            addr="02:00:5e:00:53:07",
            mhz=2412,
            rssi=-71,
            noise_dbm=-99,
            raw_ref=f"{survey}/2412.beacons.pcap@{pos}",
            survey=survey,
        )

    def receipts(self):
        return b"".join(
            encoded({"name": f"{kind}/{self.sid}", "row": value})
            for kind, value in [
                ("sweep-native", self.receipt),
                ("beacon-complete", self.completion),
                ("beacon-offset", {"seq": 1, "bytes": 900}),
            ]
        )

    def files(self):
        return {
            "session.json": encoded(self.session),
            "recovery.json": encoded({"outcome": "verified"}),
            "2412.dwell.json": encoded(self.dwell),
            "2412.beacons.pcap": self.pcap,
        }

    @staticmethod
    def zip(files, sums=None):
        data = io.BytesIO()
        with zipfile.ZipFile(data, "w", zipfile.ZIP_DEFLATED) as z:
            for name, value in files.items():
                z.writestr(name, value)
            z.writestr("SHA256SUMS", checksums(files) if sums is None else sums)
        return data.getvalue()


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
        body["SHA256SUMS"] = checksums(body)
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

    def write_groups(self, *groups, attachments=None):
        self.rows = [g.obs for g in groups if g.obs]
        self.events = []
        self.meta["counts"].update(observations=len(self.rows), receiver_events=0)
        if attachments is None:
            attachments = {g.name: g.zip(g.files()) for g in groups}
        return self.write(
            extra={
                "ownership.jsonl": b"".join(encoded(g.owner) for g in groups),
                "native-receipts.jsonl": b"".join(g.receipts() for g in groups),
                **attachments,
            }
        )

    def test_independent_native_groups_no_recount_and_private_proofs(self):
        a, b = Native(), Native("b" * 32)
        attachments = {g.name: g.zip(g.files()) for g in (a, b)}
        expected = self.write_groups(a, b, attachments=attachments)
        self.populate(self.rows)
        result = sweep_audit.audit(self.file, self.history, native_private=self.private)
        self.assertEqual(result["native_archives"], 2)
        self.assertEqual(result["rows_by_source"], {"Native Wi-Fi": 2})
        self.assertEqual(result["comparison"]["matched_rows"], 2)
        self.assertTrue(result["comparison"]["same_rows"])
        self.assertEqual(
            result["native_evidence"],
            {
                "sessions": 2,
                "checked_archives": 2,
                "verified_complete": 2,
                "journal_rows": 2,
                "matched_rows": 2,
                "pcap_files": 2,
                "pcap_records": 4,
                "timed_channels": 2,
                "session_states": {"complete": 2},
                "issues": {},
            },
        )
        for value in (a.sid, a.obs["row"]["addr"], "2412", "20250101", "Hidden fixture", expected):
            self.assertNotIn(value, json.dumps(result))
        self.assertEqual(self.private.stat().st_mode & 0o777, 0o600)
        proofs = [json.loads(line) for line in self.private.read_text().splitlines()]
        self.assertEqual([r["session"] for r in proofs], [a.sid, b.sid])
        for proof in proofs:
            self.assertEqual(proof["archive_sha256"], expected)
            nested = attachments[proof["member"]]
            self.assertEqual(proof["sha256"], hashlib.sha256(nested).hexdigest())
            self.assertEqual(proof["captures"][0]["sha256"], hashlib.sha256(a.pcap).hexdigest())
            self.assertEqual(proof["captures"][0]["dwell"]["listening_ms"], 60002)
        with self.assertRaises(FileExistsError):
            sweep_audit.audit(self.file, native_private=self.private)
        self.assertEqual(result, sweep_audit.audit(self.file, self.history))
        self.assertEqual(expected, hashlib.sha256(self.file.read_bytes()).hexdigest())

    def test_incomplete_capture_and_log_only_history_remain_readable(self):
        for state, label in (
            ("blocked", "failed"),
            ("cancelled", "cancelled"),
            ("interrupted", "interrupted"),
            ("partial", "partial"),
            ("insufficient_observations", "empty"),
            ("Private fault", "unknown"),
        ):
            with self.subTest(state=state):
                group = Native(state=state)
                self.write_groups(group)
                result = sweep_audit.audit(self.file)["native_evidence"]
                self.assertEqual(result["session_states"], {label: 1})
                self.assertEqual(result["verified_complete"], 0)
                self.assertEqual(result["matched_rows"], 1)
                self.assertNotIn("Private fault", json.dumps(result))
        group = Native()
        group.obs["row"]["raw_ref"] = "prior/2412.log@12"
        group.session["profile"] = "quick"
        files = {"session.json": encoded(group.session), "2412.log": b"legacy"}
        self.write_groups(group, attachments={group.name: group.zip(files)})
        proof = sweep_audit.audit(self.file)["native_evidence"]
        self.assertEqual(proof["issues"]["timing_unavailable"], 1)
        self.assertEqual(proof["issues"]["no_pcaps"], 1)
        self.assertEqual(proof["journal_rows"], 1)
        self.assertEqual(proof["verified_complete"], 0)
        self.write_groups(group, attachments={})
        proof = sweep_audit.audit(self.file)["native_evidence"]
        self.assertEqual(proof["issues"]["missing_archive"], 1)
        self.assertEqual(proof["checked_archives"], 0)

    def test_receipt_or_reference_conflicts_never_certify(self):
        for cause in (
            "count",
            "sequence",
            "unindexed",
            "timing",
            "short",
            "recovery",
            "offset",
            "bad_fcs",
            "address",
            "timestamp",
            "rssi",
            "noise_dbm",
            "missing_channel",
            "truncated",
            "empty",
            "unavailable",
        ):
            with self.subTest(cause=cause):
                g = Native()
                row = g.obs["row"]
                if cause == "count":
                    g.completion["seq"] = 2
                elif cause == "sequence":
                    g.obs["k"] = row["key"] = g.sid + "/2"
                elif cause == "unindexed":
                    _, pos = beacon_pcap()
                    g.pcap += g.pcap[pos:]
                    g.completion["frames"] += 1
                elif cause == "timing":
                    g.receipt["channel_plan"] = [dict(g.dwell, listening_ms=65000)]
                elif cause == "short":
                    g.dwell["listening_ms"] = 59999
                elif cause == "recovery":
                    g.receipt["recovery"] = {"outcome": "unverified"}
                elif cause in ("offset", "bad_fcs"):
                    row["raw_ref"] = row["raw_ref"].split("@")[0] + (
                        "@25" if cause == "offset" else "@24"
                    )
                elif cause in ("rssi", "noise_dbm"):
                    row[cause] += 6
                elif cause == "address":
                    row["addr"] = "02:00:5e:00:53:09"
                elif cause == "timestamp":
                    row["at"] += 1000
                    g.obs["t"] = row["at"]
                elif cause == "missing_channel":
                    g.session["profile"] = "custom-60-60" + "-0" * 10
                elif cause == "truncated":
                    g.pcap += b"x"
                elif cause == "empty":
                    g.pcap = g.pcap[:24]
                    g.obs = None
                else:
                    g.receipt["originals"] = "unavailable"
                self.write_groups(g)
                proof = sweep_audit.audit(self.file)["native_evidence"]
                self.assertEqual(proof["verified_complete"], 0)
                self.assertTrue(proof["issues"])
                if cause in (
                    "offset",
                    "bad_fcs",
                    "timestamp",
                    "address",
                    "rssi",
                    "noise_dbm",
                    "empty",
                ):
                    self.assertEqual(proof["matched_rows"], 0)

    def test_reject_untrusted_inner_archives_even_with_valid_outer_digest(self):
        for cause in (
            "path",
            "hash",
            "truncated",
            "crc",
            "checksum_omission",
            "oversize",
            "duplicate",
            "wrong_session",
            "wrong_owner",
            "wrong_receipt",
            "unowned",
            "duplicate_key",
        ):
            with self.subTest(cause=cause):
                g = Native()
                files = g.files()
                sums = None
                if cause == "path":
                    files["../private"] = b""
                elif cause == "hash":
                    sums = checksums(files)
                    files["2412.beacons.pcap"] += b"x"
                elif cause == "checksum_omission":
                    sums = checksums(files).split(b"\n", 1)[1]
                elif cause == "oversize":
                    files["session.json"] += b" " * sweep_native.MAX_METADATA
                elif cause == "wrong_session":
                    files["session.json"] = encoded(dict(g.session, id="other"))
                elif cause == "wrong_owner":
                    g.owner["row"]["source"] = "Bluetooth LE"
                elif cause == "wrong_receipt":
                    g.receipt["id"] = "other"
                elif cause == "unowned":
                    g.name = "native/foreign.zip"
                elif cause == "duplicate_key":
                    files["session.json"] = b'{"id":"foreign",' + files["session.json"][1:]
                nested = g.zip(files, sums)
                if cause == "crc":
                    data = bytearray(nested)
                    data[data.index(b"PK\x01\x02") + 16] ^= 1
                    nested = bytes(data)
                elif cause == "truncated":
                    nested = nested[:-25]
                elif cause == "duplicate":
                    duplicate = io.BytesIO(nested)
                    with zipfile.ZipFile(duplicate, "a") as z, self.assertWarns(UserWarning):
                        z.writestr("session.json", files["session.json"])
                    nested = duplicate.getvalue()
                self.write_groups(g, attachments={g.name: nested})
                with self.assertRaises((zipfile.BadZipFile, ValueError)):
                    sweep_audit.audit(self.file, native_private=self.private)
                self.assertFalse(self.private.exists())

    def test_archive_limits_and_strict_cli(self):
        def strict():
            return subprocess.run(
                [sys.executable, "-B", sweep_audit.__file__, str(self.file), "--require-native"],
                capture_output=True,
                text=True,
                check=False,
            )

        self.write()
        self.assertEqual(strict().returncode, 1)
        g = Native()
        self.write_groups(g)
        with patch.object(sweep_native, "MAX_GROUP", 128), self.assertRaises(ValueError):
            sweep_audit.audit(self.file)
        ok = strict()
        self.assertEqual(ok.returncode, 0, ok.stderr)
        self.assertEqual(json.loads(ok.stdout)["native_evidence"]["verified_complete"], 1)
        self.write_groups(g, attachments={})
        self.assertEqual(strict().returncode, 1)
        self.write_groups(g, attachments={g.name: b"Private corrupted archive"})
        fail = strict()
        self.assertEqual(fail.returncode, 1)
        self.assertEqual(fail.stdout, "")
        self.assertNotIn(g.sid, fail.stderr)
        self.assertNotIn("Private", fail.stderr)
