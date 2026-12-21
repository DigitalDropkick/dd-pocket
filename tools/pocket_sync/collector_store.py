"""Station-side acceptance of opt-in managed recording slices. No live sync cursors."""

import hashlib
import json
import os
import re
import tempfile
import time
import zipfile
from contextlib import closing
from pathlib import Path

import history_store as history
import sweep_audit
from run_evidence import ALL, BLE, WIFI

MAX_FILE = 64 << 20
LIMIT = 384 << 20
PROFILE = "managed-15/v1"
HASH = re.compile(r"[a-f0-9]{64}")
SLUG = re.compile(r"[a-z][a-z0-9_-]{0,31}")
SCHEMA = """CREATE TABLE IF NOT EXISTS collector_slice(
  run TEXT PRIMARY KEY, digest TEXT UNIQUE NOT NULL, sealed TEXT UNIQUE NOT NULL,
  started INTEGER NOT NULL, ended INTEGER NOT NULL, received INTEGER NOT NULL,
  rows INTEGER NOT NULL, issues INTEGER NOT NULL, sequence INTEGER NOT NULL,
  series TEXT NOT NULL, UNIQUE(series, sequence))"""


def private(directory):
    directory = Path(directory)
    directory.mkdir(exist_ok=True, parents=True, mode=0o700)
    info = directory.stat()
    if directory.is_symlink() or info.st_uid != os.getuid() or info.st_mode & 0o077:
        raise ValueError("An owner-only receiver directory is required")
    return directory


def checksum(path):
    with path.open("rb") as f:
        return history.stream_hash(f)


def receive(stream, path, length, expected):
    if not 1 <= length <= MAX_FILE or not HASH.fullmatch(expected):
        raise ValueError("Invalid transfer envelope")
    digest = hashlib.sha256()
    with path.open("xb") as output:
        while length:
            chunk = stream.read(min(length, 65536))
            if not chunk:
                raise ValueError("Interrupted transfer")
            digest.update(chunk)
            output.write(chunk)
            length -= len(chunk)
        if digest.hexdigest() != expected:
            raise ValueError("Transfer mismatch")
        output.flush()
        os.fsync(output.fileno())


def manifest(path):
    if not 0 < path.stat().st_size <= MAX_FILE:
        raise ValueError("Archive size outside limits")
    with zipfile.ZipFile(path) as z:
        parts = z.infolist()
        if (
            len(parts) > 20
            or len(set(z.namelist())) != len(parts)
            or sum(i.file_size for i in parts) > LIMIT
            or z.getinfo("manifest.json").file_size > 262144
            or any(i.flag_bits & 1 or i.compress_type not in (0, 8) for i in parts)
        ):
            raise ValueError("Unsupported archive layout")
        return json.loads(z.read("manifest.json"))


def selection(identity, run, sealed, seal, *, calibration=False):
    """Automatic delivery is limited to the selected station and closed Android sessions."""
    scope = run["run"]
    m = scope["sweep"]
    if (
        run["installation_id"] != identity["installation"]
        or run["device_model"] != identity["model"]
        or m["receiver_model"] != identity["model"]
        or run["mode"] != "run"
        or run["privacy_mask"] != 23
        or scope["source"] != ALL
        or scope["kind"] != "sweep"
        or scope["native_files"]
        or scope["native_requested"]
        or not scope["sessions"]
        or set(scope["sessions"].values()) - {BLE, WIFI}
        or m["status"] not in ("saved", "saved with gaps")
        or m["sha256"] != seal
        or m["run"] != scope["id"]
        or m["run"] != sealed["run"]
        or m["root_requested"] is not False
        or m["classic_requested"] is not False
        or m["gps_requested"] is not False
        or m["usb_status"]
        or sealed["counts"]["receiver_runs"] != 0
        or m["ended"] < m["started"]
        or any(
            sealed.get(k) != v for k, v in m.items() if k not in ("sha256", "status")
        )
    ):
        raise ValueError("Unexpected installation, seal, run or radio scope")
    if not calibration and (
        m.get("collector") != PROFILE
        or m["cycle_minutes"] != 15
        or type(m["slice"]) is not int
        or m["slice"] < 1
        or not re.fullmatch(r"[a-f0-9-]{36}", m["series"])
        or m["motion_requested"]
        or m["mesh_filter_requested"]
    ):
        raise ValueError("No managed delivery consent")
    if (
        run["records_exported"]
        != m["counts"]["observations"] + m["counts"]["receiver_events"]
    ):
        raise ValueError("Inconsistent record counts")
    return scope


