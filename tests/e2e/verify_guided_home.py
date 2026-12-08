"""Read-only independent check of a private guided Home ZIP. Output aggregate counts only."""

from collections import Counter
from hashlib import file_digest
import json
from pathlib import Path
import re
from statistics import median
import sys
from zipfile import ZipFile

from verify_analysis import require

SOURCES = {
    "Bluetooth LE": ("ble", "advertisement"),
    "Android Wi-Fi": ("wifi", "platform_update"),
    "Bluetooth Classic": ("classic", "classic_response"),
}
STAGES = (
    "Home-Baseline",
    "iPhone-Hotspot-Off",
    "iPhone-BT-Off",
    "iPad-BT-Off",
    "Beats-On",
    "Everything-Restored",
)
DURATIONS = (600, 300, 300, 300, 300, 600)
MEMBERS = {"manifest.json", "analysis.json", "stage-evidence.jsonl"}


def verify(path):
    with ZipFile(path) as archive:
        names = archive.namelist()
        require(
            len(names) == len(set(names)) and set(names) == MEMBERS | {"SHA256SUMS"},
            "Missing, duplicate or unexpected ZIP member",
        )
        checks = {}
        for line in archive.read("SHA256SUMS").decode().splitlines():
            digest, member = line.split("  ", 1)
            require(
                re.fullmatch(r"[0-9a-f]{64}", digest) and member not in checks,
                "Invalid or duplicate checksum",
            )
            checks[member] = digest
        require(set(checks) == MEMBERS, "Incomplete SHA256SUMS coverage")
        for member, expected in checks.items():
            with archive.open(member) as data:
                require(
                    file_digest(data, "sha256").hexdigest() == expected,
                    "Private member checksum mismatch",
                )

        manifest = json.loads(archive.read("manifest.json"))
        report = json.loads(archive.read("analysis.json"))
        trial = report["trial"]
        views = report["stages"]
        require(
            manifest.get("schema") == "dd-pocket-home-test-export-v1"
            and report.get("schema") == "dd-pocket-guided-home-report-v1",
            "Unexpected export version",
        )
        require(
            manifest["trial_id"] == trial["id"] and trial["id"],
            "Trial identifier mismatch",
        )
        require(
            tuple(stage["name"] for stage in views) == STAGES, "Invalid stage sequence"
        )
        windows = [[] for _ in STAGES]
        confirmed = Counter()
        owners = set()
        for segment in trial["segments"]:
            n, start = segment["stage"], segment["start_ms"]
            require(
                type(n) is int
                and 0 <= n < len(STAGES)
                and segment.get("confirmed") is True,
                "Missing or invalid stage confirmation",
            )
            owner = segment["owner"]
            require(owner and owner not in owners, "Repeated segment owner")
            owners.add(owner)
            length = segment.get("active_ms", segment["planned_ms"])
            require(
                0 <= length <= segment["planned_ms"] <= DURATIONS[n] * 1000,
                "Invalid measurement duration",
            )
            if "end_ms" in segment and not segment.get("repeat_required"):
                confirmed[n] += length
            windows[n].append((start, start + length))
        for n, view in enumerate(views):
            require(
                view["has_measurement_window"] == bool(windows[n]),
                "Missing stage window",
            )
            require(
                view["completed"] == (n < trial["stage"]), "Stage completion mismatch"
            )
            if view["completed"]:
                require(
                    confirmed[n] == DURATIONS[n] * 1000,
                    "Completed stage has insufficient confirmed time",
                )
        session_stages = {}
        for n, view in enumerate(views):
            for recorder in view["recorders"]:
                sid = recorder["session"]
                require(
                    sid and sid not in session_stages,
                    "Receiver session is assigned twice",
                )
                session_stages[sid] = n

        observations = events = 0
        measurements = Counter()
        radio_keys = [set() for _ in STAGES]
        levels = {}
        fixes, local_events = Counter(), Counter()
        with archive.open("stage-evidence.jsonl") as lines:
            for line in lines:
                item = json.loads(line)
                n = item["stage"]
                require(
                    item["session"] in session_stages
                    and session_stages[item["session"]] == n,
                    "Raw evidence has an unknown or mismatched session",
                )
                stamp = item["journal_ms"]
                table = item["table_or_event"]
                row = item["row"]
                if table == "observation":
                    observations += 1
                else:
                    events += 1
                # Individual source-session/segment bindings are not exported for a
                # resumed stage. Its raw and manifest counts remain verifiable.
                if len(windows[n]) != 1:
                    continue
                start, end = windows[n][0]
                if not start <= stamp < end:
                    continue
                if table != "observation":
                    fixes[n] += table == "fix"
                    continue
                src = row["src"]
                if src == "Phone Bluetooth":
                    local_events[n] += 1
                    continue
                if src not in SOURCES or row["class"] != SOURCES[src][1]:
                    continue
                require(
                    row["at"] == stamp, "Measurement and indexed timestamps disagree"
                )
                measurements[n, src] += 1
                radio_keys[n].add((SOURCES[src][0], row["addr"].upper()))
                signal = row.get("rssi")
                low, high = (-160, 0) if src == "Android Wi-Fi" else (-127, 126)
                if type(signal) in (int, float) and low <= signal <= high:
                    levels.setdefault((n, src), []).append(signal)
        require(
            observations == manifest["observation_rows"]
            and events == manifest["session_events"],
            "Raw journal and manifest totals disagree",
        )
        for n, view in enumerate(views):
            if len(windows[n]) != 1:
                continue
            require(
                view["gps_fixes"] == fixes[n]
                and view["phone_local_events"] == local_events[n],
                "GPS or local Bluetooth totals disagree",
            )
            expected_keys = {(s["role"], s["address"]) for s in view["identities"]}
            require(
                expected_keys == radio_keys[n]
                and len(expected_keys) == view["unique_radio_identities"],
                "Displayed identity set disagrees with raw measurements",
            )
            require(
                view["unique_exact_addresses"]
                == len({addr for _, addr in radio_keys[n]}),
                "Distinct address totals disagree",
            )
            require(
                {g["source"] for g in view["sources"]} == set(SOURCES),
                "Missing source coverage",
            )
            if n == 0 or len(windows[n - 1]) == 1:
                previous = radio_keys[n - 1] if n else set()
                appeared = radio_keys[n] - previous
                missing = previous - radio_keys[n]
                for field, change in (
                    ("appeared_since_previous", appeared),
                    ("not_reobserved", missing),
                ):
                    require(
                        set(view[field]) == {p + "|" + a for p, a in change},
                        "Before/after address sets disagree with the journal",
                    )
                if all(len(w) == 1 for w in windows[:n]):
                    earlier = set().union(*radio_keys[:n])
                    require(
                        set(view["returned"])
                        == {p + "|" + a for p, a in appeared & earlier},
                        "Returned identities disagree with the journal",
                    )
                    require(
                        set(view["first_in_test"])
                        == {p + "|" + a for p, a in radio_keys[n] - earlier},
                        "First-in-test identities disagree with the journal",
                    )
            for group in view["sources"]:
                src = group["source"]
                require(
                    group["observations"] == measurements[n, src],
                    "Source count disagrees with raw journal",
                )
                signal = levels.get((n, src), [])
                stats = group["statistics"] or {}
                expected_range = (
                    (min(signal), median(signal), max(signal))
                    if signal
                    else (None, None, None)
                )
                require(
                    tuple(stats.get(k) for k in ("min_dbm", "median_dbm", "max_dbm"))
                    == expected_range,
                    "Source signal statistics disagree with raw measurements",
                )
        return {
            "state": trial["state"],
            "completed_stages": trial["stage"],
            "raw_observations": observations,
            "receiver_events": events,
            "single_window_stages_reconciled": sum(len(w) == 1 for w in windows),
            "resumed_stages_checked_for_manifest_only": sum(
                len(w) > 1 for w in windows
            ),
        }


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit(
            "Usage: python3 tests/e2e/verify_guided_home.py PRIVATE_TEST.zip"
        )
    print(json.dumps(verify(Path(sys.argv[1])), indent=2))
