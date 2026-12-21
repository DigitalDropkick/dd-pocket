"""Verify a Pocket ZIP and reinterpret its private originals entirely offline.

Default output is aggregate and contains no observed identifier or field value.
--private writes an exclusive new owner-only file with journal references.
No extraction, device connection, database writes or acknowledgement.
"""

import argparse
import hashlib
import json
import os
import tempfile
import zipfile
from collections import Counter
from contextlib import ExitStack
from pathlib import Path

import radio_id

MAX_LINE = 4 * 1024 * 1024
LEGACY_RADIO = "radio/1.0"
REMOVAL_FIELDS = {"record_id", "cursor", "kind", "removed_record_id"}
OBSERVATION_KEYS = ("record_id", "cursor", "source", "original_session_id", "journal_time_ms")
RUN_MEMBERS = {
    "context/field_run.jsonl",
    "context/receiver_run.jsonl",
    "context/write_health.jsonl",
    "context/snapshot.jsonl",
    "context/snapshot_member.jsonl",
    "context/receipt.jsonl",
}


def digest(stream):
    h = hashlib.sha256()
    for chunk in iter(lambda: stream.read(1024 * 1024), b""):
        h.update(chunk)
    return h.hexdigest()


def verify_members(z, *, legacy=False):
    names = z.namelist()
    required = {"SHA256SUMS", "records.jsonl" if legacy else "manifest.json"}
    if len(names) != len(set(names)) or not required <= set(names):
        raise ValueError("Missing or duplicate members")
    checks = {}
    if any(
        z.getinfo(n).file_size > MAX_LINE for n in ("SHA256SUMS", "manifest.json") if n in names
    ):
        raise ValueError("Oversize manifest")
    for line in z.read("SHA256SUMS").decode().splitlines():
        value, name = line.split(None, 1)
        name = name.strip()
        if name in checks or len(value) != 64:
            raise ValueError("Invalid checksum index")
        checks[name] = value
    if set(checks) != set(names) - {"SHA256SUMS"}:
        raise ValueError("Checksum coverage incomplete")
    for name, value in checks.items():
        if name != "records.jsonl":
            with z.open(name) as f:
                if digest(f) != value:
                    raise ValueError("Analysis member hash mismatch")
    return checks


def envelope(row, *, private):
    """Check the journal envelope without interpreting or repairing the retained bytes."""
    if (
        not isinstance(row, dict)
        or not isinstance(row.get("record_id"), str)
        or not row["record_id"]
        or type(row.get("cursor")) is not int
        or not 0 < row["cursor"] < 2**63
    ):
        raise ValueError("Invalid journal identity")
    inst, _, seq = row["record_id"].rpartition("/")
    if not inst or len(inst) > 80 or seq != str(row["cursor"]):
        raise ValueError("Invalid journal identity")
    if row.get("kind") == "removed":
        if set(row) != REMOVAL_FIELDS or not isinstance(row["removed_record_id"], str):
            raise ValueError("Invalid removal envelope")
        owner, _, number = row["removed_record_id"].rpartition("/")
        if (
            owner != inst
            or not 1 <= len(number) <= 19
            or not number.isascii()
            or not number.isdecimal()
            or number.startswith("0")
            or int(number) >= row["cursor"]
        ):
            raise ValueError("Invalid deletion reference")
        return
    ms = row.get("measurement")
    if (
        row.get("kind") not in ("observation", "receiver_event")
        or not isinstance(row.get("source"), str)
        or not row["source"]
        or type(row.get("journal_time_ms")) is not int
        or not 0 <= row["journal_time_ms"] < 2**63
        or not isinstance(ms, dict)
        or "removed_record_id" in row
    ):
        raise ValueError("Invalid observation envelope")
    if not private:
        if (
            "retained_original" in ms
            or "interpretation" in ms
            or any(key in row for key in ("interpretation", "original_session_id", "event_seq"))
        ):
            raise ValueError("Unexpected private journal fields")
        return
    if (
        not isinstance(ms.get("retained_original"), dict)
        or not isinstance(row.get("original_session_id"), str)
        or "interpretation" in row
        and not isinstance(row["interpretation"], dict)
    ):
        raise ValueError("Private original and session required")
    if "session_ref" in row:
        sid = row["original_session_id"]
        alias = hashlib.sha256((inst + "\n" + sid).encode()).hexdigest() if sid else ""
        if row["session_ref"] != alias:
            raise ValueError("Private session reference mismatch")
    if "event_seq" in row and (
        row["kind"] != "receiver_event"
        or row["source"] != "USB receiving radio"
        or type(row["event_seq"]) is not int
        or not 0 < row["event_seq"] < 2**63
    ):
        raise ValueError("Invalid USB event sequence")


