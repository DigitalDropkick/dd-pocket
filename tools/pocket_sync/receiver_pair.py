"""Compare two private run ZIPs offline. Produce only aggregate, receiver-separated metrics."""

import argparse
import json
import re
import zipfile
from collections import Counter, defaultdict
from contextlib import ExitStack
from statistics import median

from reanalyze import bounded_lines, checked_archive, digest, records
from run_evidence import ALL, BLE, WIFI
from survey_compare import FRESH, delivery_screen, stats


def union(windows):
    out = []
    for left, right in sorted(windows):
        if (
            type(left) is not int
            or type(right) is not int
            or not 0 < left <= right < 2**63
        ):
            raise ValueError("Invalid recorder interval")
        if left == right:
            continue
        if out and out[-1][1] >= left:
            out[-1] = (out[-1][0], max(out[-1][1], right))
        else:
            out.append((left, right))
    return out


def overlap(first, second):
    a, b = map(union, (first, second))
    out = []
    i = j = 0
    while i < len(a) and j < len(b):
        lo, hi = max(a[i][0], b[j][0]), min(a[i][1], b[j][1])
        if lo < hi:
            out.append((lo, hi))
        if a[i][1] <= b[j][1]:
            i += 1
        else:
            j += 1
    return out


def _pair_bins(a, b):
    # One vote per exact broadcast interface after the median of its matched ten-second bins.
    delta = defaultdict(list)
    for key in a.keys() & b.keys():
        delta[key[0]].append(median(b[key]) - median(a[key]))
    return {
        "common_signal_bins": sum(map(len, delta.values())),
        "common_interfaces": len(delta),
        "interfaces_with_three_bins": sum(len(v) >= 3 for v in delta.values()),
        "median_b_minus_a_db": median(
            [median(v) for v in delta.values() if len(v) >= 3]
        )
        if any(len(v) >= 3 for v in delta.values())
        else None,
    }


class Receiver:
    def __init__(self, archive, offset=0):
        self.offset = offset
        self.archive = archive
        self.checks, manifest, self.cursor = checked_archive(archive)
        if self.cursor.mode != "run":
            raise ValueError("Select two saved run exports")
        self.install = self.cursor.inst
        self.warnings = len(manifest["run"]["limitations"])
        self.sessions = {BLE: {}, WIFI: {}}
        self.opened = defaultdict(list)
        self.excluded = defaultdict(Counter)
        with archive.open("context/field_run.jsonl") as stream:
            for line in bounded_lines(stream):
                header = json.loads(line)
                label = header["sources"]
                for src in self.sessions:
                    if label not in (
                        src,
                        "BLE + Android Wi-Fi",
                    ) or self.cursor.run.source not in (src, ALL):
                        continue
                    interval = (header["started"], header["ended"])
                    union([interval])
                    self.sessions[src][header["id"]] = interval
                    self.opened[src].append(tuple(t - offset for t in interval))

    def read(self, common):
        samples = {src: [[] for _ in windows] for src, windows in common.items()}
        bins = {src: defaultdict(list) for src in common}
        interfaces = defaultdict(set)
        screen = Counter()
        for row in records(self.archive, self.checks, self.cursor):
            src = row["source"]
            if row["kind"] != "observation" or src not in common:
                continue
            raw = row["measurement"]["retained_original"]
            exclude = self.excluded[src]
            if raw.get("class") != FRESH[src]:
                exclude[
                    "cached" if raw.get("class") == "platform_cache" else "other_class"
                ] += 1
                continue
            when = raw.get("at")
            session = self.sessions[src].get(row["original_session_id"])
            if (
                type(when) is not int
                or when != row["journal_time_ms"]
                or not session
                or not session[0] <= when < session[1]
            ):
                exclude["outside_header_or_time_conflict"] += 1
                continue
            if (
                type(raw.get("wall_change_ms")) is int
                and abs(raw["wall_change_ms"]) >= 2000
            ):
                exclude["wall_clock_jump"] += 1
                continue
            # Validate original times first. Apply the measured clock difference
            # only to a comparison copy, never to the archive or the journal.
            when -= self.offset
            index = next(
                (i for i, (lo, hi) in enumerate(common[src]) if lo <= when < hi), None
            )
            if index is None:
                exclude["outside_overlap"] += 1
                continue
            rssi = raw.get("rssi")
            valid = type(rssi) is int and -127 <= rssi < 0
            samples[src][index].append((when, rssi if valid else None))
            if src == BLE:
                screen[delivery_screen(raw, row["journal_time_ms"])] += 1
            address = raw.get("addr")
            frequency = raw.get("mhz") if src == WIFI else 0
            if (
                not isinstance(address, str)
                or not re.fullmatch(r"(?i)(?:[0-9a-f]{2}:){5}[0-9a-f]{2}", address)
                or src == WIFI
                and (type(frequency) is not int or frequency <= 0)
            ):
                continue
            key = (address.upper(), frequency)
            interfaces[src].add(key)
            if valid:
                bins[src][key, index, (when - common[src][index][0]) // 10000].append(
                    rssi
                )
        metrics = {}
        for src, windows in common.items():
            pieces = [
                stats(data, *bounds) for data, bounds in zip(samples[src], windows)
            ]
            metrics[src] = {
                "fresh": sum(v["n"] for v in pieces),
                "occupied_seconds": sum(v["occupied_seconds"] for v in pieces),
                "worst_gap_ms": max((v["worst"] for v in pieces), default=None),
                "interfaces": len(interfaces[src]),
                "excluded": dict(self.excluded[src]),
            }
            if src == BLE:
                metrics[src]["delivery_screen"] = dict(screen)
        return metrics, bins


