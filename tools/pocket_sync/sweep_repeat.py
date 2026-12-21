"""Reconcile saved Android children independently of Sweep's elapsed-time display."""

from collections import Counter, defaultdict
from itertools import pairwise
from statistics import median

import radio_id
from delivery_windows import delivery_quarters

BLE = radio_id.BLE
WIFI = "Android Wi-Fi"
CLASSIC = "Bluetooth Classic"
MEASURED = {BLE: "advertisement", WIFI: "platform_update", CLASSIC: "classic_response"}
# FieldCaptureService schedules the next check within four seconds. This bounds
# how far from a nominal boundary we will attest a rollover from wall times.
TICK_MS = 4000
GOOD = ("complete", "stopped")


def count(value):
    return type(value) is int and 0 <= value < 2**53


def value(obj, key):
    return obj[key] if count(obj.get(key)) else None


def timed_stop(meta):
    """Describe the actual stop separately from requests, using recorder time only."""
    planned = value(meta, "planned_duration_ms")
    actual = value(meta, "elapsed_duration_ms")
    if (
        meta.get("powered_guard") is not True
        or meta.get("stop_basis") != "elapsed"
        or not planned
        or planned > 25 * 3600000
        or actual is None
    ):
        return {"state": "unverified"}
    outcome = meta.get("outcome")
    reasons = {
        "Completed and saved · timed stop": "timed stop",
        "Stopped and saved · Battery reached the 39°C limit": "battery temperature",
        "Stopped and saved · Battery reached the supervised 40°C limit": "supervised battery temperature",
        "Stopped and saved · External power lost": "external power",
        "Stopped and saved · Android thermal warning": "thermal warning",
        "Stopped and saved · Battery health warning": "battery health warning",
        "Stopped and saved · Safety reading unavailable": "safety reading unavailable",
        "Stopped and saved": "manual stop",
    }
    reason = (
        reasons.get(outcome.removesuffix(" · partial coverage"), "other")
        if isinstance(outcome, str)
        else "other"
    )
    delta = actual - planned
    policy = meta.get("thermal_policy", "standard")
    duration = value(meta, "supervised_ms") if "supervised_ms" in meta else 0
    if not ((policy == "standard" and duration == 0)
            or (policy == "supervised_first_cycle" and duration
                and duration <= min(planned, 3_600_000))):
        return {"state": "unverified"}
    check = {}
    if "supervised_limit_deci_c" in meta:
        if not duration or value(meta,"supervised_limit_deci_c") != 400:
            return {"state":"unverified"}
        check["supervised_limit_deci_c"] = 400
    if "guard_battery_deci_c" in meta or "guard_elapsed_ms" in meta:
        t, when = meta.get("guard_battery_deci_c"), value(meta, "guard_elapsed_ms")
        if type(t) is not int or when is None or when > actual:
            return {"state": "unverified"}
        check.update(guard_battery_deci_c=t, guard_elapsed_ms=when)
    if reason == "supervised battery temperature" and (
        "supervised_limit_deci_c" not in check or check.get("guard_battery_deci_c",0)<400
        or check.get("guard_elapsed_ms",duration)>=duration
    ):
        return {"state":"unverified"}
    return {
        **check,
        **({"thermal_policy": policy, "supervised_ms": duration} if "thermal_policy" in meta else {}),
        "state": reason,
        "planned_ms": planned,
        "actual_ms": actual,
        "difference_ms": delta,
        "on_time": reason == "timed stop" and 0 <= delta <= TICK_MS,
    }


def receiver_context(samples):
    """Aggregate only adjacent, bounded recorder-clock summaries. Never return arbitrary text."""
    counts = {}
    previous = None
    for sample in samples:
        if "receiver_context" not in sample:
            continue
        row = sample["receiver_context"]
        if not isinstance(row, dict):
            counts["unverified"] = counts.get("unverified", 0) + 1
            continue
        a, b, n = (
            row.get(k) for k in ("from_elapsed_ms", "through_elapsed_ms", "samples")
        )
        gap = row.get("max_gap_ms")
        if (
            row.get("version") != 1
            or type(row.get("version")) is not int
            or any(
                type(x) is not int or x < 0
                for x in (a, b, n, gap, row.get("discarded"))
            )
            or not 0 <= b - a <= 120000
            or type(sample.get("elapsed_ms")) is not int
            or b != sample["elapsed_ms"]
            or gap > b - a
            or n > 1 + (b - a) // 500
            or (previous is not None and a < previous)
            or type(row.get("clock_change")) is not bool
            or row.get("sensor") not in ("registered", "declined", "unavailable")
            or row.get("motion") not in ("quiet", "variation", "unknown")
            or row.get("tilt") not in ("similar", "changed", "unknown")
            or row.get("position")
            not in (
                "not_requested",
                "stale",
                "no_fix",
                "up_to_10m",
                "up_to_30m",
                "over_30m",
            )
        ):
            counts["unverified"] = counts.get("unverified", 0) + 1
            continue
        if previous is not None and a != previous:
            counts["unverified"] = counts.get("unverified", 0) + 1
        previous = b
        useful = (
            row["sensor"] == "registered"
            and b - a >= 5000
            and n >= 5
            and gap <= 5000
            and not row["discarded"]
            and not row["clock_change"]
        )
        for key in ("sensor", "motion", "tilt", "position"):
            label = row[key] if useful or key in ("sensor", "position") else "unknown"
            total = counts.setdefault(key, {})
            total[label] = total.get(label, 0) + 1
        counts["intervals"] = counts.get("intervals", 0) + 1
        counts["clock_changes"] = counts.get("clock_changes", 0) + int(
            row["clock_change"]
        )
        counts["samples"] = counts.get("samples", 0) + n
        counts["discarded"] = counts.get("discarded", 0) + row["discarded"]
    return counts


