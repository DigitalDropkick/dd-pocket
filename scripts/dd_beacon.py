#!/data/data/com.termux/files/usr/bin/python
"""Incrementally decode completed public beacon records and earlier text-only sweeps."""
import json
import os
import re
import tempfile
import time
from pathlib import Path

from dd_wifi_frames import address_allocation, advertisement, frame_body, packet_records, pcap_header, radio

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



def beacon_record(ts, original, packet, frequency, responses=False, archival=False):
    try:
        offset, rt = radio(packet)
    except ValueError:
        return None, "invalid"
    flags = rt.get("flags", 0)
    if flags & 0x40:
        return None, "invalid"
    if rt.get("freq") != frequency:
        return None, "other_frequency" if "freq" in rt else "invalid"
    frame, complete = frame_body(packet, offset, original, flags)
    if (len(frame) < 36 or frame[0] not in ((0x80, 0x50) if responses else (0x80,))
            or frame[1] & 0x43 or frame[10:16] != frame[16:22]
            or frame[10] & 1 or not any(frame[10:16])):
        return None, "invalid"
    ad = advertisement(frame, complete)
    level = rt.get("signal")
    row = dict(bssid=frame[10:16].hex(":"), ssid=ad["ssid"] or "", mhz=frequency,
               at=round(ts*1_000_000)//1000, advertisement=ad, frame_kind="beacon" if frame[0]==0x80 else "probe_response")
    if archival:
        from dd_wifi_frames import archival_elements
        row["archive_details"] = archival_elements(frame, complete)
    row["address_allocation"] = address_allocation(row["bssid"])
    if level is not None and -127 <= level <= 0:
        row["rssi"] = level
    if "noise" in rt and -160 <= rt["noise"] <= 0:
        row["noise_dbm"] = rt["noise"]
    return row, "verified"


def decoded_pcap(path, frequency, start=0, growing=False, target=None):
    with path.open("rb") as f:
        if growing and os.fstat(f.fileno()).st_size < 24:
            return
        fmt = pcap_header(f)
        f.seek(max(24, start))
        pos = f.tell()
        for _, ts, orig, pkt in packet_records(f, fmt, growing):
            mac_header = int.from_bytes(pkt[2:4], "little")
            if target is not None and (len(pkt) < 8 or pkt[0] != 0 or pkt[mac_header+10:mac_header+16] != target):
                row, reason = None, "other_transmitter"
            else:
                row, reason = beacon_record(ts, orig, pkt, frequency, archival=target is not None)
            end = f.tell()
            if row:
                row["pcap_offset"] = pos
            yield end, row, reason
            pos = end


def capture_key(source):
    import hashlib
    return hashlib.sha256(source.encode()).hexdigest()[:32]


def frame_page(path, source, address, frequency, cursor):
    """Enumerate every matched public AP advertisement in bounded reads of the original."""
    from dd_wifi_frames import inspect_frame
    if (not re.fullmatch(r"(?:[0-9a-f]{2}:){5}[0-9a-f]{2}", address)
            or int(address[:2], 16) & 1 or address == "00:00:00:00:00:00"):
        raise ValueError("Select one unicast BSSID.")
    if cursor != 0 and cursor < 24:
        raise ValueError("Invalid frame cursor.")
    radio_addr = bytes.fromhex(address.replace(":", ""))
    result = dict(schema="dd-pocket-beacon-fields-v1", bssid=address, source=source,
                  capture_key=capture_key(source), start_offset=cursor, records_checked=0, frames=[])
    with path.open("rb") as inp:
        fmt = pcap_header(inp)
        extent = os.fstat(inp.fileno()).st_size
        position = max(24, cursor)
        if position > extent:
            raise ValueError("Capture size changed. Reopen its BSSID history.")
        inp.seek(position)
        try:
            for _, stamp, original, packet in packet_records(inp, fmt):
                end = inp.tell()
                result["records_checked"] += 1
                off = int.from_bytes(packet[2:4], "little")
                if packet[off+10:off+16] == radio_addr and packet[off:off+1] in (b"\x80",b"\x50"):
                    try:
                        _, rx = radio(packet)
                    except ValueError:
                        rx = {}
                    heard = frequency if frequency is not None else rx.get("freq")
                    row, _ = beacon_record(stamp, original, packet, heard, responses=frequency is None)
                    if row:
                        if len(packet) > 65535:
                            result["issue"] = "This record exceeds the 65,535-byte instrument inspection limit. Its original remains available."
                            break
                        result["frames"].append(inspect_frame(packet, original, row, position, rx))
                position = end
                if len(result["frames"]) >= 8 or result["records_checked"] >= 4096:
                    break
        except (OSError, ValueError) as exc:
            result["issue"] = str(exc)[:160]
        if position < extent and "issue" not in result:
            result["next_offset"] = position
    return result


def bssid_history(surveys, address, captures=()):
    """One exact advertising interface, with one independently sourced row per dwell."""
    from dd_wifi_frames import remember_advertisement
    import collections
    if (not re.fullmatch(r"(?:[0-9a-f]{2}:){5}[0-9a-f]{2}", address)
            or int(address[:2], 16) & 1 or address == "00:00:00:00:00:00"):
        raise ValueError("Select one unicast access-point BSSID.")
    result = dict(schema="dd-pocket-bssid-history-v1", bssid=address, evidence=[],
                  address_allocation=address_allocation(address), captures_checked=0, summary_surveys_checked=0, raw_frames_checked=0,
                  issues=[], limitations_count=0)

    def issue(name, note):
        result["limitations_count"] += 1
        if len(result["issues"]) < 64:
            result["issues"].append(dict(source=name, detail=note))

    def preserve_clues(summary, row):
        ad = row["advertisement"]
        collections_of_facts = {
            "ssid": [ad["ssid"]] if ad.get("ssid") else [],
            "security": [ad["security"]] if ad.get("security") != "Unknown" else [],
            "primary_channel": [ad["advertised_primary_channel"]] if ad.get("advertised_primary_channel") else [],
            "authentication": ad.get("advertised_authentication", []), "phy": ad.get("advertised_phy", []),
            "country": [ad["country_code"]] if ad.get("country_code") else [], "setup": ad.get("clues", [])
        }
        extra = row["archive_details"]
        for field in ("vendor_element_prefixes", "extension_ids", "security_details"):
            collections_of_facts[field] = extra[field]
        if extra["ap_load"] is not None:
            load = summary.setdefault("ap_reported_load", {"samples": 0})
            load["samples"] += 1
            for key, val in extra["ap_load"].items():
                load[key+"_min"] = min(load.get(key+"_min", val), val)
                load[key+"_max"] = max(load.get(key+"_max", val), val)
            load["first_ms"] = min(load.get("first_ms", row["at"]), row["at"])
            load["last_ms"] = max(load.get("last_ms", row["at"]), row["at"])
        variants = summary.setdefault("broadcast_clues", {})
        for field, values in collections_of_facts.items():
            if not values: continue
            by_value = variants.setdefault(field, {})
            for v in values:
                k = str(v)
                if k not in by_value and len(by_value) >= 32:
                    summary["clue_view_limited"] = True
                    continue
                entry = by_value.setdefault(k, dict(first_ms=row["at"], last_ms=row["at"], samples=0))
                entry["first_ms"] = min(entry["first_ms"], row["at"])
                entry["last_ms"] = max(entry["last_ms"], row["at"])
                entry["samples"] += 1

    def read_legacy(folder, raw_freqs, summarized):
        for log in sorted(folder.glob("[0-9][0-9][0-9][0-9].log")):
            freq = int(log.stem)
            if log.is_symlink() or not log.is_file() or freq in raw_freqs or freq in summarized:
                continue
            row = dict(source=folder.name+"/"+log.name, source_kind="legacy_text",
                       frequency_mhz=freq, samples=0)
            signal_sum = 0
            try:
                with log.open(errors="replace") as lines:
                    for line in lines:
                        item, _ = parse(line, freq)
                        if not item or item["bssid"] != address:
                            continue
                        row["samples"] += 1
                        if item["ssid"]:
                            row["ssid"] = item["ssid"]
                        at, level = item.get("at"), item["rssi"]
                        if at is not None:
                            row["first_heard_ms"] = min(row.get("first_heard_ms", at), at)
                            row["last_heard_ms"] = max(row.get("last_heard_ms", at), at)
                        row["rssi_min"] = min(row.get("rssi_min", level), level)
                        row["rssi_max"] = max(row.get("rssi_max", level), level)
                        signal_sum += level
            except OSError as exc:
                issue(row["source"], str(exc)[:120])
            if row["samples"]:
                row["rssi_avg"] = round(signal_sum / row["samples"], 1)
                result["evidence"].append(row)

    target = bytes.fromhex(address.replace(":", ""))
    for folder in surveys:
        paths = sorted(p for p in folder.glob("[0-9][0-9][0-9][0-9].beacons.pcap")
                       if p.is_file() and not p.is_symlink())
        raw_freqs = {int(p.name[:4]) for p in paths}
        for path in paths:
            freq = int(path.name[:4])
            result["captures_checked"] += 1
            source = folder.name+"/"+path.name
            summary = dict(source=source, frequency_mhz=freq, samples=0, source_kind="raw_beacons", capture_key=capture_key(source),
                           element_counts={}, ssid_states={}, signal_samples=0)
            levels = collections.Counter()
            try:
                for _, row, _ in decoded_pcap(path, freq, target=target):
                    result["raw_frames_checked"] += 1
                    if not row or row["bssid"] != address:
                        continue
                    summary.setdefault("first_frame_offset", row["pcap_offset"])
                    ad, at = row["advertisement"], row["at"]
                    summary["samples"] += 1
                    preserve_clues(summary, row)
                    summary["first_heard_ms"] = min(summary.get("first_heard_ms", at), at)
                    summary["last_heard_ms"] = max(summary.get("last_heard_ms", at), at)
                    if "rssi" in row:
                        levels[row["rssi"]] += 1
                    for tag in ad["element_ids"]:
                        key = str(tag)
                        summary["element_counts"][key] = summary["element_counts"].get(key, 0) + 1
                    ss = ad["ssid_state"]
                    summary["ssid_states"][ss] = summary["ssid_states"].get(ss, 0) + 1
                    remember_advertisement(summary, ad, at, "beacon")
            except (ValueError, OSError) as exc:
                issue(source, str(exc)[:120])
            if summary["samples"]:
                if levels:
                    n = sum(levels.values())
                    summary.update(signal_samples=n, rssi_min=min(levels), rssi_max=max(levels),
                                   rssi_avg=round(sum(v*c for v,c in levels.items())/n, 1))
                result["evidence"].append(summary)
        hold = folder/"wifi-hold.json"
        inventory = folder/"inventory.json"
        if hold.is_file() and not hold.is_symlink():
            saved, is_hold = hold, True
        elif inventory.is_file() and not inventory.is_symlink():
            saved, is_hold = inventory, False
        else:
            read_legacy(folder, raw_freqs, set())
            continue
        summarized = set()
        try:
            with saved.open() as inp:
                doc = json.load(inp)
            rows = doc["observations"] + doc.get("identity_only_observations", [])
            result["summary_surveys_checked"] += 1
            for row in rows:
                if is_hold:
                    if row.get("role") != "advertising_wifi" or row["transmitter"].lower() != address:
                        continue
                    freq = doc["listening_frequency_mhz"]
                    if freq in raw_freqs and address == doc.get("selected_bssid", "").lower():
                        # Raw beacons already counted. Preserve separately heard probe responses.
                        n = row.get("frame_categories", {}).get("probe_response", 0)
                        if n:
                            item = dict(source=folder.name+"/"+saved.name, frequency_mhz=freq, samples=n,
                                        source_kind="hold_probe_responses")
                            if row.get("advertisement_frame") == "probe_response":
                                for key in ("advertisement", "advertisement_at_ms", "advertisement_frame"):
                                    if key in row: item[key] = row[key]
                            response = row.get("probe_response_evidence", {})
                            item.update(response)
                            if not response and item.get("advertisement", {}).get("wps_product"):
                                # Only this explicitly identified response can establish its claims.
                                remember_advertisement(item, item["advertisement"], item["advertisement_at_ms"], "probe_response")
                            result["evidence"].append(item)
                        continue
                else:
                    if row["bssid"].lower() != address: continue
                    freq = row["frequency_mhz"]
                    if freq in raw_freqs: continue
                summarized.add(freq)
                result["evidence"].append(dict(row, source=folder.name+"/"+saved.name, frequency_mhz=freq,
                                               source_kind="hold_summary" if is_hold else "saved_summary"))
        except (KeyError, TypeError, AttributeError, OSError, ValueError) as exc:
            issue(folder.name+"/"+saved.name, str(exc)[:120])
        if not is_hold:
            read_legacy(folder, raw_freqs, summarized)
    for path, name in captures:
        groups = {}
        try:
            with path.open("rb") as stream:
                fmt = pcap_header(stream)
                result["captures_checked"] += 1
                next_position = stream.tell()
                for _, ts, orig, pkt in packet_records(stream, fmt):
                    position, next_position = next_position, stream.tell()
                    result["raw_frames_checked"] += 1
                    off = int.from_bytes(pkt[2:4], "little")
                    if pkt[off+10:off+16] != target or pkt[off:off+1] not in (b"\x80", b"\x50"):
                        continue
                    try:
                        _, rt = radio(pkt)
                    except ValueError:
                        continue
                    freq = rt.get("freq")
                    row, _ = beacon_record(ts, orig, pkt, freq, responses=True, archival=True)
                    if not row: continue
                    group = groups.setdefault(freq, dict(source=name, frequency_mhz=freq, samples=0,
                                              source_kind="archived_pcap", capture_key=capture_key(name), first_frame_offset=position, frame_categories={}))
                    group["samples"] += 1
                    preserve_clues(group, row)
                    at, kind = row["at"], row["frame_kind"]
                    if "rssi" in row:
                        level = row["rssi"]
                        group["signal_samples"] = group.get("signal_samples", 0) + 1
                        group["rssi_sum"] = group.get("rssi_sum", 0) + level
                        group["rssi_min"] = min(group.get("rssi_min",level), level)
                        group["rssi_max"] = max(group.get("rssi_max",level), level)
                    group["first_heard_ms"] = min(group.get("first_heard_ms",at),at)
                    group["last_heard_ms"] = max(group.get("last_heard_ms",at),at)
                    group["frame_categories"][kind] = group["frame_categories"].get(kind,0)+1
                    remember_advertisement(group,row["advertisement"],at,kind)
        except (OSError, ValueError) as exc:
            issue(name,str(exc)[:120])
        for group in groups.values():
            if group.get("signal_samples"):
                group["rssi_avg"] = round(group.pop("rssi_sum") / group["signal_samples"], 1)
            result["evidence"].append(group)
    return result


def dwell_rows(folder, freq):
    raw = folder / f"{freq}.beacons.pcap"
    if raw.is_file() and not raw.is_symlink():
        for _, row, reason in decoded_pcap(raw, freq):
            yield row, reason
    else:
        with (folder / f"{freq}.log").open(errors="replace") as lines:
            for line in lines:
                yield parse(line, freq)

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
        self.raw_offsets = {}
        self.raw_errors = {}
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

    def emit(self, row, reason, folder, offset):
        self.status["frames"] += 1
        if not row:
            self.status["other_frequency" if reason == "other_frequency" else "rejected"] += 1
            return
        if "rssi" not in row:
            self.status["without_rssi"] = self.status.get("without_rssi", 0) + 1
        self.status["beacons"] += 1
        if not row.get("at"):
            self.status["undated"] += 1
            return
        self.status["seq"] += 1
        row.update(seq=self.status["seq"], session=self.status["session"], log_offset=offset, survey=folder.name)
        self.file.write((json.dumps(row, ensure_ascii=True, separators=(",", ":"))+"\n").encode())

    def poll_pcaps(self, folder, final):
        pending = 0
        paths = sorted(folder.glob("[0-9][0-9][0-9][0-9].beacons.pcap"), key=lambda p:p.stat().st_mtime_ns)
        for path in paths:
            if path.is_symlink():
                continue
            freq = int(path.name[:4])
            size = path.stat().st_size
            offset = self.raw_offsets.get(freq, 0)
            if freq not in self.raw_errors and (size > offset or (final and size < 24)):
                try:
                    for n, (end, row, reason) in enumerate(decoded_pcap(path, freq, offset, not final), 1):
                        self.emit(row, reason, folder, row["pcap_offset"] if row else offset)
                        offset = end
                        if not final and n >= 1024:
                            break
                    if size >= 24:
                        offset = max(24, offset)
                except (OSError, ValueError) as e:
                    self.raw_errors[freq] = str(e)[:120]
                self.raw_offsets[freq] = offset
            # A producer can append while we decode; report backlog against the current length.
            pending += max(0, path.stat().st_size-offset)
        if paths:
            self.status.update(decoder="beacon-ie-v1", pending_capture_bytes=pending,
                               decoder_errors=dict(self.raw_errors))
            self.status["frequency_mhz"] = int(paths[-1].name[:4])

    def poll(self, folder, final=False):
        if folder is not None:
            self.status["survey"] = folder.name
            self.poll_pcaps(folder, final)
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
                        self.emit(row, reason, folder, offset)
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
                if not self.raw_offsets:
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
