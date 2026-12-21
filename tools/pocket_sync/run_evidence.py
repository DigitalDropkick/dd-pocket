"""Independent checks for original, deliberately sparse run exports. No cursor advancement."""

import json
import re
import shutil
import tempfile
from collections import Counter

ALL = "All sources"
GPS = "GPS"
NATIVE = "Native Wi-Fi"
LORA = "LoRa"
BLE = "Bluetooth LE"
WIFI = "Android Wi-Fi"
CLASSIC = "Bluetooth Classic"
PHONE = "Phone Bluetooth"
USB = "USB / GPS"
SELECTIONS = {ALL, GPS, NATIVE, LORA, BLE, WIFI, CLASSIC, PHONE}
SID = re.compile(r"[A-Za-z0-9_.:-]{1,160}")
TABLES = ("field_run", "receiver_run", "write_health", "receipt")
RECEIPTS = {"archive-index", "beacon-complete", "beacon-offset", "sweep-native"}


class Run:
    def __init__(self, manifest):
        run = manifest.get("run")
        if not isinstance(run, dict) or run.get("version") != "run/1":
            raise ValueError("Missing run selection")
        self.scope = run
        self.members = run.get("sessions")
        self.source = run.get("source")
        self.kind = run.get("kind")
        self.id = run.get("id")
        if (
            not isinstance(self.source, str)
            or self.source not in SELECTIONS
            or self.kind not in ("field", "receiver", "native", "archive", "sweep")
            or not isinstance(self.id, str)
            or not SID.fullmatch(self.id)
            or not isinstance(self.members, dict)
            or not self.members
            or any(
                not SID.fullmatch(k) or not isinstance(v, str) or not v
                for k, v in self.members.items()
            )
            or self.kind != "sweep"
            and set(self.members) != {self.id}
            or self.kind == "sweep"
            and run.get("sweep", {}).get("run") != self.id
            or type(run.get("native_requested")) is not bool
            or type(run.get("native_files")) is not int
            or run["native_files"] < 0
            or manifest["privacy_mask"] != (119 if run["native_files"] else 23)
            or not isinstance(run.get("limitations"), list)
            or not isinstance(run.get("capture"), dict)
            or not isinstance(manifest.get("records_by_source"), dict)
        ):
            raise ValueError("Invalid private run scope")
        self.capture = Counter()
        if (
            self.kind == "native"
            and self.members[self.id] != NATIVE
            or self.kind == "receiver"
            and self.members[self.id] != USB
            or self.kind == "archive"
            and self.members[self.id] != BLE
            or self.source not in (ALL, NATIVE)
            and run["native_requested"]
        ):
            raise ValueError("Source inconsistent with selected recording")
        for owner in self.members.values():
            if self.source != ALL and not self.accepts(owner, self.source):
                raise ValueError("Selected source unrelated to session")

    @staticmethod
    def accepts(owner, source):
        if owner == "BLE + Android Wi-Fi":
            return source in (BLE, WIFI, PHONE)
        if owner == USB:
            return source in (GPS, LORA)
        if source == PHONE and owner in (BLE, CLASSIC):
            return True
        return source == owner or source in owner.split(", ")

    def add(self, row):
        sid = row.get("original_session_id")
        if sid not in self.members or row["kind"] == "removed":
            raise ValueError("Unrelated session or deletion in run")
        raw = row["measurement"]["retained_original"]
        source = row["source"]
        if row["kind"] == "observation":
            if (
                self.source not in (ALL, source)
                or source != (raw.get("src") or "unclassified source")
                or not self.accepts(self.members[sid], source)
                or raw.get("session", sid) != sid
            ):
                raise ValueError("Unrelated observation in run")
            if source == BLE:
                md = raw.get("metadata") or {}
                if "raw_hex" not in md:
                    status = "no_buffer"
                elif md.get("truncated") or len(md["raw_hex"]) != 2 * md.get(
                    "raw_bytes", -1
                ):
                    status = "partial_storage"
                else:
                    status = "buffer"
                self.capture["ble_" + status] += 1
                if md.get("data_status") == 2:
                    self.capture["ble_controller_truncated"] += 1
                if md.get("malformed_ad"):
                    self.capture["ble_malformed"] += 1
            elif source == WIFI:
                fields = raw.get("wifi_elements")
                state = (
                    fields.get("state", "unknown")
                    if isinstance(fields, dict)
                    else "historical_summary"
                )
                self.capture["wifi_" + state] += 1
                if raw.get("class") == "platform_cache":
                    self.capture["wifi_cache"] += 1
            elif source == NATIVE:
                self.capture[
                    "native_reference" if "raw_ref" in raw else "native_no_reference"
                ] += 1
            elif source == CLASSIC:
                self.capture["classic_framework_summary"] += 1
        else:
            event = row["event_type"]
            expected = {
                "packet": "USB receiving radio",
                "fix": "Handset location provider",
            }
            if (
                not isinstance(event, str)
                or not event
                or source != expected.get(event, "Receiver journal")
                or event in ("fix", "packet", "gnss", "nmea")
                and self.members[sid] != USB
                or event == "packet"
                and self.source not in (ALL, LORA)
                or event in ("fix", "gnss", "nmea")
                and self.source not in (ALL, GPS)
            ):
                raise ValueError("Unrelated receiver event in run")
            self.capture["event_" + event] += 1

    def finish(self):
        if dict(self.capture) != self.scope["capture"] or any(
            type(n) is not int for n in self.scope["capture"].values()
        ):
            raise ValueError("Capture totals disagree")

    def check_files(self, archive, entries):
        # Lazy imports keep the ordinary analysis reader independent of the native parser.
        from reanalyze import bounded_lines
        import sweep_native

        required = {
            "records.jsonl",
            "summary.txt",
            *("context/" + t + ".jsonl" for t in TABLES),
        }
        if not required <= set(entries):
            raise ValueError("Missing run context")
        owners = {}
        headers = set()
        for table in TABLES:
            path = f"context/{table}.jsonl"
            seen = set()
            with archive.open(path) as stream:
                for line in bounded_lines(stream):
                    record = json.loads(line)
                    if table == "receipt":
                        key = record["name"]
                        prefix, _, sid = key.rpartition("/")
                        if (
                            prefix == "coverage-owner/" + self.id
                            and self.kind == "sweep"
                        ):
                            owners[sid] = record["row"]["source"]
                        elif prefix not in RECEIPTS:
                            raise ValueError("Unrelated run receipt")
                    else:
                        key = sid = record["sid" if table == "write_health" else "id"]
                        if table.endswith("_run") and (
                            record.get("ended") is None
                            or record.get("state") == "collecting"
                            or table == "receiver_run"
                            and record["body"]["id"] != sid
                        ):
                            raise ValueError("Open or inconsistent run header")
                        if table.endswith("_run"):
                            declared = (
                                USB if table == "receiver_run" else record["sources"]
                            )
                            if sid in headers or self.members.get(sid) != declared:
                                raise ValueError(
                                    "Ambiguous or mismatched recording header"
                                )
                            headers.add(sid)
                    if sid not in self.members or key in seen:
                        raise ValueError("Unrelated or duplicate run context")
                    seen.add(key)
            if len(seen) != entries[path]:
                raise ValueError("Run context count mismatch")
        if self.kind in ("field", "receiver") and self.id not in headers:
            raise ValueError("Missing closed recording header")
        if self.kind == "sweep" and owners != self.members:
            raise ValueError("Ownership receipts disagree")
        count = 0
        for path in set(entries) - required:
            if self.kind == "archive" and re.fullmatch(
                r"archive-[0-9]{1,15}-[0-9a-f]{64}", self.id
            ):
                if path == "reports/ble-surveys/" + self.id[8:] + ".json":
                    with archive.open(path) as src:
                        from reanalyze import digest

                        if digest(src) != self.id[-64:]:
                            raise ValueError("Legacy report digest mismatch")
                    continue
            match = re.fullmatch(r"native/([0-9a-f]{32})\.zip", path)
            if (
                not match
                or self.source not in (ALL, NATIVE)
                or not self.scope["native_requested"]
                or self.members.get(match[1]) != NATIVE
                or entries[path] != 1
                or archive.getinfo(path).file_size > sweep_native.MAX_GROUP
            ):
                raise ValueError("Unrelated attachment")
            with tempfile.TemporaryFile() as temp:
                with archive.open(path) as src:
                    shutil.copyfileobj(src, temp)
                temp.seek(0)
                with sweep_native.checked_zip(temp, nested=True) as inner:
                    sweep_native.verify_inner(inner)
                    if (
                        sweep_native.document(inner, "session.json").get("id")
                        != match[1]
                    ):
                        raise ValueError("Native session ID mismatch")
            count += 1
        if count != self.scope["native_files"]:
            raise ValueError("Native file count mismatch")