def instrument(rows):
    """Operating counters are optional diagnostics, never evidence of reception."""
    valid, ignored = {}, 0
    for at, owner, sample in rows:
        tick = value(sample, "elapsed_ms")
        if (
            value(sample, "version") != 1
            or tick is None
            or value(sample, "at") != at
            or tick in valid
            or owner not in MEASURED
            or sample.get("anchor") != owner
            or not isinstance(sample.get("sources"), dict)
            or not isinstance(sample["sources"].get(owner), dict)
        ):
            ignored += 1
            continue
        valid[tick] = sample
    out = {"count": len(valid), "ignored": ignored}
    if not valid:
        return out
    ordered = sorted(valid)
    context = receiver_context(valid[i] for i in ordered)
    if context:
        out["receiver_context"] = context
    out["longest_internal_gap_ms"] = max(
        (b - a for a, b in pairwise(ordered)), default=None
    )
    for field, lo, hi in (
        ("battery_pct", 0, 100),
        ("battery_deci_c", -500, 1000),
        ("thermal_status", 0, 6),
        ("reported_current_ua", -30000000, 30000000),
    ):
        readings = [
            valid[i][field]
            for i in ordered
            if type(valid[i].get(field)) is int and lo <= valid[i][field] <= hi
        ]
        if readings:
            out[field] = {
                "count": len(readings),
                "first": readings[0],
                "last": readings[-1],
                "low": min(readings),
                "high": max(readings),
                "median": median(readings),
            }
    out["external_power_count"] = sum(
        (value(s, "plugged") or 0) > 0 for s in valid.values()
    )
    out["noninteractive_count"] = sum(
        s.get("interactive") is False for s in valid.values()
    )
    intervals = [
        (value(valid[b], "app_cpu_ms"), b - a)
        for a, b in pairwise(ordered)
        if value(valid[b], "interval_ms") == b - a
    ]
    spans = [(cpu, ms) for cpu, ms in intervals if cpu is not None]
    if spans:
        out["app_cpu_intervals"] = len(spans)
        out["app_cpu_one_core_pct"] = round(
            100 * sum(cpu for cpu, _ in spans) / sum(ms for _, ms in spans), 2
        )
    return out


