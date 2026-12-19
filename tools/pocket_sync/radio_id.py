"""Offline interpretation of a single receiver observation. No identity or location inputs.

Canonical rule descriptions for Pocket, Sweep, analysis and MeshDeck. A fact is
[rule ID, zero-based byte position, bounded data length]. A position of -1 means
Android supplied the decoded field but the original AD structure is unavailable.
Only static descriptions may be used to form labels.
"""

import re
from typing import NamedTuple

VERSION = "radio/1.0"
MAX_BYTES = 1650
MAX_FACTS = 64
BLE = "Bluetooth LE"


class Rule(NamedTuple):
    label: str
    level: str
    basis: str
    check: str
    priority: int


OWN = "Compare one owned item at a time in two independent isolation trials."
MESH = "Check your own mesh inventory. A beacon cannot verify a node."
PAIR = "Compare the printed model and Bluetooth settings on your own paired device."
RULES = {
    "apple.company": Rule("Apple company field", "company", "Manufacturer ID 0x004C", OWN, 20),
    "apple.pair": Rule("Apple proximity pairing", "format", "0x004C · 07 19 · 25 bytes", PAIR, 60),
    "apple.flex": Rule(
        "Beats Flex candidate",
        "model candidate",
        "0x004C · 07 19 01 10 20 · little-endian model 0x2010",
        PAIR,
        90,
    ),
    "apple.nearby": Rule(
        "Apple Nearby Info",
        "format",
        "0x004C · type 10 · declared field present",
        OWN,
        52,
    ),
    "apple.find-short": Rule(
        "Find My · short format", "format", "0x004C · 12 02 · 2 bytes", OWN, 57
    ),
    "apple.find-long": Rule(
        "Find My · long format", "format", "0x004C · 12 19 · 25 bytes", OWN, 57
    ),
    "mesh.secure": Rule(
        "Bluetooth Mesh · Secure Network beacon",
        "format",
        "AD 0x2B · subtype 01 · 22 bytes · authenticity not tested",
        MESH,
        70,
    ),
    "mesh.proxy": Rule(
        "Bluetooth Mesh · Proxy service",
        "service",
        "Advertised service 0x1828",
        MESH,
        51,
    ),
    "ble.flags": Rule("BLE flags", "field", "AD 0x01 · 1 byte · no model evidence", OWN, 1),
    "ble.company": Rule(
        "Manufacturer field",
        "field",
        "AD 0xFF · company ID not in this catalog",
        OWN,
        8,
    ),
    "ble.service": Rule(
        "Advertised BLE service",
        "field",
        "UUID list or service data · no product assignment",
        OWN,
        9,
    ),
    "ble.other": Rule("Other advertising field", "field", "AD type without a local rule", OWN, 0),
    "apple.other": Rule(
        "Other Apple field",
        "field",
        "0x004C · unknown field or unsupported length",
        OWN,
        6,
    ),
    "mesh.other": Rule(
        "Bluetooth Mesh beacon field",
        "field",
        "AD 0x2B · subtype unavailable or unsupported",
        MESH,
        10,
    ),
}
ISSUES = (
    "malformed",
    "truncated",
    "withheld",
    "unsupported",
    "unknown",
    "absent",
    "unavailable",
)
STATES = (*ISSUES, "complete")


def hex_bytes(value):
    if (
        not isinstance(value, str)
        or len(value) > 2 * MAX_BYTES
        or not re.fullmatch(r"(?:[a-fA-F0-9]{2})*", value)
    ):
        raise ValueError("Malformed field")
    return bytes.fromhex(value)


