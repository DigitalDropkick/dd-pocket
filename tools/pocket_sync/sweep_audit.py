"""Check one private Sweep ZIP offline and optionally compare it with a Pocket history index.

The default output contains counts only. --private writes per-line interpretations.
--native-private writes per-session proof including capture digests. No extraction,
import, radio access or source cursor changes.
"""

import argparse
import json
import os
import re
import sqlite3
import struct
import tempfile
import zipfile
import zlib
from collections import Counter, defaultdict
from contextlib import ExitStack, closing
from pathlib import Path

import history_store
import radio_id
import sweep_native
import sweep_repeat
from reanalyze import ble_delivery, bounded_lines, digest, receiver, verify_members

TABLES = {
    "field-runs.jsonl": "field_runs",
    "receiver-runs.jsonl": "receiver_runs",
    "writer-health.jsonl": "writer_receipts",
    "observations.jsonl": "observations",
    "receiver-events.jsonl": "receiver_events",
}
REQUIRED = set(TABLES) | {"ownership.jsonl", "native-receipts.jsonl", "manifest.json"}
EVENTS = {"packet": "USB receiving radio", "fix": "Handset location provider"}
SOURCES = {key.split("/")[0] for key in radio_id.ROLES} | {
    radio_id.BLE,
    "LoRa",
    "Receiver journal",
    *EVENTS.values(),
}


def lines(z, name):
    with z.open(name) as file:
        for line in bounded_lines(file):
            row = json.loads(line)
            if not isinstance(row, dict):
                raise TypeError("Object expected")
            yield row


def header(z):
    names = set(z.namelist())
    extras = names - REQUIRED - {"SHA256SUMS"}
    if not REQUIRED <= names or any(
        not re.fullmatch(r"native/[A-Za-z0-9_-]{1,96}\.zip", name) for name in extras
    ):
        raise ValueError("Unsupported Sweep layout")
    checks = verify_members(z)
    meta = json.loads(z.read("manifest.json"))
    if (
        meta["schema"] != "dd-pocket-sweep-v1"
        or not isinstance(meta["run"], str)
        or not meta["run"]
        or not isinstance(meta["limitations"], list)
        or not isinstance(meta["counts"], dict)
    ):
        raise ValueError("Invalid Sweep manifest")
    prefix = "coverage-owner/" + meta["run"] + "/"
    sessions = {}
    for entry in lines(z, "ownership.jsonl"):
        name = entry["name"]
        sid = name.removeprefix(prefix)
        if not name.startswith(prefix) or not sid or sid in sessions or "/" in sid:
            raise ValueError("Invalid Sweep ownership")
        sessions[sid] = entry.get("row", {}).get("source")
    return meta, checks, sessions, len(extras)


def reading(r, observation):
    raw, sid, at = r["row"], r["sid"], r["t"]
    if not isinstance(raw, dict) or type(at) is not int or not 0 < at < 2**63:
        raise ValueError("Invalid original")
    if observation:
        kind, event, source = "observation", None, r["src"]
        if (
            not isinstance(source, str)
            or not source
            or not isinstance(r["k"], str)
            or not r["k"]
            or raw["src"] != source
            or raw["key"] != r["k"]
            or raw["session"] != sid
            or type(raw["at"]) is not int
            or raw["at"] != at
        ):
            raise ValueError("Observation and envelope disagree")
        key = (source, r["k"])
    else:
        kind, event = "receiver_event", r["kind"]
        if not isinstance(event, str) or not event or type(r["seq"]) is not int or r["seq"] <= 0:
            raise ValueError("Invalid receiver event")
        source = EVENTS.get(event, "Receiver journal")
        key = r["seq"]
    signature = history_store.reading_signature(kind, source, event, sid, at, raw)
    return (
        key,
        signature,
        {
            "kind": kind,
            "event_type": event,
            "source": source,
            "original_session_id": sid,
            "journal_time_ms": at,
            "measurement": {"retained_original": raw},
        },
    )


def compare(path, saved):
    """V1 Sweep has no installation ID. Only compare sessions anchored by exact originals."""
    with closing(sqlite3.connect(Path(path).resolve().as_uri() + "?mode=ro", uri=True)) as db:
        db.execute("PRAGMA query_only=ON")
        db.execute("PRAGMA trusted_schema=OFF")
        db.execute("BEGIN")
        if db.execute("PRAGMA user_version").fetchone() != (1,):
            raise ValueError("Unsupported history")
        installs = set()
        counts = Counter()
        additional = Counter()
        # A manual backfill can have readings before an installation checkpoint exists.
        # Keep the leading installation column in by_session for every membership probe.
        owners = [row[0] for row in db.execute("SELECT DISTINCT installation FROM reading")]
        for sid, signatures in saved.items():
            found = defaultdict(Counter)
            for install in owners:
                for signature, source in db.execute(
                    "SELECT signature,source FROM reading WHERE installation=? AND session=?",
                    (install, sid),
                ):
                    found[install][signature, source if source in SOURCES else "Other"] += 1
            matched = [k for k, v in found.items() if signatures.keys() & v.keys()]
            if len(matched) != 1:
                counts["unverified_sessions"] += 1
                counts["unverified_zip_rows"] += sum(signatures.values())
                continue
            installs.add(matched[0])
            existing = found[matched[0]]
            counts["matched_sessions"] += 1
            counts["matched_rows"] += sum((existing & signatures).values())
            counts["zip_only"] += sum((signatures - existing).values())
            for (_, source), n in (existing - signatures).items():
                additional[source] += n
        if len(installs) > 1:
            raise ValueError("Ambiguous history installation")
        counts["history_only"] = sum(additional.values())
        complete = bool(installs) and not any(
            counts[k] for k in ("unverified_sessions", "zip_only", "history_only")
        )
        return dict(counts, same_rows=complete, history_only_by_source=additional)


