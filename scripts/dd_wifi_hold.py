"""Bounded passive channel hold. Persist transmitter metadata only."""
import collections
from io import BytesIO
import os
from pathlib import Path
import re
import shlex
import shutil
import signal
import subprocess
import sys
import threading
import time

from dd_beacon import publish
from dd_wifi_frames import address_allocation, advertisement, frame_body, packet_records, pcap_header, radio, remember_advertisement, read_exact

FREQUENCIES = set(range(2412, 2473, 5)) | {5180, 5200, 5220, 5240, 5745, 5765, 5785, 5805, 5825}
DURATIONS = (15, 30, 60, 120, 180, 240)
SCHEMA = "dd-pocket-wifi-hold-v1"


def validate(address, mhz, seconds):
    return (re.fullmatch(r"(?:[0-9a-fA-F]{2}:){5}[0-9a-fA-F]{2}", address)
            and not int(address[:2], 16) & 1 and address != "00:00:00:00:00:00"
            and mhz in FREQUENCIES and seconds in DURATIONS)


def evidence(packet, original, frequency, target):
    off, rt = radio(packet)
    flags = rt.get("flags", 0)
    if flags & 0x40 or rt.get("freq") != frequency:
        return None
    frame, complete = frame_body(packet, off, original, flags)
    if len(frame) < 24 or frame[0] & 3:
        return None
    kind, sub, ds = (frame[0] >> 2) & 3, frame[0] >> 4, frame[1] & 3
    a1, tx, a3 = (bytes(frame[i:i+6]).hex(":") for i in (4, 10, 16))
    if frame[10] & 1 or tx == "00:00:00:00:00:00":
        return None
    info = None
    if kind == 0 and not ds and sub in (5, 8) and tx == a3 and not (frame[1] & 0x40):
        role, cat, ap = "advertising_wifi", ("beacon" if sub == 8 else "probe_response"), tx
        info = advertisement(frame, complete)
    elif kind == 0 and not ds and sub == 4:
        role, cat, ap = "client_heard", "probe_request_search_only", ""
    elif kind == 0 and not ds and sub in (0, 2) and a1 == a3 == target and tx != target:
        role, cat, ap = "client_heard", ("association_request" if not sub else "reassociation_request"), target
    elif kind == 2 and ds == 1 and a1 == target and tx != target:
        role, cat, ap = "client_heard", "data_to_ap", target
    else:
        return None
    return role, tx, ap, cat, rt.get("signal"), info