class Decoder:
    def __init__(self):
        self.facts = []
        self.issues = set()

    def fact(self, rule, pos, n):
        if len(self.facts) >= MAX_FACTS:
            self.issues.add("truncated")
            return
        self.facts.append([rule, pos, n])

    def company(self, code, data, pos):
        n = len(data) if data is not None else 0
        self.fact("apple.company" if code == 76 else "ble.company", pos, n)
        if data is None:
            self.issues.add("withheld")
            return
        if code != 76:
            self.issues.add("unknown")
            return
        i = 0
        while i < n:
            if n - i < 2:
                self.issues.add("truncated")
                break
            tag, size = data[i], data[i + 1]
            offset = pos + i if pos >= 0 else -1
            i += 2
            if size > n - i:
                self.issues.add("truncated")
                break
            if tag == 7 and size == 25:
                self.fact("apple.pair", offset, size)
                if data[i : i + 3] == b"\x01\x10\x20":
                    self.fact("apple.flex", offset, size)
            elif tag == 16 and size >= 2:
                self.fact("apple.nearby", offset, size)
            elif tag == 18 and size in (2, 25):
                self.fact("apple.find-short" if size == 2 else "apple.find-long", offset, size)
            else:
                self.fact("apple.other", offset, size)
                self.issues.add("unsupported" if tag in (7, 16, 18) else "unknown")
            i += size

    def service(self, uuid, data, pos):
        self.fact("mesh.proxy" if uuid == 0x1828 else "ble.service", pos, len(data or b""))

    def field(self, tag, b, pos):
        n = len(b)
        if tag == 255:
            if n < 2:
                self.issues.add("malformed")
            else:
                self.company(int.from_bytes(b[:2], "little"), b[2:], pos + 2)
        elif tag == 43:
            if n == 22 and b[0] == 1:
                self.fact("mesh.secure", pos, n)
            elif n and b[0] != 1:
                self.fact("mesh.other", pos, n)
                self.issues.add("unsupported")
            else:
                self.issues.add("malformed")
        elif tag == 1:
            if n == 1:
                self.fact("ble.flags", pos, n)
            else:
                self.issues.add("malformed")
        elif tag in (2, 3, 22):
            if n < 2 or (tag != 22 and n % 2):
                self.issues.add("malformed")
            else:
                for j in range(0, 2 if tag == 22 else n, 2):
                    self.service(
                        int.from_bytes(b[j : j + 2], "little"),
                        b[2:] if tag == 22 else None,
                        pos + j,
                    )
        else:
            self.fact("ble.other", pos, n)
            self.issues.add("unsupported")

    def scan(self, data):
        i = 0
        while i < len(data):
            size = data[i]
            if not size:
                break
            end = i + size + 1
            if end > len(data):
                self.issues.add("truncated")
                break
            self.field(data[i + 1], data[i + 2 : end], i + 2)
            i = end

    def metadata(self, meta):
        if meta.get("data_status") == 2 or meta.get("truncated") is True:
            self.issues.add("truncated")
        if meta.get("malformed_ad") is True:
            self.issues.add("malformed")
        if "raw_hex" in meta:
            self.scan(hex_bytes(meta["raw_hex"]))
        elif meta.get("record_available") is False:
            self.issues.add("unavailable")
        else:
            for item in meta.get("companies", []):
                code = item.get("id")
                if type(code) is not int or not 0 <= code <= 65535:
                    self.issues.add("malformed")
                    continue
                self.company(code, hex_bytes(item["hex"]) if "hex" in item else None, -1)
            for item in meta.get("services", []):
                uid = item.get("uuid", "").lower()
                short = re.fullmatch(
                    r"(?:0000)?([0-9a-f]{4})(?:-0000-1000-8000-00805f9b34fb)?", uid
                )
                self.service(
                    int(short[1], 16) if short else -1,
                    hex_bytes(item["data_hex"]) if "data_hex" in item else None,
                    -1,
                )
            for item in meta.get("ad_fields", []):
                if item.get("type") == 43:
                    self.fact("mesh.other", -1, 0)
                    self.issues.add("withheld")
            if not self.facts and meta.get("ad_fields"):
                self.issues.add("withheld")

    def result(self):
        issues = [k for k in ISSUES if k in self.issues]
        if not issues and not self.facts:
            issues.append("absent")
        return {
            "v": VERSION,
            "state": issues[0] if issues else "complete",
            "facts": self.facts,
            "issues": issues,
        }


def decode(raw):
    decoder = Decoder()
    if raw is None:
        decoder.issues.add("withheld")
    elif not isinstance(raw, dict):
        decoder.issues.add("malformed")
    elif raw.get("src") == BLE and raw.get("class") == "advertisement":
        meta = raw.get("metadata")
        if isinstance(meta, dict):
            try:
                decoder.metadata(meta)
            except (AttributeError, TypeError, ValueError):
                decoder.issues.add("malformed")
        else:
            decoder.issues.add("unavailable")
    else:
        decoder.issues.add("unsupported")
    return decoder.result()


def present(facts):
    hits = [(RULES[k], k, p, n) for k, p, n in facts["facts"] if k in RULES]
    best = max(hits, key=lambda x: x[0].priority)[0] if hits else None
    reasons = [
        f"{key} · {rule.basis}" + (f" · byte {p}" if p >= 0 else " · parsed field")
        for rule, key, p, n in hits
    ]
    return dict(
        facts,
        title=best.label if best else "No classification",
        level=best.level if best else "unknown",
        why=reasons,
        confirm=best.check if best else OWN,
    )


def classify(record):
    """Trust only the retained original of this envelope, never someone else's title."""
    raw = record.get("measurement", {}).get("retained_original")
    if isinstance(raw, dict):
        raw = dict(raw, src=record.get("source", ""))
    return decode(raw)


def eligible(source, category):
    return source == BLE and category == "advertisement"
