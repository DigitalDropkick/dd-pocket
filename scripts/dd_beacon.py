#!/data/data/com.termux/files/usr/bin/python
"""Read only completed tcpdump text lines from the existing bounded beacon capture."""
import json
import os
import re
import tempfile
import time
from pathlib import Path

MAC = re.compile(r"\bBSSID:([0-9a-f]{2}(?::[0-9a-f]{2}){5})\b", re.I)
SIGNAL = re.compile(r"(-?\d+)dBm signal")
NOISE = re.compile(r"(-?\d+)dBm noise")
MHZ = re.compile(r"\b(\d+) MHz\b")
BEACON = re.compile(r"\bBeacon \((.*?)\)(?: \[| ESS| IBSS|$)")
EPOCH = re.compile(r"^(\d{10})\.(\d{1,9})\s")
DROP = re.compile(r"^(\d+) packets? dropped by kernel$")
SCHEMA = "dd-pocket-beacon-stream-v1"


def parse(line, frequency):
    if "bad-fcs" in line or "[|802.11]" in line:
        return None, "invalid"
    addr, strength, mhz, name = [p.search(line) for p in (MAC, SIGNAL, MHZ, BEACON)]
    if not all((addr, strength, mhz, name)) or not -127 <= int(strength[1]) <= 0:
        return None, "invalid"
    if int(mhz[1]) != frequency:
        return None, "other_frequency"
    row = {"bssid": addr[1].lower(), "ssid": name[1], "rssi": int(strength[1]), "mhz": frequency}
    stamp, noise = EPOCH.match(line), NOISE.search(line)
    if stamp:
        row["at"] = int(stamp[1]) * 1000 + int(stamp[2][:3].ljust(3, "0"))
    if noise and -160 <= int(noise[1]) <= 0:
        row["noise_dbm"] = int(noise[1])
    return row, "verified"


def publish(path, value):
    tmp = None
    try:
        with tempfile.NamedTemporaryFile("w", dir=path.parent, delete=False) as out:
            tmp = Path(out.name)
            json.dump(value, out, ensure_ascii=True, separators=(",", ":"))
            out.flush()
            os.fsync(out.fileno())
        os.replace(tmp, path)
    finally:
        if tmp:
            tmp.unlink(missing_ok=True)


