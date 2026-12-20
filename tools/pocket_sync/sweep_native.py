"""Independently check Sweep's retained native files. Never extract paths or add readings."""

import json
import re
import shutil
import stat
import struct
import tempfile
import zipfile
from collections import Counter, defaultdict
from contextlib import contextmanager

from reanalyze import digest

SOURCE = "Native Wi-Fi"
MIB = 1024**2
MAX_GROUP = 4096 * MIB
MAX_TOTAL = 65536 * MIB
MAX_METADATA = 256 * 1024
CHANNELS = (2412, 2427, 2437, 2462, 5180, 5200, 5220, 5240, 5745, 5765, 5785, 5805)
MEMBER = re.compile(
    r"SHA256SUMS|session\.json|collector\.log|coverage\.csv|inventory\.(?:csv|json)|"
    r"recovery\.json|[0-9]{4}\.(?:log|tune\.txt|dwell\.json|beacons\.pcap)"
)
REFERENCE = re.compile(r"([^/]+)/([0-9]{4})\.beacons\.pcap@([0-9]{1,18})")
# Never use a value supplied by an archive as a public report key.
STATES = {
    "complete": "complete",
    "insufficient_observations": "empty",
    "cancelled": "cancelled",
    "cancelled_before_entry": "cancelled",
    "interrupted": "interrupted",
    "partial": "partial",
    "blocked": "failed",
    "recovery_unverified": "failed",
    "stopped_without_recovery_receipt": "failed",
}


@contextmanager
def checked_zip(stream, *, nested=False):
    # Bound central-directory allocation *before* ZipFile enumerates members,
    # using the same end record (including ZIP64) as Python's ZIP reader.
    end = zipfile._EndRecData(stream)
    limit = 128 if nested else 8192
    if not end or end[zipfile._ECD_ENTRIES_TOTAL] > limit or end[zipfile._ECD_SIZE] > limit * 512:
        raise ValueError("Missing or excessive ZIP directory")
    with zipfile.ZipFile(stream) as z:
        entries = z.infolist()
        if (
            len(entries) > limit
            or len(entries) != len(set(z.namelist()))
            or sum(entry.file_size for entry in entries) > (MAX_GROUP if nested else MAX_TOTAL)
        ):
            raise ValueError("Duplicate members or excessive ZIP size")
        for entry in entries:
            if (
                entry.orig_filename != entry.filename
                or stat.S_IFMT(entry.external_attr >> 16) not in (0, stat.S_IFREG)
                or entry.flag_bits & 1
                or entry.compress_type not in (zipfile.ZIP_DEFLATED, zipfile.ZIP_STORED)
                or nested
                and not MEMBER.fullmatch(entry.filename)
                or entry.filename.startswith("native/")
                and entry.file_size > MAX_GROUP
                or entry.filename in ("ownership.jsonl", "native-receipts.jsonl")
                and entry.file_size > 32 * MIB
            ):
                raise ValueError("Unsupported ZIP member")
        yield z


def metadata(z, name):
    if z.getinfo(name).file_size > MAX_METADATA:
        raise ValueError("Excessive native metadata")
    return z.read(name)


def document(z, name):
    def unique(entries):
        obj = dict(entries)
        if len(obj) != len(entries):
            raise ValueError("Duplicate native metadata keys")
        return obj

    value = json.loads(metadata(z, name), object_pairs_hook=unique)
    if not isinstance(value, dict):
        raise TypeError("Invalid native metadata")
    return value


def verify_inner(z):
    hashes = {}
    for line in metadata(z, "SHA256SUMS").decode("ascii").splitlines():
        value, name = line.split("  ", 1)
        if name in hashes or not re.fullmatch(r"[a-f0-9]{64}", value):
            raise ValueError("Invalid native checksums")
        hashes[name] = value
    if set(hashes) != set(z.namelist()) - {"SHA256SUMS"} or "session.json" not in hashes:
        raise ValueError("Incomplete native checksums")
    for name, expected in hashes.items():
        with z.open(name) as src:  # Reading to EOF also checks this member's CRC.
            if digest(src) != expected:
                raise ValueError("Native checksum mismatch")
    return hashes


