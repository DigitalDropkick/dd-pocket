"""Shared Pocket and MeshDeck counts by measurement time. See tools/sync_radio_id.py."""

from bisect import bisect_right
from itertools import pairwise


def delivery_quarters(capture, retained, timestamps):
    """Four half-open windows of one recorded listener. No inference of radio duty or loss."""
    spans = capture.get("intervals")
    if (
        capture.get("source") not in ("Bluetooth LE", "Android Wi-Fi")
        or capture.get("state") not in ("complete", "stopped")
        or capture.get("interrupted") is not False
        or capture.get("omitted_intervals") != 0
        or type(retained) is not int
        or type(capture.get("inserted")) is not int
        or retained != capture["inserted"]
        or not isinstance(spans, list)
        or len(spans) != 1
        or not isinstance(spans[0], list)
        or len(spans[0]) != 3
        or any(type(x) is not int or x < 0 for x in spans[0])
    ):
        return []
    start, end, active = spans[0]
    duration = end - start
    if duration < 4 * 60_000 or abs(duration - active) > 2000:
        return []
    if active != capture.get("active_ms"):
        return []
    edges = [start + duration * step // 4 for step in range(5)]
    windows = []
    for a, b in pairwise(edges):
        windows.append(
            {
                "duration_ms": b - a,
                "fresh": 0,
                "occupied_seconds": 0,
                "largest_gap_ms": 0,
            }
        )
    last, previous, seen = edges[:4], None, 0
    for t in timestamps:
        if type(t) is not int or (previous is not None and t < previous):
            return []
        previous = t
        seen += 1
        if not start <= t < end:
            continue
        index = bisect_right(edges, t) - 1
        w = windows[index]
        old = last[index]
        origin = edges[index]
        if not w["fresh"] or (old - origin) // 1000 != (t - origin) // 1000:
            w["occupied_seconds"] += 1
        w["largest_gap_ms"] = max(w["largest_gap_ms"], t - old)
        w["fresh"] += 1
        last[index] = t
    if seen != retained:
        return []
    for w, t, right in zip(windows, last, edges[1:], strict=True):
        w["largest_gap_ms"] = max(w["largest_gap_ms"], right - t)
    return windows
