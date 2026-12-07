#!/usr/bin/env python3
"""Pull sealed DD Pocket archives and verify an idempotent MeshDeck station import."""
import argparse
import configparser
import contextlib
import datetime as dt
import fcntl
import hashlib
import json
import os
import re
import shlex
import shutil
import sqlite3
import subprocess
import sys
import tempfile
import zipfile
from collections import Counter
from pathlib import Path

from pocket_records import MAX_ZIP, NODE, SESSION, SyncError, digest, encoded, read_survey

STATION = "dd-pocket"
SCOPE = "station:" + STATION
OUTBOX = "/data/data/com.digitaldropkick.pocket.internal/files/survey-outbox"
STATE = Path.home() / ".local/state/dd-pocket-sync"
CONFIG = Path.home() / ".config/dd-pocket-sync/config.ini"
STATUS_PATH = "/sdcard/Download/DD-Pocket-Sync/status.txt"


def now():
    return dt.datetime.now(dt.timezone.utc).isoformat(timespec="seconds")


def write_atomic(path, data):
    path.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as f:
        tmp = Path(f.name)
        try:
            f.write(data)
            f.flush()
            os.fsync(f.fileno())
        except BaseException:
            tmp.unlink(missing_ok=True)
            raise
    try:
        os.replace(tmp, path)
        fd = os.open(path.parent, os.O_RDONLY)
        try:
            os.fsync(fd)
        finally:
            os.close(fd)
    finally:
        tmp.unlink(missing_ok=True)


def revision_check(state, sid, sha, rows):
    pointer = state / "sessions" / (sid + ".json")
    if not pointer.exists():
        return pointer
    prior = json.loads(pointer.read_bytes()).get("sha256")
    if not isinstance(prior, str) or not re.fullmatch("[0-9a-f]{64}", prior):
        raise SyncError("Invalid prior session pointer")
    if prior == sha:
        return None
    previous = state / "receipts" / (prior + ".json")
    verified = receipt_check(json.loads(previous.read_bytes()), sid, prior)
    if not verified["rows"].keys() <= rows.keys():
        raise SyncError("Changed archive retracts verified observations; original retained for review")
    for ident, row in verified["rows"].items():
        if row != rows[ident]:
            raise SyncError("Changed archive revises verified measurements; both archives retained for review")
    return pointer


def config():
    cfg = configparser.ConfigParser(interpolation=None)
    with CONFIG.open() as f:
        cfg.read_file(f)
    c = cfg["sync"]
    if (not re.fullmatch(r"[A-Za-z0-9_]+@[A-Za-z0-9.-]+", c["phone"])
            or not 1 <= c.getint("port") <= 65535 or not NODE.fullmatch(c["receiver"]) or Path(c["database"]).name != "history.sqlite3"):
        raise SyncError("Invalid phone endpoint or receiver in configuration")
    return c