def timing(z, session, receipt, issues):
    """Check the requested custom profile against both sources of measured dwell."""
    profile = session.get("profile", "")
    times = profile.split("-")
    if (
        len(times) != len(CHANNELS) + 1
        or times[0] != "custom"
        or not all(re.fullmatch(r"0|[1-9][0-9]{0,2}", s) for s in times[1:])
    ):
        # Older fixed profiles lack these measured receipts.
        issues.add("timing_unavailable")
        return {}
    plan = {freq: int(s) for freq, s in zip(CHANNELS, times[1:]) if int(s)}
    if (
        not plan
        or any(not 5 <= s <= 900 for s in plan.values())
        or sum(plan.values()) > 7200
        or session.get("planned") != len(plan)
        or session.get("requested_seconds") != sum(plan.values())
    ):
        issues.add("plan_disagreement")

    def channels(obj):
        rows = obj.get("channel_plan", [])
        indexed = {row["frequency_mhz"]: row for row in rows}
        if (
            len(indexed) != len(rows)
            or {f: r.get("requested_seconds") for f, r in indexed.items()} != plan
        ):
            issues.add("plan_disagreement")
        return indexed

    channels(session)
    measured = channels(receipt)
    dwells = {int(name[:4]) for name in z.namelist() if name.endswith(".dwell.json")}
    if dwells != set(plan):
        issues.add("missing_or_extra_dwells")
    results = {}
    for f in dwells:
        dwell = document(z, f"{f:04d}.dwell.json")
        keys = ("frequency_mhz", "requested_seconds", "started_ms", "listening_ms")
        if (
            f not in plan
            or dwell.get("frequency_mhz") != f
            or dwell.get("state") != "complete"
            or dwell.get("requested_seconds") != plan[f]
            or not all(type(dwell.get(k)) is int for k in keys)
            or dwell["started_ms"] <= 0
            or dwell["listening_ms"] < plan[f] * 1000
            or any(dwell.get(k) != measured.get(f, {}).get(k) for k in (*keys, "state"))
        ):
            issues.add("short_or_unverified_dwell")
        else:
            results[f] = {k: dwell[k] for k in keys}
    return results


# Inspect the recorded bytes independently of the Termux producer. Match journal
# references only to packet boundaries, never to arbitrary offsets inside a frame.
MAGIC = {
    b"\xd4\xc3\xb2\xa1": ("<", 10**6),
    b"\xa1\xb2\xc3\xd4": (">", 10**6),
    b"\x4d\x3c\xb2\xa1": ("<", 10**9),
    b"\xa1\xb2\x3c\x4d": (">", 10**9),
}


def beacon_measurement(packet, mhz, original):
    if len(packet) < 8 or packet[0]:
        return None
    size, bitmap = struct.unpack_from("<HI", packet, 2)
    if size < 8 or size + 36 > len(packet) or not bitmap & 8:
        return None
    pos = 8
    while packet[pos - 1] & 128:
        pos += 4
        if pos > size:
            return None
    if bitmap & 1:  # TSFT is 8-byte aligned.
        pos = (pos + 7) // 8 * 8 + 8
    flags = 0
    if bitmap & 2:
        if pos >= size or packet[pos] & 0x40:  # bad FCS
            return None
        flags = packet[pos]
        pos += 1
    pos += bool(bitmap & 4)
    pos += pos % 2
    if flags & 0x10 and original - 4 < size + 36:
        return None  # A retained FCS is not part of the fixed beacon header.
    frame = packet[size : size + 36]
    address = frame[16:22]
    if (
        pos + 4 > size
        or int.from_bytes(packet[pos : pos + 2], "little") != mhz
        or frame[0] != 0x80
        or frame[1] & 0x43
        or frame[10:16] != address
        or address[0] & 1
        or not any(address)
    ):
        return None
    pos += 4 + (2 if bitmap & 16 else 0)  # channel and optional FHSS
    if pos + bool(bitmap & 32) + bool(bitmap & 64) > size:
        return None
    signal = struct.unpack_from("b", packet, pos)[0] if bitmap & 32 else None
    pos += bool(bitmap & 32)
    noise = struct.unpack_from("b", packet, pos)[0] if bitmap & 64 else None
    return (
        address,
        signal if signal is not None and -127 <= signal <= 0 else None,
        noise if noise is not None and noise <= 0 else None,
    )