def compare(first, second, *, b_minus_a_ms=None):
    if b_minus_a_ms is not None and (
        type(b_minus_a_ms) is not int or abs(b_minus_a_ms) > 60000
    ):
        raise ValueError("Check phone clocks before comparing")
    a, b = Receiver(first), Receiver(second, b_minus_a_ms or 0)
    if a.install == b.install:
        raise ValueError("Two independent receiver installations required")
    common = {src: overlap(a.opened[src], b.opened[src]) for src in (BLE, WIFI)}
    one, x = a.read(common)
    two, y = b.read(common)
    report = {}
    for src, intervals in common.items():
        duration = sum(hi - lo for lo, hi in intervals)
        report[src] = {
            "common_ms": duration,
            "separate_intervals": len(intervals),
            "a_only_ms": sum(hi - lo for lo, hi in union(a.opened[src])) - duration,
            "b_only_ms": sum(hi - lo for lo, hi in union(b.opened[src])) - duration,
            "a": one[src],
            "b": two[src],
            "paired": _pair_bins(x[src], y[src]) if duration else None,
        }
    return {
        "version": "receiver-pair/1",
        "source": report,
        "b_clock_minus_a_ms": b_minus_a_ms,
        "run_limitations": [a.warnings, b.warnings],
        "interpretation": "Header overlap uses phone wall clocks. Verify clock alignment independently. "
        "Gaps can include listener pauses. A broadcast address can rotate. "
        "Wi-Fi compares the same BSSID and frequency. Values include receiver and antenna bias. "
        "No distance, movement or physical identity is established.",
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "inputs",
        nargs=4,
        metavar="INPUT",
        help="First private run ZIP, SHA-256, second private run ZIP, SHA-256",
    )
    parser.add_argument(
        "--b-clock-minus-a-ms",
        type=int,
        help="Independently measured second clock minus first in milliseconds. Default leaves clocks unchanged.",
    )
    args = parser.parse_args()
    with ExitStack() as stack:
        sources = []
        for path, expected in zip(args.inputs[::2], args.inputs[1::2]):
            source = stack.enter_context(open(path, "rb"))
            if digest(source) != expected:
                raise ValueError("Run ZIP SHA-256 mismatch")
            source.seek(0)
            sources.append(stack.enter_context(zipfile.ZipFile(source)))
        print(
            json.dumps(
                compare(*sources, b_minus_a_ms=args.b_clock_minus_a_ms), indent=2
            )
        )


if __name__ == "__main__":
    main()