def median(counts):
    n = sum(counts.values())
    if not n:
        return None
    ranks = ((n - 1) // 2, n // 2)
    seen = 0
    values = []
    for level, count in sorted(counts.items()):
        values.extend(level for rank in ranks if seen <= rank < seen + count)
        seen += count
    return sum(values) / 2


class Hold:
    def __init__(self, target, frequency):
        self.target, self.frequency = target.lower(), frequency
        self.rows, self.levels = {}, {}
        self.counts = collections.Counter()
        self.last = None

    def observe(self, ts, original, packet):
        self.counts["frames_read"] += 1
        try:
            item = evidence(packet, original, self.frequency, self.target)
        except ValueError:
            self.counts["invalid_radiotap"] += 1
            return
        if not item:
            self.counts["ineligible"] += 1
            return
        role, tx, ap, cat, level, info = item
        key = role, tx, ap
        at = round(ts * 1000)
        if key not in self.rows:
            if len(self.rows) >= 4096:
                self.counts["capacity_excluded_frames"] += 1
                return
            self.rows[key] = dict(role=role, transmitter=tx, bssid=ap or None, samples=0,
                                  first_heard_ms=at, last_heard_ms=at, frame_categories={})
            self.levels[key] = collections.Counter()
        row = self.rows[key]
        row["samples"] += 1
        row["first_heard_ms"] = min(at, row["first_heard_ms"])
        row["last_heard_ms"] = max(at, row["last_heard_ms"])
        row["frame_categories"][cat] = 1 + row["frame_categories"].get(cat, 0)
        if info:
            row["address_allocation"] = address_allocation(tx)
            remember_advertisement(row, info, at, cat)
            if cat == "probe_response" and tx == self.target:
                response = row.setdefault("probe_response_evidence", {})
                remember_advertisement(response, info, at, cat)
        if level is not None and -127 <= level < 0:
            self.levels[key][level] += 1
        self.last = max(self.last or at, at)
        self.counts["accepted"] += 1
        return bool(info and tx == self.target)

    def snapshot(self):
        rows = [dict(r, median_rssi_dbm=median(self.levels[k]), rssi_samples=sum(self.levels[k].values()))
                for k, r in self.rows.items()]
        return dict(schema=SCHEMA, selected_bssid=self.target, listening_frequency_mhz=self.frequency,
                    counts=dict(self.counts), frequency_evidence="Radiotap frequency required on every accepted frame",
                    last_observation_ms=self.last,
                    observations=sorted(rows, key=lambda r: (-r["last_heard_ms"], r["transmitter"], r["role"])))


# The control pipe closes on cancellation or controller death. The independent timeout
# also bounds a stalled parent. Only tcpdump's PID inside this root shell is signalled.
CAPTURE = """
exec 3<&0
"$1" -i wlan0 -nn -s 65535 -U -w - "$2" </dev/null 3<&- &
cap=$!
(IFS= read -r stop <&3; kill -INT "$cap" 2>/dev/null) &
watch=$!
wait "$cap"; code=$?
kill "$watch" 2>/dev/null
wait "$watch" 2>/dev/null
exit "$code"
"""


def run(folder, target, mhz, seconds):
    if not validate(target, mhz, seconds):
        raise ValueError("Unsupported channel, duration or BSSID")
    hold = Hold(target, mhz)
    lock = threading.Lock()
    began = ended = None
    failure, stopped, dropped = [], threading.Event(), None
    for sig in (signal.SIGINT, signal.SIGTERM, signal.SIGHUP):
        signal.signal(sig, lambda *_: stopped.set())
    start = time.monotonic()
    filt = ("(type mgt and (subtype beacon or subtype probe-resp or subtype probe-req)) or "
            f"(wlan addr1 {target} and ((type data and dir tods) or "
            "(type mgt and (subtype assoc-req or subtype reassoc-req))))")
    argv = [shutil.which("timeout"), "-k", "2", str(seconds + 11), "/system/bin/sh", "-c",
            CAPTURE, "channel-hold", shutil.which("tcpdump"), filt]
    proc = subprocess.Popen(["su", "-c", shlex.join(argv)], stdin=subprocess.PIPE,
                            stdout=subprocess.PIPE, stderr=subprocess.PIPE)

    def read_frames():
        try:
            header = read_exact(proc.stdout, 24)
            fmt = pcap_header(BytesIO(header))
            # Never retain client/data frames or probe-response destinations. Archive only
            # the selected transmitter's broadcast beacons, preserving original record bytes.
            with (folder / f"{mhz}.beacons.pcap").open("xb") as raw:
                raw.write(header)
                for head, ts, orig, data in packet_records(proc.stdout, fmt):
                    with lock:
                        selected = hold.observe(ts, orig, data)
                    if selected:
                        off, _ = radio(data)
                        if data[off] == 0x80 and data[off+4:off+10] == b"\xff"*6:
                            raw.write(head + data)
                raw.flush()
                os.fsync(raw.fileno())
        except (OSError, ValueError):
            failure.append("Incomplete or unsupported radiotap PCAP stream")

    def read_health():
        nonlocal began, ended, dropped
        for raw in proc.stderr:
            line = raw.decode("ascii", "replace")
            if "listening on wlan0" in line and began is None:
                began = time.monotonic()
            match = re.fullmatch(r"(\d+) packets? dropped by kernel\s*", line)
            if match:
                dropped = int(match[1])
        ended = time.monotonic()

    threads = [threading.Thread(target=fn, daemon=True) for fn in (read_frames, read_health)]
    for t in threads:
        t.start()
    reports = Path.home() / "DD-Pocket-Reports"
    reports.mkdir(mode=0o700, parents=True, exist_ok=True)
    reason, stop_at = "", None
    local_guard = os.environ.get("DD_HOLD_HANDSET") == "1"
    check = 'source "$1" && dd_handset_guard_alive' if local_guard else 'source "$1" && dd_check_recovery_path'
    probe, next_probe = None, start + 4

    def receipt(state):
        with lock:
            result = hold.snapshot()
        center = os.environ.get("DD_HOLD_CENTER")
        result.update(survey=folder.name, requested_seconds=seconds, state=state,
                      requested_width_mhz=80 if center else None, requested_center_mhz=int(center) if center else None,
                      listening_ms=max(0, round(1000*((stop_at or ended or time.monotonic()) - began))) if began else 0,
                      kernel_drops=dropped, diagnostic="; ".join(failure), updated_ms=round(time.time()*1000))
        publish(folder / "wifi-hold.json", result)
        publish(reports / "wifi-hold-latest.json", result)

    marker = os.environ.get("DD_HOLD_STOP")
    try:
        while proc.poll() is None:
            now = time.monotonic()
            if probe is not None and probe.poll() is not None:
                if probe.returncode:
                    failure.append("Local restoration watchdog unavailable" if local_guard else "Alternate recovery peer became unreachable")
                    reason = "capture_failed"
                probe = None
            if not reason and probe is None and now >= next_probe:
                probe = subprocess.Popen(["bash", "-c", check, "hold",
                                          str(Path(__file__).with_name("dd-pocket-radio-common"))],
                                         stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
                next_probe = now + 5
            if failure:
                reason = "capture_failed"
            if stopped.is_set() or (marker and Path(marker).is_file()):
                reason = "cancelled"
            elif not reason and not began and now - start >= 8:
                reason = "capture_failed"
                failure.append("No capture-ready indication")
            elif not reason and began and now - began >= seconds:
                reason = "complete"
            if reason:
                stop_at = now
                break
            receipt("listening" if began else "starting")
            stopped.wait(.5)
    finally:
        proc.stdin.close()
        # timeout within the root command bounds the lifetime even if the parent dies.
        rc = proc.wait(timeout=seconds + 15)
        for t in threads:
            t.join()
        if probe is not None:
            probe.wait(timeout=15)
        proc.stdout.close()
        proc.stderr.close()
        if not reason or rc or failure or not began:
            if not failure and rc:
                failure.append("Capture process exit " + str(rc))
            reason = "cancelled" if reason == "cancelled" else "capture_failed"
        receipt(reason)
    return 0 if reason == "complete" else 130 if reason == "cancelled" else 1


if __name__ == "__main__":
    if sys.argv[1] == "--check":
        sys.exit(0 if validate(sys.argv[2], int(sys.argv[3]), int(sys.argv[4])) else 2)
    if sys.argv[1] == "--prepare":
        folder, target, freq, duration = sys.argv[2:]
        doc = Hold(target, int(freq)).snapshot()
        doc.update(survey=Path(folder).name, requested_seconds=int(duration), state="awaiting_capture",
                   listening_ms=0, kernel_drops=None, updated_ms=round(time.time()*1000))
        publish(Path(folder) / "wifi-hold.json", doc)
        sys.exit(0)
    sys.exit(run(Path(sys.argv[1]), sys.argv[2], int(sys.argv[3]), int(sys.argv[4])))