def check_pcap(stream, mhz, survey, references, issues):
    total = eligible = matched = 0
    expected = next(references, None)
    try:
        endian, scale = MAGIC[stream.read(4)]
        major, minor, _, _, snap, link = struct.unpack(endian + "HHIIII", stream.read(20))
        if (major, minor, link & 0xFFFF) != (2, 4, 127) or not 1 <= snap <= 16 * MIB:
            raise ValueError
        while True:
            pos = stream.tell()
            header = stream.read(16)
            if not header:
                break
            sec, sub, length, original = struct.unpack(endian + "IIII", header)
            if sub >= scale or not 0 < length <= min(original, snap):
                raise ValueError
            packet = stream.read(length)
            if len(packet) != length:
                raise ValueError
            total += 1
            ms = sec * 1000 + sub * 1000 // scale
            observed = beacon_measurement(packet, mhz, original)
            if observed and ms:
                eligible += 1
            while expected and expected[0] < pos:
                expected = next(references, None)
            if expected and expected[0] == pos:
                _, at, address, folder, signal, noise = expected
                if (
                    folder == survey
                    and ms
                    and abs(at - ms) <= 1
                    and observed == (address, signal, noise)
                ):
                    matched += 1
                expected = next(references, None)
    except (struct.error, ValueError, KeyError):
        # A cancelled capture may have retained an incomplete file. Preserve
        # both the valid prefix and the fact that the PCAP cannot be certified.
        issues.add("invalid_pcap")
    if eligible != matched:
        issues.add("unmatched_capture")
    return total, matched


