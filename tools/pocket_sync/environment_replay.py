"""Private, read-only evidence replay with an optional append-only projection in a staging index."""

import argparse
import collections
import shutil
import tempfile
import json
import os
import re
import sys
import zipfile
from pathlib import Path

import history_store as store
import sweep_native
import sweep_audit
from history_pull import sealed_dwell
from pocket_sync import write_atomic
from reanalyze import checked_archive, digest, records, verify_members

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "scripts"))
import dd_beacon
from dd_wifi_frames import ADMISSION_VERSION, LOAD_VERSION, TYPE_VERSION, packet_records, pcap_header

SCHEMA = """
CREATE TABLE IF NOT EXISTS environment_fact(
 ident INTEGER NOT NULL, revision TEXT NOT NULL, artifact TEXT NOT NULL,
 signature TEXT NOT NULL, body TEXT NOT NULL,
 PRIMARY KEY(ident,revision,artifact));
CREATE TABLE IF NOT EXISTS environment_file(
 artifact TEXT NOT NULL, installation TEXT NOT NULL, session TEXT NOT NULL,
 name TEXT NOT NULL, digest TEXT NOT NULL, bytes INTEGER NOT NULL,
 PRIMARY KEY(artifact,installation,session,name));
"""
ELEMENTS_VERSION = "beacon-elements/1"
MAX_BUNDLE = 512 * 1024 * 1024
REFERENCE = re.compile(r"([^/]+)/([0-9]{4})\.beacons\.pcap@([0-9]{1,18})")


def verified_file(z, member, checks):
    if member not in checks:
        raise ValueError("Attachment not in checksum manifest")
    return checks[member], z.getinfo(member).file_size


def load_from_row(row):
    """Presence in an IE list alone cannot recover even a single numeric field."""
    ad = row.get("advertisement") or {}
    return ad.get("bss_load") or {"state": "summary", "version": LOAD_VERSION}


def reference(rec):
    raw = store.original(rec)
    ref = REFERENCE.fullmatch(raw.get("raw_ref") or "")
    if not ref:
        return None
    session = rec.get("original_session_id")
    survey, mhz, offset = ref.groups()
    if (
        not session
        or raw.get("session") != session
        or survey != raw.get("survey")
        or int(mhz) != raw.get("mhz")
    ):
        raise ValueError("Conflicting session, survey or channel reference")
    return session, survey, int(mhz), int(offset)


def match(rec, observed):
    raw = store.original(rec)
    if not observed or (
        observed.get("frame_kind") != "beacon"
        or observed.get("mhz") != raw.get("mhz")
        or observed["bssid"].upper() != raw.get("addr", "").upper()
        or type(raw.get("at")) is not int
        or type(raw.get("rssi")) is not int
        or rec.get("journal_time_ms") != raw["at"]
        or observed.get("at") != raw.get("at")
        or observed.get("rssi") != raw.get("rssi")
    ):
        raise ValueError("Referenced beacon disagrees with journal")


def timing(bundle, entry, hz, checks):
    """Only completed, independently checksummed holds matching the receiver receipt."""
    name = f"{hz}.dwell.json"
    if name not in entry["files"]:
        return {"coverage": "timing unavailable", "measured_dwell_ms": None}
    path = "beacons/" + entry["id"] + "/" + name
    _, size = verified_file(bundle, path, checks)
    if size > 8192:
        raise ValueError("Oversize dwell receipt")
    data = bundle.read(path)
    if not sealed_dwell(name, data):
        raise ValueError("Unsealed dwell receipt")
    row = json.loads(data)
    receipts = [
        r for r in entry.get("channel_plan", []) if r.get("frequency_mhz") == hz
    ]
    if len(receipts) != 1 or any(
        type(receipts[0].get(k)) is not type(row[k]) or receipts[0][k] != row[k]
        for k in row
    ):
        return {"coverage": "unverified timing", "measured_dwell_ms": None}
    duration = row["listening_ms"]
    complete = (
        row["state"] == "complete" and duration >= row["requested_seconds"] * 1000
    )
    return {
        "coverage": "complete" if complete else "interrupted or short",
        "measured_dwell_ms": duration,
        "requested_seconds": row["requested_seconds"],
        "started_ms": row.get("started_ms"),
        "receipt_sha256": checks[path],
    }


