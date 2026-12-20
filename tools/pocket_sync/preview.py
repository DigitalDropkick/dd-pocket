"""Operator-launched Pocket preview. No background timer, radio control or history writes."""

import argparse
import configparser
import fcntl
import json
import math
import os
import stat
import time
from pathlib import Path

from pocket_sync import Phone, SyncError, config, write_atomic
from screen import phone_activity

NAME = "preview-v1.json"
GROUPS = set(phone_activity.LABELS.values()) | phone_activity.JOURNAL | {"Other recorded rows"}
INTERVAL = 15
WATCH = 120
TTL_MS = 30_000


def elapsed():
    """Include suspended time so a paused workstation cannot extend the sampling window."""
    return time.clock_gettime(time.CLOCK_BOOTTIME)


def integer(value, minimum, maximum):
    if type(value) is not int or not minimum <= value <= maximum:
        raise ValueError("Invalid preview count or time")
    return value


def summarize(result):
    """Copy only public categories and numeric measurements into a fresh object."""
    if result["window"] != 60 or result["result"] != "available":
        raise ValueError("Unsupported sample")
    groups = []
    for label, group in sorted(result["groups"].items()):
        if label not in GROUPS:
            raise ValueError("Unknown preview category")
        stamp = group["last"]
        if type(stamp) not in (float, int) or not math.isfinite(stamp):
            raise ValueError("Invalid timestamp")
        last = round(stamp * 1000)
        if not (result["checked"] - 60) * 1000 <= last <= (result["checked"] + 8) * 1000:
            raise phone_activity.ClockMismatch("Sample outside measurement window")
        item = {
            "label": label,
            "records": integer(group["records"], 1, 10_000_000),
            "last_ms": last,
            "min": None,
            "max": None,
        }
        if label in phone_activity.MEASURED and ("min" in group or "max" in group):
            low, high = group["min"], group["max"]
            bounds = (
                (-127, 126)
                if label in ("BLE advertisements", "Bluetooth Classic responses")
                else (-160, 0)
            )
            if (
                not all(type(v) in (float, int) for v in (low, high))
                or not bounds[0] <= low <= high <= bounds[1]
            ):
                raise ValueError("Invalid signal range")
            item.update(min=low, max=high)
        groups.append(item)
    return {
        "groups": groups,
        "field_runs": integer(result["field_runs"], 0, 1024),
        "receiver_runs": integer(result["receiver_runs"], 0, 1024),
    }


def publish(phone, folder, until=None, *, send=None):
    start = elapsed()
    data = {"groups": [], "field_runs": None, "receiver_runs": None}
    try:
        data = summarize(phone_activity.sample(phone, recent_native=True))
        state = "available"
    except phone_activity.ClockMismatch:
        state = "clock_uncertain"
    except (SyncError, OSError, ValueError, KeyError, TypeError, OverflowError):
        state = "disconnected"
    checked = round(time.time() * 1000)
    latency = elapsed() - start
    if any(item["last_ms"] > checked + 1000 for item in data["groups"]):
        data = {"groups": [], "field_runs": None, "receiver_runs": None}
        state = "clock_uncertain"
    ttl = TTL_MS
    if until is not None:
        ttl = min(ttl, int((until - elapsed()) * 1000))
        if ttl <= 0:
            return None
    output = dict(
        schema=1,
        state=state,
        checked_ms=checked,
        expires_ms=checked + ttl,
        latency_ms=round(latency * 1000),
        window_s=60,
        **data,
    )
    data = json.dumps(output, allow_nan=False, separators=(",", ":")).encode()
    if send is None:
        write_atomic(folder / NAME, data)
    else:
        send(data)
    return state


def run(phone, folder, watch=False, *, send=None):
    # Lock this preview, independently of the sync writer's file lock.
    directory = os.open(folder, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW)
    try:
        info = os.fstat(directory)
        if info.st_uid != os.geteuid() or info.st_mode & 0o077:
            raise ValueError("Private history directory required")
        fcntl.flock(directory, fcntl.LOCK_EX | fcntl.LOCK_NB)
        path = folder / NAME
        if (
            path.is_symlink()
            or path.exists()
            and (not stat.S_ISREG(path.stat().st_mode) or path.stat().st_uid != os.geteuid())
        ):
            raise ValueError("Unsafe preview target")
        start = elapsed()
        until = start + WATCH if watch else None
        state = None
        for index in range(WATCH // INTERVAL if watch else 1):
            target = start + index * INTERVAL
            if (delay := target - elapsed()) > 0:
                time.sleep(delay)
            # A suspended workstation should never issue a burst of catch-up queries.
            if watch and elapsed() > min(until - 8, target + 7):
                break
            state = publish(phone, folder, until, send=send)
            if state:
                print("Pocket preview", state, flush=True)
            if state != "available":
                break
        return state == "available"
    finally:
        os.close(directory)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--watch",
        action="store_true",
        help="Up to eight read-only samples, 15 seconds apart, then stop",
    )
    args = parser.parse_args()
    os.umask(0o077)
    try:
        settings = config()
        folder = Path(
            settings.get("history_directory", fallback="~/.local/share/meshdeck/pocket-history")
        ).expanduser()
        return 0 if run(Phone(settings), folder, args.watch) else 1
    except KeyboardInterrupt:
        return 130
    except (SyncError, ValueError, KeyError, OSError, configparser.Error):
        print("Preview unavailable. Check the private sync configuration and preview lock.")
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