def validate(run_zip, sweep_zip, digest, seal, identity, *, calibration=False):
    if checksum(run_zip) != digest or checksum(sweep_zip) != seal:
        raise ValueError("Mismatched file digest")
    run = manifest(run_zip)
    scope = selection(identity, run, manifest(sweep_zip), seal, calibration=calibration)
    with tempfile.TemporaryDirectory(dir=run_zip.parent) as work:
        with closing(history.connect(work)) as stage:
            added = history.backfill_analysis(stage, run_zip, digest)
            if added != run["records_exported"]:
                raise ValueError("Inconsistent journal rows")
            if stage.execute(
                "SELECT 1 FROM reading WHERE source NOT IN (?,?,?,?) LIMIT 1",
                (BLE, WIFI, "Phone Bluetooth", "Receiver journal"),
            ).fetchone():
                raise ValueError("Non-managed source")
            if (
                not calibration
                and stage.execute(
                    "SELECT 1 FROM reading WHERE source='Phone Bluetooth' LIMIT 1"
                ).fetchone()
            ):
                raise ValueError("Phone inventory is outside the station profile")
            if stage.execute(
                "SELECT 1 FROM run_scope WHERE header!='field_run' LIMIT 1"
            ).fetchone():
                raise ValueError("Unexpected or missing recorder")
        proof = sweep_audit.audit(
            sweep_zip, Path(work) / "history.sqlite3", expected=seal
        )
        compared = proof["comparison"]
        if not compared["same_rows"] or compared["matched_rows"] != added:
            raise ValueError("Independent archive reconciliation failed")
    return scope, added


def fsync_dir(directory):
    fd = os.open(directory, os.O_RDONLY | os.O_DIRECTORY)
    try:
        os.fsync(fd)
    finally:
        os.close(fd)


def ingest(root, identity, run_zip, sweep_zip, digest, seal, *, calibration=False):
    """Call under the station writer lock. A retry must supply the same two immutable files."""
    if not SLUG.fullmatch(identity["name"]):
        raise ValueError("Invalid receiver")
    scope, count = validate(
        run_zip, sweep_zip, digest, seal, identity, calibration=calibration
    )
    m, run = scope["sweep"], scope["id"]
    series, seq = (run, 0) if calibration else (m["series"], m["slice"])
    base = private(private(root) / identity["name"])
    archive = private(base / "original-sweeps")
    saved = archive / (seal + ".zip")
    with closing(history.connect(base)) as db:
        db.execute(SCHEMA)
        db.execute(
            "CREATE INDEX IF NOT EXISTS by_station_clock ON reading(source,category,journal)"
        )
        if (
            db.execute("SELECT 1 FROM installation LIMIT 1").fetchone()
            or db.execute(
                "SELECT 1 FROM reading WHERE installation!=? LIMIT 1",
                (identity["installation"],),
            ).fetchone()
        ):
            raise ValueError("Use a dedicated receiver store")
        old = db.execute(
            "SELECT run,digest,sealed,rows,series,sequence FROM collector_slice "
            "WHERE run=? OR (series=? AND sequence=?)",
            (run, series, seq),
        ).fetchall()
        if old and old != [(run, digest, seal, count, series, seq)]:
            raise ValueError("Conflicting series or changed archive")
        for sid in scope["sessions"]:
            if db.execute(
                "SELECT 1 FROM run_scope WHERE session=? AND artifact!=? LIMIT 1",
                (sid, digest),
            ).fetchone():
                raise ValueError("Cross-slice session")
        if not saved.exists():
            os.link(sweep_zip, saved)
            fsync_dir(archive)
        if checksum(saved) != seal:
            raise ValueError("Stored seal mismatch")
        added = history.backfill_analysis(db, run_zip, digest)
        if added not in (0, count):
            raise ValueError("Partial history overlap")
        with db:
            db.execute(
                "INSERT OR IGNORE INTO collector_slice VALUES(?,?,?,?,?,?,?,?,?,?)",
                (
                    run,
                    digest,
                    seal,
                    m["started"],
                    m["ended"],
                    time.time_ns() // 1000000,
                    count,
                    len(scope["limitations"]),
                    seq,
                    series,
                ),
            )
        receipt = db.execute(
            "SELECT digest,sealed,rows,received FROM collector_slice WHERE run=?",
            (run,),
        ).fetchone()
        if not receipt or receipt[:3] != (digest, seal, count):
            raise ValueError("Missing receipt")
        verified = db.execute(
            "SELECT count(*) FROM reading r JOIN run_scope s ON "
            "s.installation=r.installation AND s.session=r.session WHERE s.artifact=?",
            (digest,),
        ).fetchone()[0]
        if (
            verified != count
            or checksum(base / "original-runs" / (digest + ".zip")) != digest
        ):
            raise ValueError("History readback mismatch")
        fsync_dir(base / "original-runs")
        fsync_dir(base)
        return {
            "version": 1,
            "run": run,
            "digest": digest,
            "sealed": seal,
            "rows": count,
            "added": added,
            "received": receipt[3],
            "receiver": identity["name"],
        }