class SessionFiles:
    """Map an independently verified Sweep member to the existing per-session file reader."""

    def __init__(self, bundle, sid):
        self.bundle = bundle
        self.prefix = f"beacons/{sid}/"
        checked = sweep_native.verify_inner(bundle)
        self.checks = {self.prefix + name: sha for name, sha in checked.items()}
        meta = sweep_native.document(bundle, "session.json")
        if meta.get("id") != sid or not re.fullmatch(r"[A-Za-z0-9_-]{1,96}", meta.get("survey", "")):
            raise ValueError("Inconsistent native session reference")
        self.entries = [dict(kind="beacons", session_id=sid, title=meta["survey"], id=sid,
                             files=list(checked), channel_plan=meta.get("channel_plan", []))]

    def file(self, member):
        if not member.startswith(self.prefix) or member not in self.checks:
            raise ValueError("Unverified native member")
        return member.removeprefix(self.prefix)

    def getinfo(self, name):
        return self.bundle.getinfo(self.file(name))

    def open(self, name):
        return self.bundle.open(self.file(name))

    def read(self, name):
        return self.bundle.read(self.file(name))


def source_files(outer, checks, owners):
    """Stream each archive through an unnamed local file. Never expand paths to disk."""
    for name in sorted(checks):
        selected = re.fullmatch(r"native/([a-f0-9]{32})\.zip", name)
        if name.startswith("native/") and (
            not selected or owners.get(selected[1]) != sweep_native.SOURCE
        ):
            raise ValueError("Native bundle outside verified source scope")
        if not selected and name != "termux/results.zip":
            continue
        limit = sweep_native.MAX_GROUP if selected else MAX_BUNDLE
        if outer.getinfo(name).file_size > limit:
            raise ValueError("Excessive native bundle")
        with tempfile.TemporaryFile() as f:
            with outer.open(name) as stream:
                shutil.copyfileobj(stream, f)
            f.seek(0)
            if selected:
                with sweep_native.checked_zip(f, nested=True) as bundle:
                    yield SessionFiles(bundle, selected[1])
            else:
                with zipfile.ZipFile(f) as bundle:
                    yield bundle


def sweep_originals(outer, db, manifest, owners):
    """Join v1 Sweep rows only by an exact, unique original in a single installation."""
    indices = {}
    if db is not None:
        installs = [r[0] for r in db.execute("SELECT DISTINCT installation FROM reading")]
        for sid, source in owners.items():
            if source != "Native Wi-Fi":
                continue
            index = indices[sid] = {}
            for inst in installs:
                for cursor, signature in db.execute(
                    "SELECT cursor,signature FROM reading WHERE installation=? AND session=? "
                    "AND source='Native Wi-Fi'", (inst, sid)
                ):
                    if signature in index:
                        raise ValueError("Ambiguous station match")
                    index[signature] = inst, cursor
    count = 0
    for item in sweep_audit.lines(outer, "observations.jsonl"):
        count += 1
        if item.get("src") != "Native Wi-Fi":
            continue
        _, signature, rec = sweep_audit.reading(item, True)
        sid = rec["original_session_id"]
        if owners.get(sid) != rec["source"]:
            raise ValueError("Missing native ownership")
        if db is not None:
            if signature not in indices[sid]:
                raise ValueError("No exact station match for Sweep original")
            inst, seq = indices[sid][signature]
            if manifest.setdefault("installation_id", inst) != inst:
                raise ValueError("Multiple installations match Sweep")
            rec.update(record_id=f"{inst}/{seq}", cursor=seq)
        yield rec
    if count != manifest["counts"]["observations"]:
        raise ValueError("Original observation count mismatch")