class Phone:
    def __init__(self, c):
        self.args = ["ssh", "-T", "-o", "BatchMode=yes", "-o", "StrictHostKeyChecking=yes",
                     "-o", "IdentitiesOnly=yes", "-o", "ConnectTimeout=6", "-o", "ServerAliveInterval=8",
                     "-o", "ServerAliveCountMax=2", "-o", "LogLevel=ERROR", "-i",
                     str(Path(c["key"]).expanduser()), "-p", c["port"], c["phone"]]

    def command(self, script, *, root=False, output=None, data=None, timeout=120):
        if root:
            script = 'export PATH=/system/bin; unset LD_PRELOAD LD_LIBRARY_PATH; set -eu; ' + script
            script = 'su -c ' + shlex.quote(script)
        try:
            p = subprocess.run(self.args + [script], input=data,
                               stdin=subprocess.DEVNULL if data is None else None,
                               stdout=subprocess.PIPE if output is None else output,
                               stderr=subprocess.PIPE, timeout=timeout)
        except subprocess.TimeoutExpired as e:
            raise SyncError("Phone request timed out; next scheduled run will retry") from e
        if p.returncode:
            error = p.stderr.lower()
            if b"host key" in error or b"identification has changed" in error:
                reason = "SSH host key check failed; verify the saved host fingerprint"
            elif b"permission denied" in error or b"not allowed" in error:
                reason = "Phone authentication or outbox permission denied"
            elif p.returncode == 255:
                reason = "Phone unreachable over SSH; check Tailscale and Termux SSH"
            else:
                reason = "Phone command failed; check outbox permission and source availability"
            raise SyncError(reason)
        return p.stdout

    def inventory(self):
        # Hash sources on the phone, including same-size replacements. Only changed ZIP bytes leave it.
        result = self.command('cd ' + OUTBOX + '; for f in *.zip; do '
                              '[ -e "$f" ] || continue; [ -f "$f" ] && [ ! -L "$f" ] || exit 3; '
                              'sha256sum "./$f" || exit; done', root=True)
        entries = {}
        for line in result.decode("ascii").splitlines():
            m = re.fullmatch(r"([a-f0-9]{64})  \./([^/]+)\.zip", line)
            if not m or not SESSION.fullmatch(m[2]) or m[2] in entries:
                raise SyncError("Unexpected phone outbox manifest entry")
            entries[m[2]] = m[1]
        return entries

    def pull(self, sid, sha, output):
        if not SESSION.fullmatch(sid):
            raise SyncError("Invalid survey filename")
        # Bound bytes even if the source changed between the inventory and transfer.
        self.command(f'cd {OUTBOX}; f={sid}.zip; [ -f "$f" ] && [ ! -L "$f" ]; '
                     f'[ "$(stat -c %s "$f")" -le {MAX_ZIP} ]; head -c {MAX_ZIP + 1} "$f"',
                     root=True, output=output, timeout=180)
        output.flush()
        os.fsync(output.fileno())
        if digest(Path(output.name)) != sha:
            raise SyncError("Transfer SHA-256 mismatch or source changed; retry pending")

    def publish_status(self, text):
        script = ('set -eu; umask 077; d=/sdcard/Download/DD-Pocket-Sync; '
                  '[ ! -L "$d" ]; mkdir -p "$d"; t=$(mktemp "$d/.status.XXXXXXXX"); '
                  'trap \'[ ! -e "$t" ] || unlink "$t"\' EXIT; cat > "$t"; '
                  'mv -f "$t" "$d/status.txt"')
        self.command(script, data=text.encode(), timeout=18)


def readable_db(path):
    return sqlite3.connect(path.absolute().as_uri() + "?mode=ro", uri=True, timeout=10)


def existing(db, ident):
    row = db.execute("SELECT node,kind,observed,measurement_time,measurements,evidence "
                     "FROM network_observations WHERE scope=? AND ident=?", (SCOPE, ident)).fetchone()
    if not row:
        return None
    return dict(record_type="observation", ident=ident, node=row[0], kind=row[1], observed=row[2],
                measurement_time=row[3], measurements=json.loads(row[4]), evidence=json.loads(row[5]))


def missing_fields(got, expected):
    for k in ("ident", "kind", "node", "observed", "measurement_time"):
        if got.get(k) != expected[k]:
            raise SyncError("Existing station ID conflicts with archived measurement; review required")
    missing = {}
    for container in ("measurements", "evidence"):
        actual = got[container]
        for k, v in expected[container].items():
            if k in actual and actual[k] != v:
                raise SyncError("Existing station field conflicts with archived measurement; review required")
            if k not in actual:
                missing.setdefault(container, {})[k] = v
    return missing


def compatible_legacy(got, row, missing):
    # Early Pocket exports contained observations with the same stable ID and
    # antenna label but without the later packet association fields.
    if (row["kind"] != "packet" or not got["measurements"].get("antenna_label")
            or set(missing) != {"measurements"}
            or not set(missing["measurements"]) <= {"packet_id", "path", "receiver_position_id"}
            or not {"rssi", "survey_id"} <= got["measurements"].keys()):
        raise SyncError("Incomplete non-legacy station row; review required")


def station_verify(db, rows, *, tolerate_legacy=False):
    repairs = []
    absent = 0
    for ident, r in rows.items():
        got = existing(db, ident)
        if got is None:
            absent += 1
            continue
        missing = missing_fields(got, r)
        if missing:
            compatible_legacy(got, r, missing)
            if not tolerate_legacy:
                raise SyncError("Station row is missing archived association fields")
            repairs.append((ident, missing["measurements"]))
        receipt = db.execute("SELECT 1 FROM station_receipts WHERE scope=? AND event_ident=? AND station_id=?",
                             (SCOPE, ident, SCOPE)).fetchone()
        if receipt is None:
            raise SyncError("MeshDeck station receipt missing for an existing ID")
    return absent, repairs


