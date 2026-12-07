"""Extract inventory evidence from an owner export in place. Never extract payloads or coordinates."""

import argparse
import datetime as dt
import hashlib
import json
import math
import re
import sys
import zipfile
from collections import Counter
from pathlib import Path

ROLES = {
    "Android Wi-Fi": "wifi",
    "Native Wi-Fi": "wifi",
    "Bluetooth LE": "ble",
    "Bluetooth Classic": "classic",
    "Phone Bluetooth": "phone_event",
    "LoRa": "lora",
}


def extract(path, session_dir=None):
    data = dict(
        schema="dd-pocket-inventory-evidence-v1",
        export=Path(path).name,
        assets=[],
        identities=[],
        observations=[],
        row_counts={},
        dates={},
        checked_members={},
    )
    with zipfile.ZipFile(path) as z:
        members = z.namelist()
        if len(members) != len(set(members)):
            raise ValueError("Duplicate archive members")
        checks = {}
        for line in z.read("SHA256SUMS").decode().splitlines():
            digest, name = line.split(None, 1)
            if name in checks or not re.fullmatch("[a-f0-9]{64}", digest):
                raise ValueError("Invalid manifest")
            checks[name] = digest
        grouped, sources, dates = {}, Counter(), Counter()
        seen = set() if session_dir else None

        def add(obj):
            row = obj.get("row", {})
            if isinstance(row, str):
                row = json.loads(row)
            source = obj["src"]
            key = obj.get("k") or row.get("key")
            if seen is not None and key:
                if (source, key) in seen:
                    return False
                seen.add((source, key))
            sources[source] += 1
            day = (
                dt.datetime.fromtimestamp(obj["t"] / 1000, dt.timezone.utc)
                .date()
                .isoformat()
            )
            dates[day] += 1
            role = ROLES.get(source)
            addr = (obj.get("radio_addr") or row.get("addr") or "").upper()
            if not role or not addr:
                return True
            category = obj.get("category") or row.get("class") or "unspecified"
            group = (role, addr, source, day, category)
            g = grouped.setdefault(
                group,
                dict(
                    role=role,
                    address=addr,
                    source=source,
                    day=day,
                    category=category,
                    first=obj["t"],
                    last=obj["t"],
                    rows=0,
                    samples=0,
                    names=[],
                ),
            )
            g["rows"] += 1
            g["samples"] += int(row.get("samples", 1))
            g["first"] = min(g["first"], obj["t"])
            g["last"] = max(g["last"], obj["t"])
            signal = row.get("rssi")
            if type(signal) in (int, float) and math.isfinite(signal):
                # Each recorded row contributes its reported RSSI once. A dwell average
                # or imported summary cannot be expanded into individual measurements.
                bounds = (-127, 126) if role in ("ble", "classic") else (-160, 0)
                if bounds[0] <= signal <= bounds[1]:
                    g["rssi_rows"] = g.get("rssi_rows", 0) + 1
                    g["rssi_sum_dbm"] = g.get("rssi_sum_dbm", 0) + signal
                    g["rssi_min_dbm"] = min(g.get("rssi_min_dbm", signal), signal)
                    g["rssi_max_dbm"] = max(g.get("rssi_max_dbm", signal), signal)
            label = row.get("name", "")
            if label and label not in g["names"] and len(g["names"]) < 8:
                g["names"].append(label)
            return True

        for name in (
            "android/asset.jsonl",
            "android/asset_identity.jsonl",
            "android/observation.jsonl",
        ):
            if name not in members:
                if name.endswith("observation.jsonl"):
                    raise ValueError("Missing observation journal")
                continue
            sha = hashlib.sha256()
            with z.open(name) as stream:
                for line in stream:
                    sha.update(line)
                    obj = json.loads(line)
                    if name.endswith("/asset.jsonl"):
                        data["assets"].append({k: obj[k] for k in ("id", "name")})
                    elif name.endswith("asset_identity.jsonl"):
                        item = {
                            k: obj[k]
                            for k in (
                                "asset_id",
                                "addr",
                                "protocol",
                                "confidence",
                                "hostname",
                            )
                        }
                        proof = obj.get("evidence", {})
                        if isinstance(proof, str):
                            proof = json.loads(proof)
                        item["evidence"] = {
                            k: proof[k]
                            for k in (
                                "medium",
                                "label",
                                "confirmed_at",
                                "recorded_ip",
                                "network",
                                "source_registry",
                            )
                            if k in proof
                        }
                        data["identities"].append(item)
                    else:
                        add(obj)
            if sha.hexdigest() != checks.get(name):
                raise ValueError("Inventory source checksum mismatch: " + name)
            data["checked_members"][name] = sha.hexdigest()
        data["primary_rows"] = sum(sources.values())
        if session_dir:
            receipts = []
            for candidate in sorted(
                Path(session_dir).expanduser().glob("dd-pocket-android-*.zip")
            ):
                with zipfile.ZipFile(candidate) as survey:
                    if len(survey.namelist()) != len(set(survey.namelist())):
                        raise ValueError("Duplicate session archive members")
                    if (
                        survey.namelist().count("survey.jsonl") != 1
                        or survey.namelist().count("SHA256SUMS") != 1
                    ):
                        raise ValueError("Invalid session archive members")
                    expected = [
                        line.split(None, 1)[0]
                        for line in survey.read("SHA256SUMS").decode().splitlines()
                        if line.split(None, 1)[-1] == "survey.jsonl"
                    ]
                    sha = hashlib.sha256()
                    added = overlap = 0
                    for line in survey.open("survey.jsonl"):
                        sha.update(line)
                        obj = json.loads(line)
                        if obj.get("kind") != "observation":
                            continue
                        row = obj["record"]
                        if not row.get("key") or not isinstance(row.get("at"), int):
                            raise ValueError(
                                "Session record has no durable source key or timestamp"
                            )
                        if add(
                            dict(row=row, k=row["key"], src=row["src"], t=row["at"])
                        ):
                            added += 1
                        else:
                            overlap += 1
                    if expected != [sha.hexdigest()]:
                        raise ValueError("Session export checksum mismatch")
                    receipts.append(
                        dict(
                            archive=candidate.name,
                            sha256=sha.hexdigest(),
                            additional_rows=added,
                            overlap_rows=overlap,
                        )
                    )
            data["session_receipts"] = receipts
        data.update(
            observations=list(grouped.values()),
            row_counts=dict(sources),
            dates=dict(dates),
        )
    return data


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("archive")
    parser.add_argument(
        "--session-dir",
        help="Include checksummed Android survey bundles, deduplicated by source and original key",
    )
    args = parser.parse_args()
    json.dump(
        extract(Path(args.archive).expanduser(), args.session_dir),
        sys.stdout,
        ensure_ascii=True,
    )