def verified_frames(bundle, references):
    """The file list, capture title, session, absolute PCAP offset and radio facts must agree."""
    if isinstance(bundle,SessionFiles):
        checks, entries = bundle.checks, bundle.entries
    else:
        if (
            len(bundle.infolist()) > 10000
            or sum(f.file_size for f in bundle.infolist()) > MAX_BUNDLE
        ):
            raise ValueError("Excessive native archive")
        checks = verify_members(bundle)
        manifest = json.loads(bundle.read("manifest.json"))
        if manifest.get("schema") != "dd-pocket-retained-results-v1":
            raise ValueError("Unexpected native bundle schema")
        entries = manifest["entries"]
    used = set()
    for entry in entries:
        if entry["kind"] != "beacons":
            continue
        if not re.fullmatch("[0-9a-f]{32}", entry["id"]):
            raise ValueError("Invalid native member ID")
        for name in entry["files"]:
            parsed = re.fullmatch(r"([0-9]{4})\.beacons\.pcap", name)
            if not parsed:
                continue
            hz = int(parsed[1])
            if not entry.get("session_id"):
                # Older offline material has no trustworthy installation/session join.
                continue
            key = entry["session_id"], entry["title"], hz
            if key in used:
                raise ValueError("Ambiguous native capture")
            used.add(key)
            path = "beacons/" + entry["id"] + "/" + name
            checksum, size = verified_file(bundle, path, checks)
            measured = timing(bundle, entry, hz, checks)
            expected = references.get(key, {})
            first = last = None
            eligible = 0
            matches = []
            with bundle.open(path) as stream:
                fmt = pcap_header(stream)
                offset = stream.tell()
                for _, ts, original, packet in packet_records(stream, fmt):
                    value, _ = dd_beacon.beacon_record(ts, original, packet, hz)
                    if value:
                        eligible += 1
                        if first is None:
                            first = value["at"]
                        last = value["at"]
                    if offset in expected:
                        rec = expected[offset]
                        match(rec, value)
                        start, radio = dd_beacon.radio(packet)
                        frame, complete = dd_beacon.frame_body(packet, start, original, radio.get("flags", 0))
                        fact = {
                            "elements": {
                                "hex": frame[36:].hex(),
                                "offset": start + 36,
                                "complete": complete and value["advertisement"]["information_elements_complete"],
                                "frame_sha256": store.sha(packet),
                                "stored": len(packet),
                                "reported": original,
                            },
                            "load": load_from_row(value),
                            "wps_type": value["advertisement"]["wps_type"],
                            "association_policy": value["advertisement"]["association_policy"],
                            "pcap_sha256": checksum,
                            "offset": offset,
                            "frequency_mhz": hz,
                            "measurement_ms": value["at"],
                            "member": path,
                        }
                        if "neighbor_report" in value["advertisement"]:
                            fact["neighbor_report"] = value["advertisement"][
                                "neighbor_report"
                            ]
                        matches.append((rec, fact))
                    offset = stream.tell()
            if len(matches) != len(expected):
                raise ValueError("Missing original offset")
            for _, fact in matches:
                start = measured.get("started_ms")
                if (
                    start
                    and not start
                    <= fact["measurement_ms"]
                    < start + measured["measured_dwell_ms"]
                ):
                    fact["hold"] = {**measured, "coverage": "outside receipt"}
                else:
                    fact["hold"] = measured
            yield key, path, checksum, size, eligible, first, last, matches, measured


def ingest(db, artifact, inst, session, path, checksum, size, matches):
    added = collections.Counter()
    with db:
        db.execute(
            "INSERT OR IGNORE INTO environment_file VALUES(?,?,?,?,?,?)",
            (artifact, inst, session, path, checksum, size),
        )
        existing = db.execute(
            "SELECT digest,bytes FROM environment_file WHERE artifact=? "
            "AND installation=? AND session=? AND name=?",
            (artifact, inst, session, path),
        ).fetchone()
        if tuple(existing) != (checksum, size):
            raise ValueError("Contradictory PCAP link")
        for rec, fact in matches:
            row = store.unpack(rec)
            saved = db.execute(
                "SELECT id,signature FROM reading WHERE installation=? AND cursor=?",
                row[:2],
            ).fetchone()
            if not saved or row[-1] != saved[1] or row[0] != inst or row[4] != session:
                raise ValueError("Original index mismatch")
            # Preserve the exact bytes of the previous load projection. Independent
            # revisions allow old and new readers to coexist on the same index.
            load = {k: v for k, v in fact.items() if k not in ("wps_type","association_policy","elements")}
            claim = {k: fact[k] for k in (
                "pcap_sha256", "offset", "frequency_mhz", "measurement_ms", "member", "wps_type"
            )}
            policy = {k: fact[k] for k in (
                "pcap_sha256", "offset", "frequency_mhz", "measurement_ms", "member", "association_policy"
            )}
            fields = {k: fact[k] for k in (
                "pcap_sha256", "offset", "frequency_mhz", "measurement_ms", "member", "elements"
            )}
            for revision, body in ((LOAD_VERSION, load), (TYPE_VERSION, claim), (ADMISSION_VERSION, policy),
                                   (ELEMENTS_VERSION, fields)):
                key = (saved[0], revision, artifact)
                content = json.dumps(body, sort_keys=True, separators=(",", ":"))
                old = db.execute(
                    "SELECT signature,body FROM environment_fact WHERE ident=? AND revision=? AND artifact=?",
                    key,
                ).fetchone()
                if old is None:
                    db.execute(
                        "INSERT INTO environment_fact VALUES(?,?,?,?,?)",
                        (*key, saved[1], content),
                    )
                    added[revision] += 1
                elif tuple(old) != (saved[1], content):
                    raise ValueError("Version collision or changed evidence")
    return added