def fill_legacy(db_path, rows, baseline, audit_dir):
    """Fill only independently backed-up and value-checked legacy rows. Leave ingested times intact."""
    with contextlib.closing(sqlite3.connect(db_path.absolute().as_uri() + "?mode=rw", uri=True, timeout=15)) as db:
        db.execute("BEGIN IMMEDIATE")
        try:
            absent, repairs = station_verify(db, rows, tolerate_legacy=True)
            if absent:
                raise SyncError("MeshDeck importer did not store every selected observation")
            with contextlib.closing(readable_db(baseline)) as old:
                for ident, fields in repairs:
                    before = existing(db, ident)
                    saved = existing(old, ident)
                    if before != saved:
                        raise SyncError("Legacy field repair requires a matching pre-import backup row")
                    after = dict(before["measurements"], **fields)
                    before_json = db.execute("SELECT measurements FROM network_observations WHERE scope=? AND ident=?",
                                             (SCOPE, ident)).fetchone()[0]
                    audit = dict(scope=SCOPE, ident=ident, before=before_json, after=encoded(after))
                    receipt = audit_dir / (hashlib.sha256(ident.encode()).hexdigest() + ".json")
                    if receipt.exists():
                        if json.loads(receipt.read_bytes()) != audit:
                            raise SyncError("Conflicting prior legacy repair receipt")
                    else:
                        write_atomic(receipt, (encoded(audit) + "\n").encode())
                    changed = db.execute("UPDATE network_observations SET measurements=? "
                                         "WHERE scope=? AND ident=? AND measurements=?",
                                         (audit["after"], SCOPE, ident, before_json)).rowcount
                    if changed != 1:
                        raise SyncError("Legacy observation changed during repair")
            if station_verify(db, rows)[0]:
                raise SyncError("Post-repair station verification failed")
            db.commit()
        except BaseException:
            db.rollback()
            raise
    return len(repairs)


def receipt_digest(data):
    return hashlib.sha256(encoded({k:v for k,v in data.items() if k != "receipt_digest"}).encode()).hexdigest()


def receipt_check(data, sid, sha):
    if (data.get("version") != 1 or data.get("session") != sid or data.get("sha256") != sha
            or not isinstance(data.get("rows"), dict)
            or data.get("receipt_digest") != receipt_digest(data)):
        raise SyncError("Local verification receipt is invalid")
    return data


def read_status(state):
    path = state / "status.json"
    return json.loads(path.read_text()) if path.is_file() else {}


def status_text(data):
    if not data:
        return "DD Pocket → MeshDeck\nNo completed station sync check yet.\n"
    last = data.get("last_success") or "No successful run yet"
    lines = ["DD Pocket → MeshDeck", "Station: dd-pocket",
             "Latest check: " + str(data.get("checked_at", "unknown")),
             "Result: " + data["result"], "Last successful check: " + last]
    if "archives_seen" in data:
        lines.append("Phone outbox: {archives_seen} archives; {archives_verified} verified".format_map(data))
        lines.append("Journal: {journal_records} records; {receiver_surveys} receiver surveys".format_map(data))
        lines.append("Verified station evidence: {packets} RF packets and {positions} receiver positions".format_map(data))
        lines.append("This run: {transferred} ZIP transfers, {imported} new observations, "
                     "{enriched} legacy packets completed".format_map(data))
    if "database_packets" in data:
        lines.append(f"MeshDeck station database: {data['database_packets']} packets, {data['database_positions']} positions")
    if data.get("excluded"):
        lines.append("Excluded packet events: " + ", ".join(f"{v} {k}" for k, v in sorted(data["excluded"].items())))
    if "last_verified" in data and data["result"] != "verified":
        saved = data["last_verified"]
        lines.append(f"Previous verified check: {saved['archives']} archives, {saved['packets']} packets, {saved['positions']} positions")
    if data.get("error"):
        lines.append("Needs attention: " + data["error"])
    if data.get("errors"):
        lines.append("Archive issues: " + str(len(data["errors"])) + "; see the station user journal")
    if data.get("phone_status_error"):
        lines.append("Phone status delivery: pending retry")
    lines.append("Schedule: every five minutes. Times describe the last server check.")
    return "\n".join(lines) + "\n"