class NativeAudit:
    """Join retained frames to the journal in a disposable, disk-backed offset index."""

    def __init__(self, owners, db):
        self.owners = owners
        self.db = db
        self.groups = {s for s, source in owners.items() if source == SOURCE}
        self.receipts = defaultdict(dict)
        self.rows = Counter()
        self.last_seq = Counter()
        self.db.execute(
            "CREATE TABLE refs(sid, mhz, pos, at, address, folder, signal, noise, "
            "PRIMARY KEY(sid,mhz,pos)) WITHOUT ROWID"
        )

    def claim(self, sid):
        if sid not in self.owners or self.owners[sid] not in (SOURCE, None):
            raise ValueError("Unowned native evidence")
        self.groups.add(sid)

    def receipt(self, item):
        kind, _, sid = item["name"].partition("/")
        self.claim(sid)
        row = item["row"]
        if (
            kind not in ("beacon-complete", "beacon-offset", "sweep-native")
            or kind in self.receipts[sid]
            or not isinstance(row, dict)
            or row.get("id", sid) != sid
            or row.get("session", sid) != sid
        ):
            raise ValueError("Invalid native receipt")
        self.receipts[sid][kind] = row

    def observation(self, sid, raw):
        self.claim(sid)
        self.rows[sid] += 1
        sequence = raw["key"].removeprefix(sid + "/")
        if sequence == raw["key"] or not re.fullmatch(r"[1-9][0-9]{0,17}", sequence):
            return
        self.last_seq[sid] = max(self.last_seq[sid], int(sequence))
        ref = REFERENCE.fullmatch(raw.get("raw_ref", ""))
        addr = raw.get("addr", "")
        if not ref or not re.fullmatch(r"[0-9a-fA-F]{2}(?::[0-9a-fA-F]{2}){5}", addr):
            return  # Earlier journals referenced log lines instead of packet bytes.
        folder, mhz, pos = ref.groups()
        if (
            raw.get("survey") != folder
            or raw.get("mhz") != int(mhz)
            or raw.get("class") != "beacon"
        ):
            return
        if any(k in raw and type(raw[k]) is not int for k in ("rssi", "noise_dbm")):
            return
        # A second reference to one frame cannot count twice.
        self.db.execute(
            "INSERT OR IGNORE INTO refs VALUES (?,?,?,?,?,?,?,?)",
            (
                sid,
                int(mhz),
                int(pos),
                raw["at"],
                bytes.fromhex(addr.replace(":", "")),
                folder,
                raw.get("rssi"),
                raw.get("noise_dbm"),
            ),
        )

    def check_group(self, z, sid, issues):
        hashes = verify_inner(z)
        session = document(z, "session.json")
        if session.get("id") != sid or not isinstance(session.get("state"), str):
            raise ValueError("Invalid native session")
        state = STATES.get(session["state"], "unknown")
        receipts = self.receipts[sid]
        receipt = receipts.get("sweep-native", {})
        completion = receipts.get("beacon-complete", {})
        offset = receipts.get("beacon-offset", {})
        survey = session.get("survey")
        if (
            not survey
            or receipt.get("id") != sid
            or receipt.get("originals") != "available"
            or any(receipt.get(k) != session.get(k) for k in ("state", "survey", "profile"))
        ):
            issues.add("publication_unconfirmed")
        if (
            "recovery.json" not in hashes
            or any(
                obj.get("recovery", {}).get("outcome") != "verified" for obj in (receipt, session)
            )
            or document(z, "recovery.json").get("outcome") != "verified"
        ):
            issues.add("recovery_unconfirmed")
        dwells = timing(z, session, receipt, issues)
        captures = []
        for name in sorted(hashes):
            if not name.endswith(".beacons.pcap"):
                continue
            mhz = int(name[:4])
            refs = self.db.execute(
                "SELECT pos,at,address,folder,signal,noise FROM refs WHERE sid=? AND mhz=? ORDER BY pos",
                (sid, mhz),
            )
            with z.open(name) as stream:
                records, matched = check_pcap(stream, mhz, survey, refs, issues)
            captures.append(
                {
                    "member": name,
                    "sha256": hashes[name],
                    "records": records,
                    "matched": matched,
                    "dwell": dwells.get(mhz),
                }
            )
        if not captures:
            issues.add("no_pcaps")
        if len(dwells) != len(captures) or any(not c["dwell"] for c in captures):
            issues.add("capture_timing_unconfirmed")
        packets = sum(c["records"] for c in captures)
        if (
            completion.get("session") != sid
            or completion.get("survey") != survey
            or completion.get("state") != session["state"]
            or completion.get("frames") != packets
            or self.last_seq[sid] != self.rows[sid]
            or completion.get("seq") != self.rows[sid]
            or offset.get("seq") != self.rows[sid]
            or type(offset.get("bytes")) is not int
            or offset["bytes"] <= 0
            or completion.get("committed_bytes") != offset["bytes"]
        ):
            issues.add("journal_unconfirmed")
        return state, captures

    def verify(self, outer, checks, archive_sha, out):
        for name in checks:
            if name.startswith("native/"):
                self.claim(name[7:-4])
        totals = Counter(
            sessions=len(self.groups),
            checked_archives=0,
            verified_complete=0,
            journal_rows=0,
            matched_rows=0,
            pcap_files=0,
            pcap_records=0,
            timed_channels=0,
        )
        gaps, states = Counter(), Counter()
        remaining = MAX_TOTAL
        for sid in sorted(self.groups):
            name = f"native/{sid}.zip"
            issues = set()
            if self.owners[sid] != SOURCE:
                issues.add("owner_source_unconfirmed")
            if name in checks:
                # The nested central directory needs seekable storage. Keep at most
                # one anonymous private file open and never materialize member paths.
                with tempfile.TemporaryFile() as tmp:
                    with outer.open(name) as src:
                        shutil.copyfileobj(src, tmp, length=MIB)
                    with checked_zip(tmp, nested=True) as z:
                        remaining -= sum(member.file_size for member in z.infolist())
                        if remaining < 0:
                            raise ValueError("Excessive total native data")
                        state, captures = self.check_group(z, sid, issues)
                totals["checked_archives"] += 1
            else:
                state, captures = "missing", []
                issues.add("missing_archive")
            matched = sum(c["matched"] for c in captures)
            if not matched:
                issues.add("no_verified_frames")
            if matched != self.rows[sid]:
                issues.add("unmatched_journal")
            states[state] += 1
            gaps.update(issues)
            totals["verified_complete"] += int(state == "complete" and not issues)
            totals["journal_rows"] += self.rows[sid]
            totals["matched_rows"] += matched
            totals["pcap_files"] += len(captures)
            totals["pcap_records"] += sum(c["records"] for c in captures)
            totals["timed_channels"] += sum(bool(c["dwell"]) for c in captures)
            if out:
                detail = {
                    "archive_sha256": archive_sha,
                    "session": sid,
                    "member": name,
                    "sha256": checks.get(name),
                    "state": state,
                    "issues": sorted(issues),
                    "journal_rows": self.rows[sid],
                    "captures": captures,
                }
                out.write(json.dumps(detail, allow_nan=False) + "\n")
        return dict(totals, session_states=states, issues=gaps)