class Recording:
    """Summarize counts and relative timing only, never session IDs, names or coordinates."""

    def __init__(self, meta, owners):
        self.meta = meta
        self.owners = owners
        self.fields, self.writers, self.receivers, self.summaries = {}, {}, {}, {}
        self.rows = Counter()
        self.samples = defaultdict(list)
        self.cache = Counter()
        self.issues = Counter()
        self.health = []
        self.clock_changes = Counter()
        self.clock_mismatch = Counter()
        self.clock_pairs = Counter()
        self.classic = False

    def row(self, member, sid, row, quality=None):
        if member in ("field-runs.jsonl", "writer-health.jsonl", "receiver-runs.jsonl"):
            table = {
                "field-runs.jsonl": self.fields,
                "writer-health.jsonl": self.writers,
                "receiver-runs.jsonl": self.receivers,
            }[member]
            if sid in table:
                self.issues["duplicate_child_record"] += 1
            if row.get("sid" if table is self.writers else "id") != sid:
                self.issues["child_reference_mismatch"] += 1
            table[sid] = row
            return

        raw = row["row"]
        if member == "receiver-events.jsonl":
            if row["kind"] == "receipt" and raw.get("state") == "sweep_health":
                self.health.append((row["t"], self.owners.get(sid), raw))
            if row["kind"] == "receipt" and raw.get("state") == "capture_summary":
                if sid in self.summaries:
                    self.issues["duplicate_summary"] += 1
                self.summaries[sid] = (row["t"], raw, quality)
            return

        src = row["src"]
        self.rows[sid] += 1
        if src == CLASSIC:
            self.classic = True
        if src not in MEASURED:
            return  # Local Bluetooth state contributes to writer counts only.
        if self.owners[sid] != src:
            self.issues["source_mismatch"] += 1
        if src == WIFI and raw.get("class") == "platform_cache":
            self.cache[sid] += 1
            return
        if raw.get("class") != MEASURED[src]:
            self.issues["unexpected_measurement_type"] += 1
            return
        # An older foreground collector wrote false unconditionally. An absent
        # callback basis must never support a screen-state assertion.
        off = raw.get("screen_off")
        cb = value(raw, "callback_ms")
        if (
            src != BLE
            or raw.get("screen_state_basis") != "callback"
            or type(off) is not bool
            or cb is None
            or cb < row["t"] - 1
        ):
            off = None
        if (
            src == BLE
            and type(raw.get("wall_change_ms")) is int
            and abs(raw["wall_change_ms"]) >= 2000
        ):
            self.clock_changes[sid] += 1
        if (
            src == BLE
            and cb is not None
            and value(raw, "callback_delay_ms") is not None
        ):
            self.clock_pairs[sid] += 1
            self.clock_mismatch[sid] += int(cb - row["t"] != raw["callback_delay_ms"])
        self.samples[sid].append((row["t"], off, cb))

    def _reconcile(self, sid, source, run, issues):
        writer = self.writers.get(sid, {})
        if (
            not all(
                count(writer.get(k))
                for k in ("received", "failed", "inserted", "duplicates")
            )
            or writer["failed"]
            or writer["received"] != writer["inserted"] + writer["duplicates"]
            or self.rows[sid] != writer["inserted"]
        ):
            issues.add("writer_unconfirmed")
        at, receipt, quality = self.summaries.get(sid, (None, {}, None))
        capture = receipt.get("capture")
        if not isinstance(capture, dict):
            capture = {}
        n = len(self.samples[sid])
        if not count(run.get("measured")) or run["measured"] != n:
            issues.add("measurement_count_mismatch")
        if (
            capture.get("session") != sid
            or capture.get("source") != source
            or receipt.get("receipt_id") != "capture_summary-" + sid
            or at != receipt.get("at")
            or at != run.get("ended")
            or capture.get("started_ms") != run.get("started")
            or capture.get("state") != run.get("state")
            or capture.get("listener_registered") is not False
            or capture.get("interrupted") is not False
            or value(capture, "version") != 1
            or value(capture, "failed") != 0
            or not value(capture, "active_ms")
            or value(capture, "accepted") != n
            or value(capture, "inserted") != n
            or value(capture, "cached") != self.cache[sid]
            or source == BLE
            and quality not in ("paired_overlaps_reported", "overlap_check_clear")
        ):
            issues.add("capture_unconfirmed")
        return capture

    def _child(self, sid, source, epoch):
        run = self.fields.get(sid, {})
        issues = set()
        if run.get("sources") != source or self.owners.get(sid) != source:
            issues.add("owner_unconfirmed")
        started, ended = value(run, "started"), value(run, "ended")
        state = run.get("state")
        if state not in GOOD:
            issues.add("child_not_complete_or_stopped")
        capture = self._reconcile(sid, source, run, issues)
        valid = bool(started and ended and started < ended)
        if not valid:
            issues.add("timing_unconfirmed")
        fresh = sorted(
            (r for r in self.samples[sid] if valid and started <= r[0] < ended),
            key=lambda r: r[0],
        )
        if not fresh:
            issues.add("no_fresh_measurements")
        result = {
            "source": source,
            "state": state
            if state in (*GOOD, "partial", "insufficient", "interrupted", "failed")
            else "unknown",
            "start_offset_ms": started - epoch if started and epoch else None,
            "elapsed_ms": ended - started if valid else None,
            "measured": len(self.samples[sid]),
            "in_session": len(fresh),
            "cached": self.cache[sid],
            "registered_ms": value(capture, "active_ms"),
            "writer_failures": value(self.writers.get(sid, {}), "failed"),
            "issues": sorted(issues),
        }
        if not issues and not self.clock_changes[sid]:
            windows = delivery_quarters(
                capture, result["measured"], (t for t, _, _ in fresh)
            )
            if windows:
                result["delivery_quarters"] = windows
        if fresh:
            times = [started, *(t for t, _, _ in fresh), ended]
            result.update(
                occupied_seconds=len({(t - started) // 1000 for t, _, _ in fresh}),
                largest_gap_ms=max(y - x for x, y in pairwise(times)),
            )
        if source == BLE:
            states = Counter(
                off if cb is not None and started <= cb < ended else None
                for _, off, cb in fresh
            )
            result.update(
                callback_clock_pairs=self.clock_pairs[sid],
                callback_clock_mismatches=self.clock_mismatch[sid]
                if self.clock_pairs[sid]
                else None,
                wall_shift_rows=self.clock_changes[sid],
                after_end_callbacks=sum(
                    cb is not None and cb >= ended for _, _, cb in fresh
                ),
                duplicate_callbacks=value(capture, "duplicates"),
                rejected_callbacks=value(capture, "rejected"),
                max_commit_lag_ms=value(capture, "max_commit_lag_ms"),
                off_callbacks=states[True],
                interactive_callbacks=states[False],
                unknown_screen_callbacks=states[None],
                reported_scan_gaps=value(capture, "ble_scan_gaps"),
                paired_deliveries=value(capture, "ble_overlap_callbacks"),
                balanced_requests=value(capture, "ble_balanced_requests"),
                low_power_requests=value(capture, "ble_low_power_requests"),
            )
        self.issues.update(issues)
        return result

    def report(self, native_receipts):
        epoch = value(self.meta, "started")
        minutes = value(self.meta, "cycle_minutes")
        requested = value(self.meta, "requested_repeat_minutes")
        ended = value(self.meta, "ended")
        period = (minutes or 0) * 60000
        consistent = not self.issues
        children = []
        candidates = defaultdict(list)
        for sid, owner in self.owners.items():
            source = self.fields.get(sid, {}).get("sources", owner)
            if source not in MEASURED:
                if (
                    owner in MEASURED
                    or sid in self.fields
                    or sid in self.writers
                    or sid in self.summaries
                ):
                    self.issues["unknown_field_child"] += 1
                continue
            child = self._child(sid, source, epoch)
            children.append(child)
            candidates[source].append((child["start_offset_ms"] or 0, sid, child))
        if not children:
            self.issues["no_android_children"] += 1
        receivers = Counter()
        for sid, owner in self.owners.items():
            if owner == "USB / GPS" or sid in self.receivers:
                run = self.receivers.get(sid, {})
                body = run.get("body") or {}
                state = body.get("state") if isinstance(body, dict) else None
                if (
                    not isinstance(body, dict)
                    or owner != "USB / GPS"
                    or not run.get("ended")
                    or body.get("id") != sid
                    or body.get("round_owner") != self.meta["run"]
                ):
                    state = "unknown"
                receivers[
                    state
                    if state in (*GOOD, "partial", "interrupted", "failed")
                    else "unknown"
                ] += 1
        result = {
            "requested_minutes": requested,
            "effective_minutes": minutes,
            "android_children": sorted(
                children,
                key=lambda child: (child["start_offset_ms"] or 0, child["source"]),
            ),
            "receiver_outcomes": receivers,
            "instrument": instrument(self.health),
            "issues": self.issues,
            "classic_disabled": self.meta.get("classic_requested") is False
            and not self.classic
            and not candidates[CLASSIC],
            "repeat_verified": False,
            "first_rollover": {BLE: False, WIFI: False},
            "native_groups_started_in_second_cycle": 0,
        }
        if "powered_guard" in self.meta:
            result["timed_stop"] = timed_stop(self.meta)
        if (
            not epoch
            or not ended
            or not period
            or requested not in (20, 40, 60)
            or minutes < requested
            or ended <= epoch + period
        ):
            return result

        boundary = epoch + period
        second_end = min(ended, boundary + period)
        for receipts in native_receipts.values():
            plan = receipts.get("sweep-native", {}).get("channel_plan", [])
            starts = [value(channel, "started_ms") for channel in plan]
            if starts and all(starts) and boundary <= min(starts) < second_end:
                result["native_groups_started_in_second_cycle"] += 1

        if not consistent or not result["classic_disabled"]:
            return result
        for source in (BLE, WIFI):
            ordered = sorted(candidates[source])
            if len(ordered) < 2:
                continue
            (initial, first, before), (offset, second, after) = ordered[:2]
            if (
                before["issues"]
                or after["issues"]
                or abs(initial) > TICK_MS
                or abs(offset - period) > TICK_MS
                or before["state"] != "complete"
                or abs(self.fields[first]["ended"] - boundary) > TICK_MS
                or self.fields[first]["ended"] > self.fields[second]["started"]
            ):
                continue
            for sid, lo, hi in (
                (first, epoch, boundary),
                (second, boundary, second_end),
            ):
                lower = max(self.fields[sid]["started"], lo)
                upper = min(self.fields[sid]["ended"], hi)
                if not any(
                    lower <= t < upper
                    and (source != BLE or (off is True and lower <= cb < upper))
                    for t, off, cb in self.samples[sid]
                ):
                    break
            else:
                result["first_rollover"][source] = True
        result["repeat_verified"] = not self.issues and all(
            result["first_rollover"].values()
        )
        return result
