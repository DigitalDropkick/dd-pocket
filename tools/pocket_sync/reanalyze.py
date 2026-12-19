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


def digest(stream):
    h = hashlib.sha256()
    for chunk in iter(lambda: stream.read(1024 * 1024), b""):
        h.update(chunk)
    return h.hexdigest()


def verify_members(z):
    names = z.namelist()
    if len(names) != len(set(names)) or not {"SHA256SUMS", "manifest.json"} <= set(names):
        raise ValueError("Missing or duplicate members")
    checks = {}
    if max(z.getinfo(n).file_size for n in ("SHA256SUMS", "manifest.json")) > MAX_LINE:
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
                    raise ValueError("Member checksum mismatch")
    return checks


class Continuity:
    """Full streams explain skipped cursors with append-only removal records."""

    def __init__(self, manifest):
        self.manifest = manifest
        self.inst = manifest["installation_id"]
        self.mode = manifest["mode"]
        self.last = self.lower = manifest["after_cursor"]
        self.high = manifest["through_cursor"]
        if (
            manifest.get("schema") != "dd-pocket-analysis-v1"
            or self.mode not in ("complete", "incremental", "period", "diagnostic")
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
        self.gaps = set()
        self.removed = set()
        self.window = None
        if self.mode == "period":
            span = manifest["window"]
            self.window = span["start_ms"], span["end_exclusive_ms"]
            if not 0 <= self.window[0] < self.window[1]:
                raise ValueError("Invalid time window")

    def add(self, r):
        seq = r["cursor"]
        if (
            type(seq) is not int
            or not self.last < seq <= self.high
            or r["record_id"] != f"{self.inst}/{seq}"
        ):
            raise ValueError("Invalid order, installation or cursor")
        if self.window:
            if not self.window[0] <= r["journal_time_ms"] < self.window[1]:
                raise ValueError("Reading outside half-open period")
        else:
            if seq - self.last > 1:
                if seq - self.last - 1 + len(self.gaps) > 1_000_000:
                    raise ValueError("Excessive cursor gap")
                self.gaps.update(range(self.last + 1, seq))
            if r.get("kind") == "removed":
                target = r["removed_record_id"]
                k = int(target.rsplit("/", 1)[-1])
                if (
                    target != f"{self.inst}/{k}"
                    or not 0 < k < seq
                    or k in self.removed
                    or k > self.lower
                    and k not in self.gaps
                ):
                    raise ValueError("Invalid deletion reference")
                self.removed.add(k)
                self.gaps.discard(k)
        self.last = seq
        self.count += 1

    def finish(self):
        m = self.manifest
        if self.mode == "diagnostic":
            if self.count or m["records_exported"]:
                raise ValueError("Unexpected diagnostic records")
            return
        if self.gaps or not self.window and self.last != self.high:
            raise ValueError("Unexplained cursor gap")
        if any(
            v != self.count
            for v in (
                m["records_exported"],
                m["indexed_in_range"],
                m["entries"]["records.jsonl"],
            )
        ):
            raise ValueError("Record counts disagree")


def records(z, checks, continuity):
    if "records.jsonl" not in checks:
        if continuity.mode != "diagnostic":
            raise ValueError("Journal missing")
        continuity.finish()
        return
    h = hashlib.sha256()
    with z.open("records.jsonl") as f:
        while True:
            line = f.readline(MAX_LINE + 1)
            if not line:
                break
            if len(line) > MAX_LINE:
                raise ValueError("Oversize journal record")
            h.update(line)
            r = json.loads(line)
            continuity.add(r)
            yield r
    if h.hexdigest() != checks["records.jsonl"]:
        raise ValueError("Journal checksum mismatch")
    continuity.finish()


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


def analyze(path, private=None, expected=None, previous=None):
    stats = {k: Counter() for k in ("levels", "states", "rules", "changes", "added", "removed")}
    with ExitStack() as stack:
        stream = stack.enter_context(Path(path).open("rb"))
        if expected and digest(stream) != expected:
            raise ValueError("Archive hash mismatch")
        z = stack.enter_context(zipfile.ZipFile(stream))
        checks = verify_members(z)
        m = json.loads(z.read("manifest.json"))
        c = Continuity(m)
        permitted = bool(m["privacy_mask"] & 16)
        if not permitted and (private or previous):
            raise ValueError("Private originals required")
        out = (
            stack.enter_context(
                tempfile.NamedTemporaryFile(dir=Path(private).parent, mode="w", encoding="utf-8")
            )
            if private
            else None
        )
        prior = stack.enter_context(Path(previous).open(encoding="utf-8")) if previous else None
        matches = failures = 0
        for r in records(z, checks, c):
            ms = r.get("measurement") or {}
            orig = ms.get("retained_original") if permitted else None
            if not permitted and ("interpretation" in r or "retained_original" in ms):
                raise ValueError("Unexpected derived or original fields")
            category = (orig or ms).get("class") or r.get("event_type")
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
            old = embedded
            if prior:
                row = json.loads(prior.readline(MAX_LINE))
                if (
                    row.get("record_id") != r["record_id"]
                    or row.get("journal_sha256") != checks["records.jsonl"]
                ):
                    raise ValueError("Comparison is for a different observation")
                old = row["interpretation"]
            reason = change(old, facts)
            stats["changes"][reason] += 1
            old_hits = {x[0] for x in (old or {}).get("facts", []) if x and x[0] in radio_id.RULES}
            stats["added"].update(sorted(hits - old_hits))
            stats["removed"].update(sorted(old_hits - hits))
            if out:
                item = {
                    k: r.get(k)
                    for k in (
                        "record_id",
                        "cursor",
                        "source",
                        "original_session_id",
                        "journal_time_ms",
                    )
                }
                item.update(
                    interpretation=facts,
                    receiver=(orig or {}).get("receiver_node") or "handset",
                    journal_sha256=checks["records.jsonl"],
                    change=reason,
                    reasons=radio_id.present(facts)["why"],
                )
                out.write(json.dumps(item, ensure_ascii=False, separators=(",", ":")) + "\n")
        if prior and prior.read(1):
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
        zipfile.BadZipFile,
    ):
        raise SystemExit(
            "Archive, comparison or destination failed verification. No cursor advanced."
        ) from None
    print(json.dumps(result, indent=2, sort_keys=True))
    if result["parity_failures"]:
        raise SystemExit(2)