def audit(path, history=None, private=None, expected=None, *, native_private=None):
    if private and native_private:
        raise ValueError("Choose one private output")
    output = private or native_private
    with ExitStack() as stack:
        stream = stack.enter_context(Path(path).open("rb"))
        archive_sha = digest(stream)
        if expected and expected != archive_sha:
            raise ValueError("Archive hash mismatch")
        z = stack.enter_context(sweep_native.checked_zip(stream))
        meta, checks, sessions, native = header(z)
        index = stack.enter_context(closing(sqlite3.connect("")))
        evidence = sweep_native.NativeAudit(sessions, index)
        recording = sweep_repeat.Recording(meta, sessions)
        for receipt in lines(z, "native-receipts.jsonl"):
            evidence.receipt(receipt)
        out = (
            stack.enter_context(
                tempfile.NamedTemporaryFile(mode="w", dir=Path(output).parent, encoding="utf-8")
            )
            if output
            else None
        )
        counts, levels, states, rules, receipts = (Counter() for _ in range(5))
        saved = {sid: Counter() for sid in sessions}
        for member, table in TABLES.items():
            seen = set()
            n = 0
            for n, r in enumerate(lines(z, member), 1):
                sid = r.get("sid", r.get("id"))
                if sid not in sessions:
                    raise ValueError("Unowned session")
                if member not in ("observations.jsonl", "receiver-events.jsonl"):
                    recording.row(member, sid, r)
                    continue
                key, signature, item = reading(r, member == "observations.jsonl")
                if key in seen:
                    raise ValueError("Duplicate row")
                seen.add(key)
                src = item["source"]
                label = src if src in SOURCES else "Other"
                counts[label] += 1
                if history:
                    saved[sid][signature, label] += 1
                raw = r["row"]
                if src == sweep_native.SOURCE:
                    evidence.observation(sid, raw)
                quality = ble_delivery(item, raw)
                recording.row(member, sid, r, quality)
                if quality:
                    receipts[quality] += 1
                if not radio_id.eligible(src, raw.get("class") or item["event_type"]):
                    continue
                facts = radio_id.classify(item)
                view = radio_id.present(facts)
                levels[view["level"]] += 1
                states[facts["state"]] += 1
                rules.update({hit[0] for hit in facts["facts"]})
                if private:
                    ref = {
                        "archive_sha256": archive_sha,
                        "member": member,
                        "line": n,
                        "session": sid,
                        "measured_ms": r["t"],
                        "source": src,
                        "receiver": receiver(src, raw),
                        "signature": signature,
                        "interpretation": view,
                    }
                    out.write(json.dumps(ref, ensure_ascii=False, allow_nan=False) + "\n")
            if type(meta["counts"].get(table)) is not int or meta["counts"][table] != n:
                raise ValueError("Member count mismatch")
        result = {
            "version": radio_id.VERSION,
            "members": len(checks),
            "native_archives": native,
            "native_evidence": evidence.verify(
                z, checks, archive_sha, out if native_private else None
            ),
            "recording": recording.report(evidence.receipts),
            "limitations": len(meta["limitations"]),
            "rows_by_source": counts,
            "levels": levels,
            "states": states,
            "rules": rules,
            "ble_receipts": receipts,
            "usb_packets": counts["USB receiving radio"],
            "normalized_copies": counts["LoRa"],
        }
        if history:
            result["comparison"] = compare(history, saved)
        if out:
            out.flush()
            os.fsync(out.fileno())
            os.link(out.name, output)
        return result


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("archive", type=Path)
    cli.add_argument("--history", type=Path, help="Read-only local Pocket history.sqlite3")
    cli.add_argument("--sha256", help="Expected SHA-256 from a trusted copy")
    output = cli.add_mutually_exclusive_group()
    output.add_argument("--private", type=Path, help="New owner-only interpretation JSONL file")
    output.add_argument("--native-private", type=Path, help="New owner-only native proof JSONL file")
    cli.add_argument(
        "--require-native", action="store_true",
        help="Require at least one native session and complete proof for every group",
    )
    cli.add_argument(
        "--require-repeat", metavar="MINUTES", type=int, choices=(20, 40, 60),
        help="Require a verified Classic-off repeat with fresh managed Wi-Fi and screen-off BLE in both cycles",
    )
    args = cli.parse_args()
    try:
        result = audit(
            args.archive, args.history, args.private, args.sha256, native_private=args.native_private
        )
    except (
        OSError,
        EOFError,
        ValueError,
        TypeError,
        KeyError,
        IndexError,
        AttributeError,
        RuntimeError,
        OverflowError,
        sqlite3.Error,
        struct.error,
        zipfile.BadZipFile,
        zlib.error,
    ):
        cli.exit(1, "Cannot verify this Sweep archive, history or output path.\n")
    print(json.dumps(result, indent=2, sort_keys=True))
    native = result["native_evidence"]
    if args.require_native and (
        not native["sessions"] or native["verified_complete"] != native["sessions"]
    ):
        cli.exit(1, "Complete native evidence unavailable for one or more groups.\n")

    if args.require_repeat:
        proof = result["recording"]
        if (proof["requested_minutes"] != args.require_repeat
                or proof["effective_minutes"] != args.require_repeat
                or not proof["repeat_verified"]):
            cli.exit(1, "Requested screen-off Android repeat could not be established.\n")
        if args.require_native and not proof["native_groups_started_in_second_cycle"]:
            cli.exit(1, "No new verified native group began during the second cycle.\n")
