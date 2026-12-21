"""Only fabricated advertisements, journals, receiver names and tailnet addresses."""

import io
import sqlite3
import tempfile
import unittest
from email.message import Message
from pathlib import Path
from unittest.mock import patch
from test_run_evidence import (
    BLE,
    ALL,
    OWNER,
    SID,
    STAMP,
    bundle,
    packed,
    observation,
    selection,
    save,
)
import collector_station as server
import collector_store as store

DEVICE = {
    "name": "alpha",
    "model": "Fixture",
    "installation": "phone",
    "ip": "100.64.0.7",
    "node": "fixture",
}


def fixture(folder, *, partial=False, wrong=False):
    run = folder / "run.zip"
    header = dict(
        id=SID,
        sources=BLE,
        started=STAMP - 1,
        ended=STAMP + 4000,
        state="complete",
        measured=1,
        duration=4,
    )
    rows = [observation(1)]
    payload = rows[0]["measurement"]["retained_original"]
    receipt = dict(name=f"coverage-owner/{OWNER}/{SID}", row=dict(source=BLE))
    m = dict(
        schema="dd-pocket-sweep-v1",
        run=OWNER,
        folder="Survey-000001",
        receiver_model="Fixture",
        started=header["started"],
        ended=header["ended"],
        cycle_minutes=15,
        collector=store.PROFILE,
        slice=1,
        series="12345678-1234-1234-1234-123456789abc",
        gps_requested=False,
        root_requested=False,
        usb_status="",
        classic_requested=False,
        motion_requested=False,
        mesh_filter_requested=False,
        outcome="Stopped and saved",
        limitations=["short"] if partial else [],
        counts=dict(
            observations=1,
            receiver_events=0,
            field_runs=1,
            receiver_runs=0,
            writer_receipts=0,
        ),
    )
    sweep = folder / "sealed.zip"
    record = {**payload, "rssi": -83} if wrong else payload
    sweep.write_bytes(
        bundle(
            {
                "manifest.json": packed(m),
                "field-runs.jsonl": packed(header) + b"\n",
                "receiver-runs.jsonl": b"",
                "writer-health.jsonl": b"",
                "ownership.jsonl": packed(receipt) + b"\n",
                "native-receipts.jsonl": b"",
                "receiver-events.jsonl": b"",
                "observations.jsonl": packed(
                    dict(src=BLE, t=STAMP, k="1", sid=SID, row=record)
                )
                + b"\n",
            }
        )
    )
    scope = selection(
        rows,
        source=BLE,
        sweep={
            **m,
            "sha256": store.checksum(sweep),
            "status": "saved with gaps" if partial else "saved",
        },
    )
    scope["device_model"] = "Fixture"
    scope["run"]["source"] = ALL
    scope["run"]["limitations"] = m["limitations"]
    save(run, rows, scope, files={"context/field_run.jsonl": packed(header) + b"\n"})
    headers = Message()
    headers["Content-Type"] = "application/octet-stream"
    headers["X-Run-Length"] = str(run.stat().st_size)
    headers["Content-Length"] = str(run.stat().st_size + sweep.stat().st_size)
    headers["X-Run-SHA256"] = store.checksum(run)
    headers["X-Sweep-SHA256"] = store.checksum(sweep)
    return run.read_bytes() + sweep.read_bytes(), headers


class Station(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.receivers = store.private(self.root / "receivers")

    def send(self, body, headers, identity=DEVICE):
        with patch("collector_station.FREE", 0):
            return server.consume(io.BytesIO(body), headers, self.receivers, identity)

    def test_retained_receipt_and_duplicate_partial(self):
        data, h = fixture(self.root, partial=True)
        reply = self.send(data, h)
        self.assertEqual(reply["added"], 1)
        self.assertEqual(self.send(data, h), {**reply, "added": 0})
        path = self.receivers / DEVICE["name"]
        self.assertEqual(
            next((path / "original-sweeps").glob("*zip")).read_bytes(),
            (self.root / "sealed.zip").read_bytes(),
        )
        db = sqlite3.connect(path / "history.sqlite3")
        self.addCleanup(db.close)
        self.assertEqual(
            db.execute("select rows,issues from collector_slice").fetchall(), [(1, 1)]
        )
        self.assertEqual(
            db.execute("select count(*) from installation").fetchone(), (0,)
        )
        self.assertEqual(db.execute("select count(*) from reading").fetchone(), (1,))
        other, h = fixture(self.root)
        with self.assertRaises(ValueError):
            self.send(other, h)

    def test_declined_first_delivery_does_not_poison_later_upload(self):
        data, h = fixture(self.root, wrong=True)
        with self.assertRaises(ValueError):
            self.send(data, h)
        data, h = fixture(self.root)
        with self.assertRaises(ValueError):
            self.send(data[:-1], h)
        with self.assertRaises(ValueError):
            self.send(data, h, {**DEVICE, "installation": "another"})
        with self.assertRaises(ValueError):
            self.send(data, h, {**DEVICE, "name": "../home"})
        self.assertEqual(list(self.receivers.iterdir()), [])
        self.assertEqual(self.send(data, h)["added"], 1)
        h["Content-Length"] = "20"
        with self.assertRaises(ValueError):
            self.send(data, h)

    def test_exact_peer_and_limited_route(self):
        conf = {"listen": "100.64.0.20", "receivers": [DEVICE]}
        intake = server.Intake.__new__(server.Intake)
        intake.devices = server.verified(conf)
        with patch("collector_station.node", return_value="other") as lookup:
            self.assertFalse(intake.verify_request(None, ("100.64.0.8", 1)))
            lookup.assert_not_called()
            self.assertFalse(intake.verify_request(None, (DEVICE["ip"], 2)))
            lookup.return_value = "fixture"
            self.assertTrue(intake.verify_request(None, (DEVICE["ip"], 3)))
        for bad in ["0.0.0.0", "127.0.0.1", "192.0.2.1", "100.128.0.0"]:
            with self.assertRaises(ValueError):
                server.verified({**conf, "listen": bad})
        with self.assertRaises(ValueError):
            server.verified({**conf, "receivers": [DEVICE, DEVICE]})