class BeaconStream:
    """Append-only journal with a separately published committed-byte watermark."""
    def __init__(self, reports, sid, profile, channels):
        self.reports = reports
        reports.mkdir(mode=0o700, parents=True, exist_ok=True)
        if not re.fullmatch(r"[a-f0-9]{32}",sid):
            raise ValueError("Invalid journal session")
        self.file = (reports / ("beacons-" + sid + ".jsonl")).open("xb")
        os.chmod(self.file.name, 0o600)
        self.status = dict(schema=SCHEMA, session=sid, profile=profile, planned_channels=channels,
                           state="starting", seq=0, committed_bytes=0, frames=0, beacons=0,
                           undated=0, rejected=0, other_frequency=0, drops_by_mhz={})
        self.offsets = {}
        self.discarding = set()
        self.covered = {}
        self.closed_dwells = {}
        self.next_publish = 0
        try:
            # The supervisor already holds the exclusive operation lock. Preserve the last
            # published prefix if the previous process ended without running its finalizer.
            latest=reports/"beacon-stream.json"
            if latest.is_file():
                with latest.open() as old:
                    prior=json.load(old)
                previous=prior.get("session","")
                if (prior.get("schema")==SCHEMA and re.fullmatch(r"[a-f0-9]{32}", previous)
                        and previous!=sid and prior.get("state") in ("starting","listening","restoring")):
                    prior["state"]="interrupted"
                    publish(reports/("beacons-"+previous+".index.json"),prior)
            self.publish()
        except (OSError, ValueError, TypeError, AttributeError):
            self.file.close()
            raise OSError("Unable to preserve or publish the beacon index")

    def publish(self):
        self.file.flush()
        os.fsync(self.file.fileno())
        self.status.update(committed_bytes=self.file.tell(), heartbeat=int(time.time()*1000))
        publish(self.reports / "beacon-stream.json", self.status)
        self.next_publish = time.monotonic() + .5

    def poll(self, folder, final=False):
        if folder is not None:
            self.status["survey"] = folder.name
            for path in sorted(folder.glob("[0-9][0-9][0-9][0-9].log"), key=lambda p: p.stat().st_mtime_ns):
                if path.is_symlink():
                    continue
                freq = int(path.stem)
                with path.open("rb") as capture:
                    capture.seek(self.offsets.get(freq, 0))
                    processed = 0
                    while final or processed < 1024:
                        processed += 1
                        offset = capture.tell()
                        raw = capture.readline(65537)
                        if not raw:
                            break
                        if freq in self.discarding:
                            if raw.endswith(b"\n"):
                                self.discarding.remove(freq)
                            continue
                        if len(raw) > 65536:
                            self.status["rejected"] += 1
                            if not raw.endswith(b"\n"):
                                self.discarding.add(freq)
                            continue
                        if not raw.endswith(b"\n") and len(raw) <= 65536:
                            if final:
                                self.status["rejected"] += 1
                            else:
                                capture.seek(offset)
                            break
                        self.status["frequency_mhz"] = freq
                        text = raw.decode(errors="replace").strip()
                        row, reason = parse(text, freq)
                        if not row:
                            drop = DROP.match(text)
                            if drop:
                                self.status["drops_by_mhz"][str(freq)] = int(drop[1])
                            if not EPOCH.match(text):
                                continue
                        self.status["frames"] += 1
                        if not row:
                            self.status["other_frequency" if reason == "other_frequency" else "rejected"] += 1
                            continue
                        self.status["beacons"] += 1
                        if not row.get("at"):
                            self.status["undated"] += 1
                            continue
                        self.status["seq"] += 1
                        row.update(seq=self.status["seq"], session=self.status["session"],
                                   log_offset=offset, survey=folder.name)
                        self.file.write((json.dumps(row, ensure_ascii=True, separators=(",", ":"))+"\n").encode())
                    self.offsets[freq] = capture.tell()
            coverage = folder / "coverage.csv"
            if coverage.is_file():
                self.covered = dict(line.split(",",1) for line in coverage.read_text().splitlines()[1:]
                                    if re.fullmatch(r"\d{4},[a-z_]+",line))
            self.status["completed_channels"] = len(self.covered)
            if self.status["profile"].startswith("custom-"):
                for freq, attempted in self.covered.items():
                    if freq in self.closed_dwells or attempted != "attempted":
                        continue
                    try:
                        timing = json.loads((folder / (freq + ".dwell.json")).read_text())
                    except (OSError, ValueError):
                        continue
                    if timing.get("frequency_mhz") == int(freq) and "listening_ms" in timing:
                        self.closed_dwells[freq] = timing.get("state")
                self.status["attempted_channels"] = len(self.covered)
                self.status["completed_channels"] = sum(s == "complete" for s in self.closed_dwells.values())
            self.status["coverage"] = self.covered
            if (folder/"recovery.json").is_file():
                self.status["state"] = "restoring"
            elif self.offsets:
                self.status["state"] = "listening"
                # Most recently opened dwell, even if it has yielded no frames yet.
                active = max(self.offsets, key=lambda f:(folder/(str(f)+".log")).stat().st_mtime_ns)
                self.status["frequency_mhz"] = active
        if final or time.monotonic() >= self.next_publish:
            self.publish()

    def finish(self, state):
        self.status["state"] = state
        try:
            self.publish()
            publish(self.reports / ("beacons-" + self.status["session"] + ".index.json"), self.status)
        finally:
            self.file.close()

    def interrupt(self):
        if not self.file.closed:
            try:
                self.finish("interrupted")
            except (OSError, ValueError):
                self.file.close()
