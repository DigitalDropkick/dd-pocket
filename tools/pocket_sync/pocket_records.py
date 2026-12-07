"""Validate DD Pocket's sealed journals and project paired receiver observations."""
import hashlib
import json
import math
import re
import stat
import zipfile
from collections import Counter
from dataclasses import dataclass, field

SESSION = re.compile(r"(?:[0-9a-f]{32}|[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12})")
NODE = re.compile(r"![0-9a-f]{8}")
MAX_ZIP = 512 * 1024**2
MAX_JOURNAL = 2 * 1024**3
MAX_LINE = 2 * 1024**2


class SyncError(Exception):
    """Operator-readable error without private observation values."""


def encoded(value):
    return json.dumps(value, sort_keys=True, separators=(",", ":"), allow_nan=False)


def unique(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise SyncError("Duplicate JSON field")
        result[key] = value
    return result


def parse_json(line):
    def nonfinite(_):
        raise SyncError("Non-finite JSON value")
    obj = json.loads(line.decode("utf-8"), object_pairs_hook=unique, parse_constant=nonfinite)
    if not isinstance(obj, dict):
        raise SyncError("Expected a JSON object")
    return obj


def digest(path):
    with path.open("rb") as source:
        return hashlib.file_digest(source, "sha256").hexdigest()


def number(v, low, high):
    return type(v) in (int, float) and low <= v <= high and math.isfinite(v)


def timestamp(v):
    return number(v, 0, 1e11) and 0 < v < 1e11


@dataclass
class Survey:
    source: str
    records: int = 1  # Includes the header, as in the original manual count.
    packets: int = 0
    excluded: Counter = field(default_factory=Counter)
    rows: dict = field(default_factory=dict)
    summary: dict = field(default_factory=dict)

    def add(self, row):
        old = self.rows.setdefault(row["ident"], row)
        if old != row:
            raise SyncError("A deterministic identifier has conflicting observations")


def packet_rows(p, session, seq, receiver):
    reported = p.get("receiver_node")
    if reported not in (None, "", receiver):
        raise SyncError("Conflicting packet receiver identity")
    if p.get("class") != "fresh":
        known = {"mqtt", "local", "historical", "cached", "unknown"}
        classification = p.get("class")
        return classification if classification in known else "other class", ()
    if p.get("via_mqtt") is not False:
        return "MQTT or unverified transport origin", ()
    if type(p.get("transport")) is not int or not 1 <= p["transport"] <= 4:
        return "unsupported transport", ()
    if session.get("node") != receiver:
        return "unverified session receiver", ()
    origin = p.get("source")
    if not isinstance(origin, str) or not NODE.fullmatch(origin) or origin == receiver:
        return "local or invalid source", ()
    fix = p.get("observer_gps")
    if (session.get("gps") != 1 or not isinstance(fix, dict)
            or p.get("gps_reason") not in (None, "paired")):
        return "GPS unpaired", ()
    received, arrival, measured = p.get("rx_time"), p.get("time"), fix.get("time")
    if not all(timestamp(t) for t in (received, arrival, measured)):
        return "missing measurement time", ()
    fms, rms, ams = [int(t * 1000) for t in (measured, received, arrival)]
    if abs(fms - rms) > 15000 or not 0 <= ams - fms <= 15000:
        return "stale receiver fix", ()
    if not (number(fix.get("lat"), -90, 90) and number(fix.get("lon"), -180, 180)
            and number(fix.get("accuracy_m"), 0, 1e12)):
        return "invalid receiver fix", ()
    if not number(p.get("rssi"), -160, 0):
        return "missing or invalid link RSSI", ()
    sid = session["id"]
    base = "ddp/" + sid + "/"
    position_id = base + "receiver/" + str(fms)
    position = dict(record_type="observation", ident=position_id, node=receiver, kind="position",
                    observed=measured, measurement_time=measured,
                    measurements=dict(position=dict(latitude=fix["lat"], longitude=fix["lon"]),
                                      accuracy_m=fix["accuracy_m"], survey_id=sid),
                    evidence=dict(kind="position", label="Co-located handset receiver GPS"))
    m = dict(rssi=p["rssi"], survey_id=sid, receiver_position_id=position_id)
    if p.get("snr") is not None:
        if not number(p["snr"], -128, 128):
            raise SyncError("Invalid measured SNR")
        m["snr"] = p["snr"]
    if p.get("packet_id") is not None:
        if type(p["packet_id"]) is not int or not 0 <= p["packet_id"] <= 0xffffffff:
            raise SyncError("Invalid packet ID")
        m["packet_id"] = p["packet_id"]
    if p.get("path") is not None:
        if not isinstance(p["path"], str) or not re.fullmatch(r"[a-z_]{1,48}", p["path"]):
            raise SyncError("Invalid packet path classification")
        m["path"] = p["path"]
    e = dict(transport=p["transport"], via_mqtt=False)
    for key in ("hop_start", "hop_limit", "relay_node", "next_hop"):
        value = p.get(key)
        if value is None:
            continue
        if type(value) is not int or not 0 <= value <= 255:
            raise SyncError("Invalid hop metadata")
        if key in ("next_hop", "relay_node") and value == 0:
            continue  # MeshDeck represents the protocol's unspecified relay byte as absent.
        e[key] = value
    packet = dict(record_type="observation", ident=base+str(seq), node=origin, kind="packet",
                  observed=arrival, measurement_time=received, measurements=m, evidence=e)
    return "", (position, packet)


def read_survey(path, session_id, receiver):
    if path.is_symlink() or not path.is_file() or path.stat().st_size > MAX_ZIP:
        raise SyncError("Invalid archive file or size")
    if not SESSION.fullmatch(session_id) or not NODE.fullmatch(receiver):
        raise SyncError("Invalid session or configured receiver")
    with zipfile.ZipFile(path) as z:
        entries = z.infolist()
        if sorted(i.filename for i in entries) != ["SHA256SUMS", "survey.jsonl"]:
            raise SyncError("Unexpected, duplicate or missing survey ZIP member")
        for i in entries:
            mode = i.external_attr >> 16
            if i.flag_bits & 1 or i.is_dir() or stat.S_IFMT(mode) not in (0, stat.S_IFREG):
                raise SyncError("Unsupported ZIP member")
        if z.getinfo("SHA256SUMS").file_size > 256 or z.getinfo("survey.jsonl").file_size > MAX_JOURNAL:
            raise SyncError("Survey ZIP exceeds size limit")
        checksum = re.fullmatch(rb"([0-9a-f]{64})  survey\.jsonl\n?", z.read("SHA256SUMS"))
        if not checksum:
            raise SyncError("Invalid SHA256SUMS")
        summed = hashlib.sha256()
        with z.open("survey.jsonl") as stream:
            def next_row():
                line = stream.readline(MAX_LINE + 1)
                if not line:
                    return None
                if len(line) > MAX_LINE:
                    raise SyncError("Survey record exceeds size limit")
                summed.update(line)
                return parse_json(line)
            head = next_row() or {}
            source = head.get("source") if head.get("schema") == "dd-pocket-survey-v1" else None
            if head.get("schema") == "dd-pocket-lora-session-v1":
                source = "termux"
            if source not in ("android", "receiver", "termux"):
                raise SyncError("Unsupported survey schema or source")
            s = head.get("session")
            if not isinstance(s, dict) or s.get("id") != session_id:
                raise SyncError("Archive filename and journal session disagree")
            ended = s.get("ended")
            if source == "android":
                millis = s.get("ended_ms")
                ended = millis / 1000 if type(millis) in (float, int) else None
            if not timestamp(ended):
                raise SyncError("Survey has no valid completion time")
            if source != "android" and s.get("node") not in (None, "", receiver):
                raise SyncError("Conflicting session receiver identity")
            survey = Survey(source)
            survey.summary = {"version": 1, "ended": ended, "groups": {"Survey header": {"records": 1}}}
            while (event := next_row()) is not None:
                survey.records += 1
                group, signal = archive_group(source, event)
                stats = survey.summary["groups"].setdefault(group, {"records": 0})
                stats["records"] += 1
                if signal is not None:
                    stats["rssi_count"] = stats.get("rssi_count", 0) + 1
                    stats["rssi_min"] = min(stats.get("rssi_min", signal), signal)
                    stats["rssi_max"] = max(stats.get("rssi_max", signal), signal)
                if source == "android" or event.get("kind") != "packet":
                    continue
                survey.packets += 1
                seq = event.get("seq")
                p = event if source == "termux" else event.get("record")
                if not isinstance(p, dict) or type(seq) is not int or seq < 1:
                    raise SyncError("Malformed receiver event")
                reason, rows = packet_rows(p, s, seq, receiver)
                if reason:
                    survey.excluded[reason] += 1
                for row in rows:
                    survey.add(row)
        if summed.hexdigest().encode() != checksum[1]:
            raise SyncError("Survey journal SHA-256 mismatch")
        return survey


def archive_group(source, event):
    """Aggregate evidence without retaining radio identities, content or coordinates in the visual index."""
    kind = event.get("kind")
    record = event if source == "termux" else event.get("record")
    record = record if isinstance(record, dict) else {}
    if source == "android" and kind == "observation":
        groups = {("Bluetooth LE", "advertisement"): "BLE advertisements",
                  ("Android Wi-Fi", "platform_update"): "Wi-Fi scan updates",
                  ("Android Wi-Fi", "platform_cache"): "Wi-Fi cached rows",
                  ("Bluetooth Classic", "classic_response"): "Bluetooth Classic responses",
                  ("Phone Bluetooth", "local_event"): "Local Bluetooth events"}
        key = (record.get("src"), record.get("class"))
        group = groups.get(key, "Other Android observations") if all(isinstance(x, str) for x in key) else "Other Android observations"
        rssi = record.get("rssi")
        measured = group in ("BLE advertisements", "Wi-Fi scan updates", "Bluetooth Classic responses")
        return group, rssi if measured and number(rssi, -160, 0) else None
    if kind == "packet" and source != "android":
        classification = record.get("class")
        if classification in ("fresh", "local", "mqtt", "historical", "cached"):
            return "LoRa packet · " + classification, None
        return "LoRa packet · unclassified", None
    return {"fix":"Receiver GPS fixes", "receipt":"Collector receipts", "write_health":"Writer health"}.get(kind, "Other journal records"), None