def native_metadata(db, bundle, inst, joined, result):
    """Publish only the existing station metadata allowlist, following a proven PCAP link."""
    if not joined:
        return
    folder = Path(db.execute("PRAGMA database_list").fetchone()[2]).parent / "native"
    if folder.is_symlink() or folder.parent.stat().st_mode & 0o077:
        raise ValueError("Private native metadata directory required")
    folder.mkdir(mode=0o700, exist_ok=True)
    if folder.stat().st_mode & 0o077:
        raise ValueError("Private native metadata directory required")
    reports = {"coverage.csv", "inventory.json", "recovery.json", "wifi-hold.json"}
    # verify_members ran in verified_frames before any keys were joined.
    entries = bundle.entries if isinstance(bundle, SessionFiles) else json.loads(bundle.read("manifest.json"))["entries"]
    for entry in entries:
        capture = entry.get("title")
        if (
            entry["kind"] != "beacons"
            or (entry.get("session_id"), capture, entry["id"]) not in joined
        ):
            continue
        if not re.fullmatch(r"[A-Za-z0-9_-]{1,96}", capture):
            raise ValueError("Invalid native report reference")
        for name in entry["files"]:
            dwell = bool(re.fullmatch(r"[0-9]{4}\.dwell\.json", name))
            if name not in reports and not dwell:
                continue
            source = "beacons/" + entry["id"] + "/" + name
            if bundle.getinfo(source).file_size > (4096 if dwell else 8388608):
                raise ValueError("Oversize native report")
            data = bundle.read(source)
            if dwell and not sealed_dwell(name, data):
                continue
            if name.endswith(".json"):
                json.loads(data)
            sig = store.sha(data)
            before = db.execute(
                "SELECT digest,bytes FROM native_file WHERE installation=? AND capture=? AND name=?",
                (inst, capture, name),
            ).fetchone()
            if before and tuple(before) != (sig, len(data)):
                result["metadata_conflicts"] += 1
                continue
            dest = folder / sig
            if dest.is_symlink():
                raise ValueError("Refuse linked metadata target")
            if not dest.exists():
                write_atomic(dest, data)
            if dest.stat().st_size != len(data) or store.sha(dest.read_bytes()) != sig:
                raise ValueError("Native metadata readback failed")
            with db:
                result["metadata_added"] += db.execute(
                    "INSERT OR IGNORE INTO native_file VALUES(?,?,?,?,?)",
                    (inst, capture, name, sig, len(data)),
                ).rowcount
                # The private parent archive already has a checked digest in artifact.
                db.execute(
                    "INSERT OR IGNORE INTO artifact VALUES(?,?,?,?,?)",
                    (
                        sig,
                        str(dest),
                        "native metadata",
                        None,
                        int(dest.stat().st_mtime * 1000),
                    ),
                )
            result["metadata_verified"] += 1