class Continuity:
    """Full streams explain skipped cursors with append-only removal records."""

    def __init__(self, manifest):
        if not isinstance(manifest, dict) or not manifest:
            raise ValueError("Invalid manifest")
        self.manifest = manifest
        self.inst = manifest["installation_id"]
        self.mode = manifest["mode"]
        self.last = self.lower = manifest["after_cursor"]
        self.high = manifest["through_cursor"]
        if (
            manifest.get("schema") != "dd-pocket-analysis-v1"
            or self.mode not in ("complete", "incremental", "period", "diagnostic", "run")
            or not isinstance(self.inst, str)
            or not self.inst
            or len(self.inst) > 80
            or type(self.lower) is not int
            or type(self.high) is not int
            or not 0 <= self.lower <= self.high < 2**63
            or (self.mode != "incremental" and self.lower)
        ):
            raise ValueError("Invalid manifest or cursor bounds")
        mask = manifest["privacy_mask"]
        if (
            type(mask) is not int
            or not 0 <= mask <= 127
            or mask & 120
            and mask & 7 != 7
            or mask & 64
            and not mask & 32
            or self.mode == "diagnostic"
            and mask
        ):
            raise ValueError("Inconsistent privacy mask")
        self.count = 0
        self.private = bool(mask & 16)
        self.sources = Counter()
        self.gaps = set()
        self.removed = set()
        self.run = None
        if self.mode == "run":
            from run_evidence import Run
            self.run = Run(manifest)
        self.window = None
        if self.mode == "period":
            span = manifest["window"]
            self.window = span["start_ms"], span["end_exclusive_ms"]
            if (
                not all(type(v) is int for v in self.window)
                or not 0 <= self.window[0] < self.window[1] < 2**63
            ):
                raise ValueError("Invalid time window")

    def add(self, r):
        envelope(r, private=self.private)
        seq = r["cursor"]
        if not self.last < seq <= self.high or r["record_id"] != f"{self.inst}/{seq}":
            raise ValueError("Invalid order, installation or cursor")
        if r["kind"] != "removed":
            self.sources[r["source"]] += 1
        if self.run:
            self.run.add(r)
        elif self.window:
            if (
                r["kind"] == "removed"
                or not self.window[0] <= r["journal_time_ms"] < self.window[1]
            ):
                raise ValueError("Reading outside half-open period")
        else:
            if seq - self.last > 1:
                if seq - self.last - 1 + len(self.gaps) > 1_000_000:
                    raise ValueError("Excessive cursor gap")
                self.gaps.update(range(self.last + 1, seq))
            if r.get("kind") == "removed":
                k = int(r["removed_record_id"].rsplit("/", 1)[-1])
                if k in self.removed or k > self.lower and k not in self.gaps:
                    raise ValueError("Invalid deletion reference")
                self.removed.add(k)
                self.gaps.discard(k)
        self.last = seq
        self.count += 1

    def finish(self):
        m = self.manifest
        if any(type(m[k]) is not int or m[k] < 0 for k in ("records_exported", "indexed_in_range")):
            raise ValueError("Invalid record counts")
        if "records_by_source" in m:
            counts = m["records_by_source"]
            if (
                not isinstance(counts, dict)
                or any(type(v) is not int for v in counts.values())
                or counts != dict(self.sources)
            ):
                raise ValueError("Source totals disagree")
        if self.mode == "diagnostic":
            if self.count or m["records_exported"]:
                raise ValueError("Unexpected diagnostic records")
            return
        if self.run:
            self.run.finish()
        if self.gaps or not self.window and not self.run and self.last != self.high:
            raise ValueError("Unexplained cursor gap")
        if any(
            type(v) is not int or v != self.count
            for v in (
                m["records_exported"],
                m["indexed_in_range"],
                m["entries"]["records.jsonl"],
            )
        ):
            raise ValueError("Record counts disagree")


