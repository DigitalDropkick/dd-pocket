"""Verify a local Analysis Export without extracting or printing its private records."""
from collections import Counter
import hashlib
import json
from pathlib import Path
import re
import sys
import zipfile


def require(condition, message):
    if not condition:
        raise ValueError(message)


def nonnegative(value):
    return type(value) is int and value >= 0


def verify(source):
    with zipfile.ZipFile(source) as archive:
        names = archive.namelist()
        require(len(names) == len(set(names)), "Duplicate ZIP path")
        sums = {}
        for line in archive.read("SHA256SUMS").decode().splitlines():
            digest, name = line.split("  ", 1)
            require(re.fullmatch("[0-9a-f]{64}", digest) and name not in sums, "Invalid checksum list")
            sums[name] = digest
        require(set(sums) == set(names) - {"SHA256SUMS"}, "Checksum coverage mismatch")
        for member, expected in sums.items():
            with archive.open(member) as data:
                require(hashlib.file_digest(data, "sha256").hexdigest() == expected, "Member checksum mismatch")
        manifest = json.loads(archive.read("manifest.json"))
        require(manifest["schema"] == "dd-pocket-analysis-v1", "Unknown export schema")
        require(manifest["mode"] in ("complete", "incremental", "diagnostic", "period", "run"), "Unknown export mode")
        require(set(manifest["entries"]) == set(sums) - {"manifest.json"}, "Incomplete entry inventory")
        for member, count in manifest["entries"].items():
            require(nonnegative(count), "Invalid entry count")
            if member.endswith(".jsonl"):
                with archive.open(member) as lines:
                    rows = 0
                    for line in lines:
                        require(isinstance(json.loads(line), dict), "Member contains a non-record line")
                        rows += 1
                    require(rows == count, "Member row count mismatch")
        context_path = "context/operator-context.json"
        if context_path in names or "operator_context_entries" in manifest:
            mask = manifest.get("privacy_mask")
            require(type(mask) is int and mask & 15 == 15, "Export contains unselected private context")
            require(context_path in names and "operator_context_entries" in manifest,
                    "Missing context evidence or manifest count")
            context = json.loads(archive.read(context_path))
            require(isinstance(context, dict) and context.get("schema") == "dd-pocket-operator-context-v1" and
                    isinstance(context.get("entries"), list), "Invalid operator context document")
            entries = context["entries"]
            require(nonnegative(manifest["operator_context_entries"]) and
                    len(entries) == manifest["operator_context_entries"], "Context count mismatch")
            require(all(isinstance(row, dict) and isinstance(row.get("id"), str) for row in entries)
                    and len({row["id"] for row in entries}) == len(entries), "Invalid context entry IDs")
            require(manifest["mode"] != "diagnostic", "Diagnostics expose private context")
        lower, upper = manifest["after_cursor"], manifest["through_cursor"]
        require(nonnegative(lower) and nonnegative(upper) and lower <= upper, "Invalid cursor range")
        total, indexed = manifest["records_exported"], manifest["indexed_in_range"]
        require(nonnegative(total) and nonnegative(indexed), "Invalid stream totals")
        period = manifest["mode"] == "period"
        run = manifest.get("run") if manifest["mode"] == "run" else None
        if manifest["mode"] == "run":
            require(run and run["version"]=="run/1" and run["sessions"] and manifest["privacy_mask"] in (23,119), "Invalid run")
        refs = Counter()
        if period:
            window = manifest["window"]
            start, end, hours = window["start_ms"], window["end_exclusive_ms"], window["hours"]
            require(nonnegative(start) and nonnegative(end) and type(hours) is int and hours in (6, 12, 24, 72, 168)
                    and end - start == hours * 3600000, "Invalid collection-time window")
            require("identities.jsonl" in names and "reports-index.jsonl" in names, "Missing period evidence")
        previous, read = lower, 0
        sources = Counter()
        if manifest["mode"] == "diagnostic":
            require("records.jsonl" not in names, "Diagnostics contain a measurement stream")
        else:
            install = manifest["installation_id"]
            with archive.open("records.jsonl") as rows:
                for line in rows:
                    row = json.loads(line)
                    cursor = row["cursor"]
                    require(nonnegative(cursor) and previous < cursor <= upper, "Invalid stream order")
                    require(row["record_id"] == f"{install}/{cursor}", "Record ID disagrees with cursor")
                    if run:
                        require(row["kind"] != "removed" and row["original_session_id"] in run["sessions"]
                                and isinstance(row["measurement"].get("retained_original"),dict), "Unrelated run entry")
                        if row["kind"] == "observation":
                            require(run["source"] in ("All sources",row["source"]), "Wrong source")
                    if period:
                        stamp = row.get("journal_time_ms")
                        require(type(stamp) is int and start <= stamp < end, "Record outside export window")
                        if "identity_ref" in row:
                            require(re.fullmatch("[a-f0-9]{64}", row["identity_ref"]), "Invalid identity alias")
                            refs[row["identity_ref"]] += 1
                    if row["kind"] == "removed":
                        old = re.fullmatch(re.escape(install) + "/([1-9][0-9]*)", row["removed_record_id"])
                        require(old and int(old[1]) < cursor, "Invalid removal reference")
                    else:
                        require(row["kind"] in ("observation", "receiver_event"), "Unknown journal kind")
                        sources[row["source"]] += 1
                    previous = cursor
                    read += 1
            require((period or run or previous == upper) and read == indexed, "Indexed range count mismatch")
        if period:
            statuses, identities = Counter(), {}
            with archive.open("identities.jsonl") as lines:
                for line in lines:
                    row = json.loads(line)
                    key = row["identity_ref"]
                    require(key not in identities and key in refs, "Unexpected or duplicate identity")
                    require(start <= row["first_ms"] <= row["last_ms"] < end, "Identity outside export window")
                    require(nonnegative(row["journal_rows"]) and nonnegative(row["measured_rows"])
                            and row["measured_rows"] <= row["journal_rows"], "Invalid identity totals")
                    identities[key] = row["journal_rows"]
                    statuses[row["review_status"]] += 1
            require(identities == dict(refs) and dict(statuses) == manifest["identity_counts"], "Identity totals mismatch")
        require(read == total, "Exported record count mismatch")
        require(dict(sources) == manifest["records_by_source"], "Per-source totals mismatch")
        return manifest


if __name__ == "__main__":
    try:
        doc = verify(Path(sys.argv[1]))
    except (ValueError, KeyError, TypeError, IndexError, OSError, zipfile.BadZipFile) as error:
        raise SystemExit(f"Verification failed ({type(error).__name__}). Check the archive and manifest.") from error
    print(f"Verified {doc['mode']} archive, {doc['records_exported']} records through cursor {doc['through_cursor']}.")