def replay(path, expected, db=None):
    result = collections.Counter()
    states = collections.Counter()
    types = collections.Counter()
    type_addresses = collections.defaultdict(set)
    addresses, reporters = set(), set()
    values = collections.defaultdict(set)
    seen = collections.defaultdict(dict)
    holds = []
    with Path(path).open("rb") as src:
        if not expected or digest(src) != expected:
            raise ValueError("Original ZIP SHA-256 mismatch")
        src.seek(0)
        with zipfile.ZipFile(src) as outer:
            if "observations.jsonl" in outer.namelist():
                manifest, checks, owners, _ = sweep_audit.header(outer)
                stream = sweep_originals(outer, db, manifest, owners)
                result["journal"] = manifest["counts"]["observations"] + manifest["counts"]["receiver_events"]
                is_sweep = True
            else:
                checks, manifest, continuity = checked_archive(outer)
                if not continuity or not continuity.private:
                    raise ValueError("Private evidence required")
                stream = records(outer, checks, continuity)
                owners = continuity.run.members if continuity.run else {}
                is_sweep = False
            for rec in stream:
                if not is_sweep:
                    result["journal"] += 1
                if (
                    rec.get("source") != "Native Wi-Fi"
                    or rec.get("kind") != "observation"
                ):
                    continue
                raw = store.original(rec)
                if raw.get("class") != "beacon":
                    continue
                result["beacons"] += 1
                ref = reference(rec)
                if ref is None:
                    continue
                if ref[3] in seen[ref[:3]]:
                    raise ValueError("Duplicate journal reference to one beacon")
                seen[ref[:3]][ref[3]] = rec
            if db is not None:
                db.executescript(SCHEMA)
            for bundle in source_files(outer, checks, owners):
                joined = set()
                for (
                    key,
                    member,
                    sha,
                    size,
                    eligible,
                    first,
                    last,
                    matches,
                    measured,
                ) in verified_frames(bundle, seen):
                    result["pcaps"] += 1
                    result["eligible"] += eligible
                    result["matched"] += len(matches)
                    if db is not None and matches:
                        joined.add((key[0], key[1], member.split("/")[1]))
                        added = ingest(
                            db,
                            expected,
                            manifest["installation_id"],
                            key[0],
                            member,
                            sha,
                            size,
                            matches,
                        )
                        result["added"] += added[LOAD_VERSION]
                        result["types_added"] += added[TYPE_VERSION]
                        result["policies_added"] += added[ADMISSION_VERSION]
                        result["element_lists_added"] += added[ELEMENTS_VERSION]
                    channel_values = set()
                    for rec, fact in matches:
                        addr = store.original(rec)["addr"].upper()
                        addresses.add(addr)
                        claim = fact["wps_type"]
                        label = claim.get("label", claim["state"])
                        types[label] += 1
                        type_addresses[addr].add(label)
                        load = fact["load"]
                        states[load["state"]] += 1
                        if load["state"] == "reported":
                            reporters.add(addr)
                            item = (
                                load["stations"],
                                load["utilization_255"],
                                load["admission_32us_per_s"],
                            )
                            values[(key, addr)].add(item)
                            channel_values.add(item)
                    holds.append(
                        {
                            "mhz": key[2],
                            "matched": len(matches),
                            "distinct_load_values": len(channel_values),
                            "observed_span_ms": last - first
                            if first is not None and last >= first
                            else None,
                            **{
                                k: v
                                for k, v in measured.items()
                                if k not in ("started_ms", "receipt_sha256")
                            },
                        }
                    )
                if db is not None and joined:
                    native_metadata(
                        db, bundle, manifest["installation_id"], joined, result
                    )
    result["summary_only"] = result["beacons"] - result["matched"]
    return {
        "revision": LOAD_VERSION,
        "counts": dict(result),
        "bssids": len(addresses),
        "reporting_bssids": len(reporters),
        "states": dict(states),
        "product_types": {
            "revision": TYPE_VERSION,
            "observations": dict(types),
            "bssids": dict(collections.Counter(
                next(iter(labels)) if len(labels) == 1 else "mixed"
                for labels in type_addresses.values()
            )),
        },
        "reported_hold_bssids": len(values),
        "distinct_per_hold_bssid": sum(map(len, values.values())),
        "coverage": "Only completed, timed holds support dwell comparisons. Packet spans are lower bounds.",
        "holds": holds,
    }


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("archive", type=Path)
    cli.add_argument("--sha256", required=True)
    cli.add_argument(
        "--stage",
        type=Path,
        help="Import into a private staging history, never a live writer",
    )
    args = cli.parse_args()
    os.umask(0o077)
    db = None
    if args.stage:
        folder = args.stage.expanduser().resolve()
        if any(
            (d / ".git").is_file() or (d / ".git" / "HEAD").is_file()
            for d in (folder, *folder.parents)
        ):
            cli.error("Keep private history outside Git worktrees")
        db = store.connect(folder)
        store.backfill_analysis(db, args.archive, args.sha256)
    try:
        print(json.dumps(replay(args.archive, args.sha256, db), indent=2))
    finally:
        if db is not None:
            db.close()