def run(c, phone, state, dry=False):
    stage = Path(c["staging"]).expanduser()
    db_path = Path(c["database"]).expanduser()
    baseline = Path(c["legacy_backup"]).expanduser()
    db_dir = db_path.parent
    receiver = c["receiver"]
    previous = read_status(state)
    result = dict(result="checking", checked_at=now(), last_success=previous.get("last_success"))
    if "last_verified" in previous:
        result["last_verified"] = previous["last_verified"]
    errors = []
    total = Counter()
    excluded = Counter()
    packet_ids, position_ids = set(), set()
    try:
        manifest = phone.inventory()
        result["archives_seen"] = len(manifest)
        with tempfile.TemporaryDirectory(prefix="pocket-sync-", dir=state if not dry else None) as tmp:
            for sid, sha in sorted(manifest.items()):
                try:
                    blob = stage / ".pocket-sync" / "archives" / (sha + ".zip")
                    manual = stage / (sid + ".zip")
                    receipt = state / "receipts" / (sha + ".json")
                    summary_path = state / "field-summaries" / (sha + ".json")
                    survey = None
                    if blob.is_file() and not blob.is_symlink():
                        if digest(blob) != sha:
                            raise SyncError("Local preserved ZIP failed SHA-256; repair the copy before continuing")
                        path = blob
                    elif manual.is_file() and not manual.is_symlink() and digest(manual) == sha:
                        path = manual
                    else:
                        path = Path(tmp) / (sid + ".zip")
                        with path.open("xb") as out:
                            phone.pull(sid, sha, out)
                        if digest(path) != sha:
                            raise SyncError("Downloaded archive differs from the source manifest")
                        total["transferred"] += 1
                    if not dry and path != blob:
                        blob.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
                        # Copy into the destination filesystem, verify and then link without replacing.
                        with tempfile.NamedTemporaryFile(dir=blob.parent) as staged:
                            with path.open("rb") as f:
                                shutil.copyfileobj(f, staged)
                            staged.flush()
                            os.fsync(staged.fileno())
                            if digest(Path(staged.name)) != sha:
                                raise SyncError("Staged archive failed readback")
                            os.link(staged.name, blob)
                            directory = os.open(blob.parent, os.O_RDONLY | os.O_DIRECTORY)
                            try:
                                os.fsync(directory)
                            finally:
                                os.close(directory)
                        path = blob
                    if receipt.is_file():
                        info = receipt_check(json.loads(receipt.read_bytes()), sid, sha)
                        rows = info["rows"]
                    else:
                        survey = read_survey(path, sid, receiver)
                        rows = survey.rows
                        info = dict(version=1, session=sid, sha256=sha, source=survey.source,
                                    records=survey.records, packet_events=survey.packets, excluded=survey.excluded,
                                    rows=rows)
                    pointer = revision_check(state, sid, sha, rows)
                    with contextlib.closing(readable_db(db_path)) as db:
                        absent, repairs = station_verify(db, rows, tolerate_legacy=True)
                    if not dry and rows and (absent or repairs or not receipt.is_file()):
                        document = Path(tmp) / (sid + ".jsonl")
                        document.write_text("".join(encoded(r) + "\n" for r in rows.values()))
                        proc = subprocess.run([c["meshdeck"], "--data-dir", str(db_dir), "--json",
                                               "import-observations", str(document), "--station", STATION],
                                              capture_output=True, text=True, timeout=90)
                        if proc.returncode:
                            raise SyncError("MeshDeck import command failed; archive retained for retry")
                        ack = json.loads(proc.stdout)
                        if ack.get("station_scope") != SCOPE or type(ack.get("imported_observations")) is not int:
                            raise SyncError("Unrecognized MeshDeck import acknowledgement")
                        total["imported"] += ack["imported_observations"]
                        if repairs:
                            total["enriched"] += fill_legacy(db_path, rows, baseline, state / "legacy-repairs")
                        with contextlib.closing(readable_db(db_path)) as db:
                            if station_verify(db, rows)[0]:
                                raise SyncError("Station database readback is incomplete")
                    if dry:
                        total["would_import"] += absent
                        total["would_enrich"] += len(repairs)
                    elif not receipt.is_file():
                        info["verified_at"] = now()
                        info["receipt_digest"] = receipt_digest(info)
                        write_atomic(receipt, (encoded(info) + "\n").encode())
                    if not dry and not summary_path.is_file():
                        if survey is None:
                            survey = read_survey(path, sid, receiver)
                        summary = dict(survey.summary, records=survey.records, sha256=sha)
                        write_atomic(summary_path, (encoded(summary) + "\n").encode())
                    if not dry and pointer:
                        write_atomic(pointer, (encoded({"sha256": sha}) + "\n").encode())
                    total["archives_verified"] += 1
                    total["journal_records"] += info["records"]
                    excluded.update(info["excluded"])
                    total["receiver_surveys"] += info["source"] in ("receiver", "termux")
                    packet_ids.update(i for i,r in rows.items() if r["kind"] == "packet")
                    position_ids.update(i for i,r in rows.items() if r["kind"] == "position")
                except (SyncError, OSError, ValueError, KeyError, TypeError, OverflowError,
                        sqlite3.Error, zipfile.BadZipFile, subprocess.SubprocessError) as exc:
                    # Do not include values from private JSON or arbitrary tool output in logs.
                    reason = str(exc) if isinstance(exc, SyncError) else type(exc).__name__
                    print(f"Archive {sid} pending: {reason}", file=sys.stderr, flush=True)
                    errors.append(dict(session=sid, reason=reason))
        result.update({k:total[k] for k in ("archives_verified", "journal_records", "receiver_surveys",
                                           "transferred", "imported", "enriched", "would_import", "would_enrich")})
        result.update(packets=len(packet_ids), positions=len(position_ids), excluded=excluded, errors=errors)
        with contextlib.closing(readable_db(db_path)) as db:
            counts = dict(db.execute("SELECT kind,count(*) FROM network_observations WHERE scope=? GROUP BY kind", (SCOPE,)))
        result.update(database_packets=counts.get("packet", 0), database_positions=counts.get("position", 0))
        result["result"] = "partial" if errors else "verified"
        if not errors and not dry:
            result["last_success"] = now()
            result["last_verified"] = dict(archives=total["archives_verified"], packets=len(packet_ids), positions=len(position_ids))
    except (OSError, ValueError, sqlite3.Error, UnicodeError, SyncError) as exc:
        result["result"] = "retry pending"
        result["error"] = str(exc) if isinstance(exc, SyncError) else type(exc).__name__
        result.pop("archives_seen", None)
    if not dry:
        write_atomic(state / "status.json", (encoded(result) + "\n").encode())
        if result["result"] != "retry pending" and c.getboolean("phone_status", fallback=False):
            try:
                phone.publish_status(status_text(result))
            except (OSError, ValueError, SyncError):
                result["phone_status_error"] = True
                write_atomic(state / "status.json", (encoded(result) + "\n").encode())
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--status", action="store_true", help="read the last check without contacting the phone")
    mode.add_argument("--dry-run", action="store_true", help="validate sources and preview database changes without writing")
    parser.add_argument("--json", action="store_true", help="emit machine-readable aggregate status")
    args = parser.parse_args()
    os.umask(0o077)
    if args.status:
        result = read_status(STATE)
    else:
        c = config()
        if args.dry_run:
            # Directory flock is shared with the service. A first dry run needs no state or lock file.
            if not STATE.exists():
                result = run(c, Phone(c), STATE, True)
            else:
                result = locked(c, True)
        else:
            STATE.mkdir(mode=0o700, parents=True, exist_ok=True)
            result = locked(c, False)
    print(encoded(result) if args.json else status_text(result), end="\n" if args.json else "")
    if args.dry_run and not args.json and "would_import" in result:
        print(f"Dry run: {result['would_import']} new rows, {result['would_enrich']} legacy rows to complete. No changes saved.")
    return 0 if args.status or result.get("result") == "verified" else 1


def locked(c, dry):
    fd = os.open(STATE, os.O_RDONLY)
    try:
        try:
            fcntl.flock(fd, fcntl.LOCK_SH | fcntl.LOCK_NB if dry else fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            raise SyncError("Another synchronization is already running")
        return run(c, Phone(c), STATE, dry)
    finally:
        os.close(fd)


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (OSError, ValueError, KeyError, configparser.Error, SyncError) as exc:
        print("pocket-sync:", str(exc) if isinstance(exc, SyncError) else type(exc).__name__, file=sys.stderr)
        sys.exit(1)