def checked_archive(z, *, legacy=False):
    """Only the history writer accepts the pre-manifest private block format."""
    checks = verify_members(z, legacy=legacy)
    m = json.loads(z.read("manifest.json")) if "manifest.json" in checks else {}
    if (
        legacy
        and isinstance(m, dict)
        and ("manifest.json" not in checks or set(m) == {"installation_id"})
    ):
        return checks, m, None
    c = Continuity(m)
    entries = m["entries"]
    if (
        not isinstance(entries, dict)
        or set(entries) != set(checks) - {"manifest.json"}
        or any(type(v) is not int or v < 0 for v in entries.values())
        or ("records.jsonl" in entries) == (c.mode == "diagnostic")
    ):
        raise ValueError("Manifest entries disagree")
    mask = m["privacy_mask"]
    if not c.private and m.get("interpretation", "withheld") != "withheld":
        raise ValueError("Unexpected interpretation revision")
    if not mask & 8 and "operator_context_entries" in m:
        raise ValueError("Unexpected private context")
    for name in entries:
        if not c.private and (
            name.startswith("reports/")
            or name in ("context/receipt.jsonl", "context/snapshot_member.jsonl")
        ):
            raise ValueError("Unexpected private originals")
        if not mask & 8 and name.startswith("context/") and name not in RUN_MEMBERS:
            raise ValueError("Unexpected private context")
    if c.run:
        c.run.check_files(z, entries)
    elif ("termux/results.zip" in entries) != bool(mask & 32):
        raise ValueError("Unexpected or missing native bundle")
    if "context/receipt.jsonl" in entries and not mask & 8:
        # Run receipts may accompany originals. Operator reviews and experiments may not.
        with z.open("context/receipt.jsonl") as receipts:
            for line in bounded_lines(receipts):
                item = json.loads(line)
                name = item.get("name") if isinstance(item, dict) else None
                if not isinstance(name, str) or name.lower().startswith(
                    ("inventory-", "isolation/v1/", "comparison/v1/")
                ):
                    raise ValueError("Unexpected private receipt")
    return checks, m, c


def bounded_lines(stream):
    while True:
        line = stream.readline(MAX_LINE + 1)
        if not line:
            return
        if len(line) > MAX_LINE:
            raise ValueError("Oversize journal record")
        yield line


def journal_lines(z, checks, continuity):
    """Yield the exact input line alongside the validated row for lossless ingestion."""
    if "records.jsonl" not in checks:
        if not continuity or continuity.mode != "diagnostic":
            raise ValueError("Journal missing")
        continuity.finish()
        return
    h = hashlib.sha256()
    with z.open("records.jsonl") as f:
        for line in bounded_lines(f):
            h.update(line)
            r = json.loads(line)
            if continuity:
                continuity.add(r)
            else:
                envelope(r, private=True)
            yield r, line
    if h.hexdigest() != checks["records.jsonl"]:
        raise ValueError("Journal checksum mismatch")
    if continuity:
        continuity.finish()


def records(z, checks, continuity):
    for row, _ in journal_lines(z, checks, continuity):
        yield row


def change(prev, facts):
    if not prev:
        return "new projection"
    if prev == facts:
        return "unchanged"
    if prev.get("facts") != facts["facts"]:
        return "supporting fields changed"
    if prev.get("issues") != facts["issues"]:
        return "completeness changed"
    return "revision changed"


