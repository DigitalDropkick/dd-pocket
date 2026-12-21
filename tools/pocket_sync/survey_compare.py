"""Produce a self-contained private comparison of exact interfaces from a read-only history."""

import argparse
import hashlib
import json
import math
import os
import sqlite3
import statistics
import zlib
from collections import Counter, defaultdict
from contextlib import closing
from datetime import datetime
from itertools import pairwise
from pathlib import Path
from zoneinfo import ZoneInfo

from history_pull import sealed_dwell
from history_store import original, unpack
from sweep_repeat import instrument

ET = ZoneInfo("America/New_York")
BLE, WIFI, NATIVE, CLASSIC = (
    "Bluetooth LE",
    "Android Wi-Fi",
    "Native Wi-Fi",
    "Bluetooth Classic",
)
FRESH = {
    BLE: "advertisement",
    WIFI: "platform_update",
    NATIVE: "beacon",
    CLASSIC: "classic_response",
}
ROLES = {
    "verified equipment association": "Verified",
    "probable equipment association": "Probable",
    "operator familiarity": "Familiar",
    "disputed equipment assignment": "Disputed",
}
SOURCES = {BLE: "ble", WIFI: "wifi", NATIVE: "wifi", CLASSIC: "classic"}


def stats(readings, lo, hi):
    """RSSI uses measurements only. Report edge gaps only for a known interval."""
    levels = [v for _, v in readings if type(v) in (float, int) and -127 <= v <= 0]
    times = sorted(t for t, _ in readings)
    out = {
        "n": len(times),
        "median": statistics.median(levels) if levels else None,
        "signal_n": len(levels),
        "bins": len({t // 10000 for t in times}),
    }
    if lo is None or hi is None or hi <= lo:
        return out
    if any(t < lo or t >= hi for t in times):
        raise ValueError("Measurement outside comparison interval")
    gaps = sorted(b - a for a, b in pairwise([lo, *times, hi]))
    seconds = len({(t - lo) // 1000 for t in times})
    return dict(
        out,
        occupied_seconds=seconds,
        seconds_per_min=round(60 * seconds / math.ceil((hi - lo) / 1000), 2),
        gap50=statistics.median(gaps),
        gap95=gaps[math.ceil(0.95 * len(gaps)) - 1],
        worst=gaps[-1],
        duration=hi - lo,
    )


def table(db, name):
    return bool(
        db.execute(
            "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?", (name,)
        ).fetchone()
    )


def measured(folder, db):
    """Unverified metadata cannot supply a listening denominator."""
    timing = {}
    for inst, cap, name, digest, size in db.execute(
        "SELECT * FROM native_file WHERE name GLOB '[0-9][0-9][0-9][0-9].dwell.json'"
    ):
        if (
            len(digest) != 64
            or any(c not in "0123456789abcdef" for c in digest)
            or not 0 < size <= 4096
        ):
            continue
        target = folder / "native" / digest
        if (
            target.parent.is_symlink()
            or target.is_symlink()
            or not target.is_file()
            or target.stat().st_size != size
        ):
            continue
        data = target.read_bytes()
        if hashlib.sha256(data).hexdigest() != digest:
            raise ValueError("Dwell digest mismatch")
        if sealed_dwell(name, data):
            row = json.loads(data)
            key = (inst, cap, row["frequency_mhz"])
            if key in timing:
                raise ValueError("Ambiguous timing receipt")
            timing[key] = row
    return timing


def owners(db):
    scope = defaultdict(set)
    channels = defaultdict(set)
    for inst, key, payload in db.execute(
        "SELECT installation,ident,body FROM context "
        "WHERE ident GLOB 'coverage-owner/*' AND kind='receipt'"
    ):
        parts = key.split("/", 2)
        if len(parts) != 3 or not parts[1] or not parts[2]:
            continue
        src = json.loads(json.loads(payload)["row"]).get("source")
        if src not in FRESH and src not in (
            "USB receiving radio",
            "LoRa",
            "Handset location provider",
        ):
            continue
        scope[inst, parts[2]].add(parts[1])
        channels[inst, parts[1]].add(src)
    return {
        k: sorted(channels[k[0], next(iter(v))])
        for k, v in scope.items()
        if len(v) == 1
    }


def records(db):
    block = None
    for ident, inst, sid, src, cat, addr, t, rssi, b, pos, seq, signature in db.execute(
        "SELECT id,installation,session,source,category,address,journal,rssi,block,offset,cursor,signature "
        "FROM reading WHERE source IN (?,?,?,?,?) AND session<>'' ORDER BY id",
        (*FRESH, "Receiver journal"),
    ):
        if cat not in ("platform_cache", "receipt", FRESH.get(src)):
            continue
        if b != block:
            digest, packed = db.execute(
                "SELECT digest,data FROM block WHERE id=?", (b,)
            ).fetchone()
            plain = zlib.decompress(packed)
            if hashlib.sha256(plain).hexdigest() != digest:
                raise ValueError("Corrupt block")
            lines = plain.splitlines()
            block = b
        rec = json.loads(lines[pos])
        projection = unpack(rec)
        if (
            projection[:6] != (inst, seq, src, cat, sid, addr)
            or projection[8:10] != (t, rssi)
            or projection[-1] != signature
        ):
            raise ValueError("Mismatched original link")
        yield ident, inst, sid, src, cat, addr, t, rssi, original(rec)


def delivery_screen(raw, measured):
    """A legacy false flag has no callback basis and cannot prove a lit screen."""
    if (
        raw.get("screen_state_basis") == "callback"
        and type(raw.get("screen_off")) is bool
        and type(raw.get("callback_ms")) is int
        and raw["callback_ms"] >= measured - 1
    ):
        return "off" if raw["screen_off"] else "on"
    return "unknown"


def screen(samples):
    if not samples or samples["unknown"]:
        return "unknown"
    if not samples["on"]:
        return "off"
    if not samples["off"]:
        return "on"
    return "mixed"


def load_tuple(value):
    keys = ("stations", "utilization_255", "admission_32us_per_s")
    if (
        isinstance(value, dict)
        and value.get("state") == "reported"
        and value.get("version") == "bss-load/1"
        and all(
            type(value.get(k)) is int and 0 <= value[k] <= limit
            for k, limit in zip(keys, (65535, 255, 31250))
        )
    ):
        return tuple(value[k] for k in keys)
    return None


def collect(folder, db):
    labels = {
        (i, p, a): ROLES.get(s, "Unreviewed")
        for i, p, a, s in db.execute(
            "SELECT installation,protocol,address,status FROM registry_status"
        )
    }
    sites = {
        (i, s): v
        for i, s, v in db.execute("SELECT installation,session,site FROM association")
    }
    for key in db.execute("SELECT DISTINCT installation,session FROM segment"):
        sites[tuple(key)] = "split"
    expected = set(
        db.execute("SELECT installation,site,protocol,address FROM expected")
    )
    headers = {
        (i, s): (start, end, json.loads(body))
        for i, s, start, end, body in db.execute(
            "SELECT installation,session,started,ended,body FROM survey WHERE kind='field_run'"
        )
    }
    partial = set()
    if table(db, "period_scope"):
        partial = set(
            db.execute(
                "SELECT installation,session FROM period_scope WHERE authoritative=0"
            )
        )
    old = set()
    if table(db, "broadcast_change"):
        old = {
            k
            for (k,) in db.execute(
                "SELECT DISTINCT ident FROM broadcast_change WHERE reason='decoder changed interpretation'"
            )
        }
    loads = {}
    if table(db, "environment_fact") and table(db, "environment_file"):
        for rid, body in db.execute(
            "SELECT f.ident,f.body FROM environment_fact f JOIN reading r "
            "ON r.id=f.ident AND r.signature=f.signature "
            "JOIN environment_file e ON e.artifact=f.artifact AND e.installation=r.installation "
            "AND e.session=r.session AND e.name=json_extract(f.body,'$.member') "
            "AND e.digest=json_extract(f.body,'$.pcap_sha256') "
            "WHERE f.revision='bss-load/1' AND json_extract(f.body,'$.offset') BETWEEN 24 AND e.bytes-17 "
            "AND json_extract(f.body,'$.measurement_ms')=r.journal"
        ):
            val = load_tuple(json.loads(body).get("load"))
            loads[rid] = val if loads.get(rid, val) == val else None
    health = defaultdict(list)
    capture = {}
    timing = measured(folder, db)
    sources = owners(db)
    runs = defaultdict(list)
    caches = Counter()
    ids = {}
    receivers = {}
    for key, (_, _, head) in headers.items():
        src = head.get("sources")
        if src in FRESH:
            runs[(*key, src, None, None)]
    for rid, i, s, src, cat, addr, t, rssi, raw in records(db):
        key = (i, s)
        if src == "Receiver journal":
            if (
                raw.get("state") == "capture_summary"
                and raw.get("capture", {}).get("session") == s
            ):
                capture[key] = raw["capture"] if key not in capture else {}
            elif raw.get("state") == "sweep_health":
                health[key].append(
                    (t, headers.get(key, (0, 0, {}))[2].get("sources"), raw)
                )
            continue
        if src == WIFI and cat == "platform_cache":
            caches[key] += 1
            continue
        if cat != FRESH[src]:
            continue
        freq = raw.get("mhz") if src in (NATIVE, WIFI) else None
        if type(freq) is not int or not 2000 <= freq <= 7200:
            freq = None
        cap = raw.get("survey") if src == NATIVE else None
        run = (*key, src, cap, freq if cap else None)
        if not isinstance(cap, str):
            cap = None
        mode = delivery_screen(raw, t) if src == BLE else "unknown"
        load = loads.get(
            rid, load_tuple((raw.get("advertisement") or raw).get("bss_load"))
        )
        shifted = (
            type(raw.get("wall_change_ms")) is int
            and abs(raw["wall_change_ms"]) >= 2000
        )
        runs[run].append((addr, t, rssi, rid, mode, load, freq, shifted))
    # Include silent holds only when a capture has an unambiguous session link.
    linked = defaultdict(set)
    for i, s, src, cap, hz in runs:
        if src == NATIVE and cap:
            linked[i, cap].add(s)
    for i, cap, hz in timing:
        if len(linked[i, cap]) == 1:
            runs[i, next(iter(linked[i, cap])), NATIVE, cap, hz]
    rows = []
    for (i, s, src, cap, hz), samples in runs.items():
        key = (i, s)
        start, end, head = headers.get(key, (None, None, {}))
        if src != head.get("sources"):
            start = end = None
        t = timing.get((i, cap, hz), {})
        if t:
            start = t.get("started_ms")
            end = start + t["listening_ms"] if start else None
        known = bool(start and end and end > start)
        site = (
            sites.get(key, sites.get((i, "capture/" + cap)) if cap else None)
            or "unassigned"
        )
        site = site if site in ("home", "car", "brightview", "split") else "unassigned"
        current = capture.get(key, {})
        run = instrument(health[key])
        motion = run.get("receiver_context", {})
        if (
            motion.get("intervals", 0) >= 2
            and motion.get("intervals") == run.get("count")
            and motion.get("motion", {}).get("quiet") == motion["intervals"]
            and motion.get("tilt", {}).get("similar") == motion["intervals"]
            and not motion.get("unverified")
        ):
            movement = "quiet samples"
        elif motion.get("motion", {}).get("variation") or motion.get("tilt", {}).get(
            "changed"
        ):
            movement = "varied"
        else:
            movement = "unknown"
        stamp = start or min((r[1] for r in samples), default=None)
        if not stamp:
            continue
        dt = datetime.fromtimestamp(stamp / 1000, ET)
        modes = []
        if src == BLE:
            for k, m in [
                ("ble_balanced_requests", "balanced"),
                ("ble_low_power_requests", "low power"),
            ]:
                if current.get(k, 0):
                    modes.append(m)
        if src == NATIVE:
            modes = [f"{hz} MHz · {t.get('requested_seconds', '?')}s requested"]
        group = sources.get(key, [])
        reasons = []
        if src == BLE and len(modes) != 1:
            reasons.append("BLE request mixed or unknown")
        if src == NATIVE and not t:
            reasons.append("no channel timing receipt")
        if key in partial:
            reasons.append("period slice")
        if not known:
            reasons.append("no verified duration")
        if (
            src == NATIVE
            and t
            and (
                t["state"] != "complete"
                or t["listening_ms"] < 1000 * t["requested_seconds"]
            )
        ):
            reasons.append("short or interrupted hold")
        if src != NATIVE and head.get("state") not in ("complete", "stopped"):
            reasons.append("unfinished or unverified")
        if src != NATIVE and not current:
            reasons.append("no final listener receipt")
        if current.get("failed") or current.get("ble_scan_gaps"):
            reasons.append("writer or listener gap")
        if any(v[-1] for v in samples):
            reasons.append("clock shifted")
        original_n = len(samples)
        if known:
            outside = [r for r in samples if not start <= r[1] < end]
            if outside:
                reasons.append(f"{len(outside)} outside timing receipt")
            samples = [r for r in samples if start <= r[1] < end]
        else:
            start = end = None
        category = Counter(v[4] for v in samples)
        lines = defaultdict(list)
        for v in samples:
            lines[v[0], v[6]].append(v)
        entries = []
        for (addr, f), values in lines.items():
            if not addr:
                continue
            identity = (i, SOURCES[src], addr)
            alias = ids.setdefault(identity, len(ids) + 1)
            signal = stats([(v[1], v[2]) for v in values], start, end)
            reported = Counter(v[5] for v in values if v[5] is not None)
            evidence = next((v for v in values if v[5] is not None), values[0])
            entries.append(
                dict(
                    signal,
                    alias=alias,
                    role=labels.get(identity, "Unreviewed"),
                    expected=(i, site, SOURCES[src], addr) in expected,
                    frequency=f,
                    record=evidence[3],
                    load=list(reported)[:3],
                    values=len(reported),
                    reports=sum(reported.values()),
                    reinterpreted=sum(v[3] in old for v in values),
                )
            )
        if not samples:
            reasons.append("no fresh measurements")
        entries.sort(
            key=lambda x: (x["role"] != "Verified", x["role"] != "Probable", -x["n"])
        )
        rows.append(
            {
                "at": stamp,
                "day": dt.strftime("%b %d %Y %H:%M:%S"),
                "minute": dt.hour * 60 + dt.minute,
                "receiver": receivers.setdefault(i, str(len(receivers) + 1)),
                "src": src,
                "site": site,
                "profile": " + ".join(modes) or ("unknown" if src == BLE else src),
                "group": group,
                "recorded": original_n,
                "screen": screen(category),
                "states": dict(category),
                "motion": movement,
                "issues": reasons,
                "health": run,
                "cached": caches[key] if src == WIFI else 0,
                "total": stats([(v[1], v[2]) for v in samples], start, end),
                "items": entries,
            }
        )
    return sorted(rows, key=lambda r: r["at"], reverse=True)


def generate(folder, output):
    folder = folder.expanduser().resolve()
    output = output.expanduser().resolve()
    if any(
        (d / ".git").is_file() or (d / ".git" / "HEAD").is_file()
        for d in output.parents
    ):
        raise ValueError("Keep private comparisons outside Git worktrees")
    with closing(
        sqlite3.connect((folder / "history.sqlite3").as_uri() + "?mode=ro", uri=True)
    ) as db:
        db.execute("PRAGMA query_only=ON")
        db.execute("PRAGMA trusted_schema=OFF")
        db.execute("BEGIN")
        if db.execute("PRAGMA user_version").fetchone() != (1,):
            raise ValueError("Unsupported history schema")
        rows = collect(folder, db)
    report = Path(__file__).with_suffix(".html").read_text()
    content = json.dumps(rows, allow_nan=False, separators=(",", ":")).replace(
        "<", r"\u003c"
    )
    fd = os.open(output, os.O_CREAT | os.O_WRONLY | os.O_EXCL, 0o600)
    with os.fdopen(fd, "w", encoding="utf-8") as dest:
        dest.write(report.replace("__SAVED_ROWS__", content))
    return rows


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("folder", type=Path)
    cli.add_argument("output", type=Path)
    args = cli.parse_args()
    rows = generate(args.folder, args.output)
    print(
        "Sessions or channel windows",
        len(rows),
        "· fresh rows",
        sum(s["total"]["n"] for s in rows),
    )