def previous_rows(stream, checksum):
    """One known decoder revision and one immutable journal per comparison."""
    revision = None
    for line in bounded_lines(stream):
        item = json.loads(line)
        p = item.get("interpretation") if isinstance(item, dict) else None
        if (
            not isinstance(p, dict)
            or type(item.get("cursor")) is not int
            or type(item.get("journal_time_ms")) is not int
            or item.get("journal_sha256") != checksum
            or p.get("v") not in (LEGACY_RADIO, radio_id.VERSION)
            or revision is not None
            and revision != p["v"]
            or not isinstance(p.get("facts"), list)
            or len(p["facts"]) > radio_id.MAX_FACTS
            or not isinstance(p.get("issues"), list)
            or len(p["issues"]) > len(radio_id.ISSUES)
        ):
            raise ValueError("Invalid comparison row or revision")
        revision = p["v"]
        for hit in p["facts"]:
            if (
                not isinstance(hit, list)
                or len(hit) != 3
                or not isinstance(hit[0], str)
                or hit[0] not in radio_id.RULES
                or type(hit[1]) is not int
                or not -1 <= hit[1] <= radio_id.MAX_BYTES
                or type(hit[2]) is not int
                or not 0 <= hit[2] <= radio_id.MAX_BYTES
            ):
                raise ValueError("Invalid comparison evidence")
        issues = [k for k in radio_id.ISSUES if k in p["issues"]]
        if (
            issues != p["issues"]
            or not (p["facts"] or issues)
            or p.get("state") != (issues[0] if issues else "complete")
        ):
            raise ValueError("Invalid comparison state")
        yield item


def receiver(source, raw):
    """Only name an external receiver when the original explicitly identifies it."""
    if source in ("USB receiving radio", "LoRa"):
        value = raw.get("receiver_node")
        return value if isinstance(value, str) and value.strip() else None
    return "handset"


def ble_delivery(record, raw):
    """Report closed-run delivery quality without modifying the observation counts.

    Period exports may contain only part of a run. Count receipts and caveats,
    never add sample totals from those receipts to the journal measurements.
    """
    if (
        not raw
        or record["kind"] != "receiver_event"
        or record["source"] != "Receiver journal"
        or record.get("event_type") != "receipt"
        or raw.get("state") != "capture_summary"
    ):
        return None
    c = raw.get("capture")
    if not isinstance(c, dict) or c.get("source") != radio_id.BLE:
        return None
    sid = record["original_session_id"]
    counters = ("callbacks", "filtered_callbacks", "accepted", "duplicates", "rejected")
    if (
        not sid
        or c.get("session") != sid
        or raw.get("receipt_id") != "capture_summary-" + sid
        or type(raw.get("at")) is not int
        or raw["at"] != record["journal_time_ms"]
        or type(c.get("version")) is not int
        or c["version"] != 1
        or c.get("listener_registered") is not False
        or c.get("state")
        not in ("complete", "stopped", "partial", "interrupted", "failed", "cancelled")
        or any(type(c.get(k)) is not int or not 0 <= c[k] < (1 << 53) for k in counters)
        or c["filtered_callbacks"] > c["callbacks"]
    ):
        return "unverified"
    filtered = c["filtered_callbacks"]
    both = min(filtered, c["callbacks"] - filtered)
    if "ble_overlap_version" not in c:
        return "possible_unaccounted_overlap" if both else "one_or_no_delivery_path"
    count = c.get("ble_overlap_callbacks")
    skew = c.get("ble_overlap_max_skew_ns")
    if (
        type(c["ble_overlap_version"]) is not int
        or c["ble_overlap_version"] != 1
        or type(count) is not int
        or not 0 <= count <= both
        or type(skew) is not int
        or not 0 <= skew <= 5_000_000
        or bool(count) != bool(skew)
        or c["accepted"] + c["duplicates"] + c["rejected"] + count > c["callbacks"]
    ):
        return "unverified"
    return "paired_overlaps_reported" if count else "overlap_check_clear"


def analyze(path, private=None, expected=None, previous=None):
    stats = {k: Counter() for k in ("levels", "states", "rules", "changes", "added", "removed")}
    with ExitStack() as stack:
        stream = stack.enter_context(Path(path).open("rb"))
        if expected and digest(stream) != expected:
            raise ValueError("Archive hash mismatch")
        z = stack.enter_context(zipfile.ZipFile(stream))
        checks, m, c = checked_archive(z)
        permitted = c.private
        if not permitted and (private or previous):
            raise ValueError("Private originals required")
        out = (
            stack.enter_context(
                tempfile.NamedTemporaryFile(dir=Path(private).parent, mode="w", encoding="utf-8")
            )
            if private
            else None
        )
        prior = prev = None
        if previous:
            prior = previous_rows(
                stack.enter_context(Path(previous).open("rb")), checks["records.jsonl"]
            )
            prev = next(prior, None)
        ble_only = prev is not None and prev["interpretation"]["v"] == LEGACY_RADIO
        matches = failures = unknown_receivers = corrected_receivers = 0
        ble_receipts = Counter()
        for r in records(z, checks, c):
            if r["kind"] == "removed":
                continue
            ms = r["measurement"]
            orig = ms.get("retained_original") if permitted else None
            if r["kind"] == "receiver_event":
                quality = ble_delivery(r, orig)
                if quality:
                    ble_receipts[quality] += 1
            category = (orig if permitted else ms).get("class") or r.get("event_type")
            if not radio_id.eligible(r.get("source"), category):
                continue
            facts = radio_id.classify(r) if permitted else radio_id.decode(None)
            hits = {row[0] for row in facts["facts"]}
            stats["levels"][radio_id.present(facts)["level"]] += 1
            stats["states"][facts["state"]] += 1
            stats["rules"].update(sorted(hits))
            embedded = r.get("interpretation") if permitted else None
            if (embedded or {}).get("v") == radio_id.VERSION or m.get(
                "interpretation"
            ) == radio_id.VERSION:
                if embedded != facts:
                    failures += 1
                else:
                    matches += 1
            old = (
                embedded
                if embedded and embedded.get("v") in (radio_id.VERSION, LEGACY_RADIO)
                else None
            )
            origin = receiver(r["source"], orig) if permitted else None
            if permitted and origin is None:
                unknown_receivers += 1
            if prior is not None:
                old = None
                # Only radio/1.0 legitimately omits all non-BLE observations.
                if not ble_only or (r["source"] == radio_id.BLE and category == "advertisement"):
                    # Older output defaulted missing USB/LoRa receivers to the handset.
                    # Accept that marker only for this same original and disclose the correction.
                    legacy_fallback = (
                        origin is None and prev is not None and prev.get("receiver") == "handset"
                    )
                    if (
                        prev is None
                        or "receiver" not in prev
                        or (prev["receiver"] != origin and not legacy_fallback)
                        or any(prev.get(k) != r[k] for k in OBSERVATION_KEYS)
                    ):
                        raise ValueError("Comparison is for a different observation")
                    corrected_receivers += int(legacy_fallback)
                    old = prev["interpretation"]
                    prev = next(prior, None)
            reason = change(old, facts)
            stats["changes"][reason] += 1
            previous_facts = (old or {}).get("facts")
            old_hits = {
                x[0]
                for x in (previous_facts if isinstance(previous_facts, list) else ())
                if isinstance(x, list)
                and len(x) == 3
                and isinstance(x[0], str)
                and x[0] in radio_id.RULES
            }
            stats["added"].update(sorted(hits - old_hits))
            stats["removed"].update(sorted(old_hits - hits))
            if out:
                item = {k: r[k] for k in OBSERVATION_KEYS}
                item.update(
                    interpretation=facts,
                    receiver=origin,
                    journal_sha256=checks["records.jsonl"],
                    change=reason,
                    reasons=radio_id.present(facts)["why"],
                )
                out.write(json.dumps(item, ensure_ascii=False, separators=(",", ":")) + "\n")
        if prev is not None:
            raise ValueError("Comparison has additional observations")
        if out:
            out.flush()
            os.fsync(out.fileno())
            os.link(out.name, private)
        return dict(
            version=radio_id.VERSION,
            mode=c.mode,
            members=len(checks),
            rows=c.count,
            originals=permitted,
            parity_matches=matches,
            parity_failures=failures,
            ble_receipts=ble_receipts,
            unknown_external_receiver_rows=unknown_receivers,
            corrected_receiver_markers=corrected_receivers,
            **stats,
        )


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("archive", type=Path)
    cli.add_argument("--sha256")
    cli.add_argument("--private", type=Path)
    cli.add_argument("--previous", type=Path)
    args = cli.parse_args()
    try:
        result = analyze(args.archive, args.private, args.sha256, args.previous)
    except (
        OSError,
        ValueError,
        TypeError,
        KeyError,
        AttributeError,
        RuntimeError,
        OverflowError,
        IndexError,
        zipfile.BadZipFile,
    ):
        raise SystemExit(
            "Archive, comparison or destination failed verification. No cursor advanced."
        ) from None
    print(json.dumps(result, indent=2, sort_keys=True))
    if result["parity_failures"]:
        raise SystemExit(2)
