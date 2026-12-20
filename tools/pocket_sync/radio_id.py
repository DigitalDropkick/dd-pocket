"""Offline interpretation of a single receiver observation. No identity or location inputs.

Canonical rule descriptions for Pocket, Sweep, analysis and MeshDeck. A fact is
[rule ID, zero-based byte position, bounded data length]. A position of -1 means
Android supplied the decoded field but the original AD structure is unavailable.
Only static descriptions may be used to form labels.
"""

import re
from typing import NamedTuple

VERSION = "radio/1.1"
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
COMPANY_NAMES = {
    0: "Ericsson AB",
    2: "Intel Corp.",
    6: "Microsoft",
    9: "Infineon Technologies AG",
    10: "Qualcomm Technologies International, Ltd. (QTIL)",
    13: "Texas Instruments Inc.",
    15: "Broadcom Corporation",
    29: "Qualcomm",
    48: "ST Microelectronics",
    57: "Integrated System Solution Corp.",
    76: "Apple, Inc.",
    87: "Harman International Industries, Inc.",
    89: "Nordic Semiconductor ASA",
    93: "Realtek Semiconductor Corporation",
    101: "HP, Inc.",
    117: "Samsung Electronics Co. Ltd.",
    135: "Garmin International, Inc.",
    158: "Bose Corporation",
    224: "Google",
    305: "Cypress Semiconductor",
    369: "Amazon.com Services LLC",
    474: "Logitech International SA",
    529: "Telink Semiconductor Co. Ltd",
    741: "Espressif Systems (Shanghai) Co., Ltd.",
    767: "Silicon Laboratories",
    911: "Xiaomi Inc.",
    1363: "Nintendo Co., Ltd.",
    1660: "Tile, Inc.",
    4160: "Raspberry Pi",
}
SERVICE_NAMES = {
    0x1800: "GAP",
    0x1801: "GATT",
    0x1802: "Immediate Alert",
    0x1803: "Link Loss",
    0x1804: "Tx Power",
    0x1805: "Current Time",
    0x1806: "Reference Time Update",
    0x1807: "Next DST Change",
    0x1808: "Glucose",
    0x1809: "Health Thermometer",
    0x180A: "Device Information",
    0x180D: "Heart Rate",
    0x180E: "Phone Alert Status",
    0x180F: "Battery",
    0x1810: "Blood Pressure",
    0x1811: "Alert Notification",
    0x1812: "Human Interface Device",
    0x1813: "Scan Parameters",
    0x1814: "Running Speed and Cadence",
    0x1815: "Automation IO",
    0x1816: "Cycling Speed and Cadence",
    0x1818: "Cycling Power",
    0x1819: "Location and Navigation",
    0x181A: "Environmental Sensing",
    0x181B: "Body Composition",
    0x181C: "User Data",
    0x181D: "Weight Scale",
    0x181E: "Bond Management",
    0x181F: "Continuous Glucose Monitoring",
    0x1820: "Internet Protocol Support",
    0x1821: "Indoor Positioning",
    0x1822: "Pulse Oximeter",
    0x1823: "HTTP Proxy",
    0x1824: "Transport Discovery",
    0x1825: "Object Transfer",
    0x1826: "Fitness Machine",
    0x1827: "Mesh Provisioning",
    0x1828: "Mesh Proxy",
    0x1829: "Reconnection Configuration",
    0xFE78: "HP allocated",
    0xFDF7: "HP allocated",
    0xFEF3: "Google allocated",
    0xFCF1: "Google allocated",
    0xFE9F: "Google allocated",
    0xFD5A: "Samsung allocated",
    0x184E: "Audio Stream Control",
    0x184F: "Broadcast Audio Scan",
    0x1850: "Published Audio Capabilities",
    0x1853: "Common Audio",
    0x1855: "Telephony and Media Audio",
}
# Small factual subset. Sources and confidence ceilings are in docs/validation/radio-rules.md.
BT = "Check the public service list of your own equipment and compare one item at a time."
BEACON = "Compare with the beacon configuration of an authorized transmitter."
PC = "Check your own device type in system settings and repeat a one-item comparison."
AP = "Compare the measured BSSID and band with the authorized access point inventory."
USB = "Compare the receiving node and packet number with the local USB journal."
RULES.update(
    {
        "ble.name": Rule(
            "Complete local name",
            "self-reported",
            "AD 0x09 · advertised name, not verified",
            OWN,
            11,
        ),
        "ble.short": Rule(
            "Shortened local name", "self-reported", "AD 0x08 · partial advertised name", OWN, 10
        ),
        "ble.power": Rule(
            "Advertised power", "field", "AD 0x0A · signed 1-byte transmit power", BT, 2
        ),
        "ble.appearance": Rule(
            "Appearance field", "field", "AD 0x19 · no specific appearance in catalog", BT, 7
        ),
        "ble.multiple": Rule(
            "Multiple company codes",
            "mixed evidence",
            "Different company IDs occur in this result. Preserve each claim independently.",
            BT,
            5,
        ),
        "ble.repeat": Rule(
            "Repeated manufacturer fields",
            "field",
            "Multiple AD 0xFF structures. A platform map may show only one value per code.",
            BT,
            4,
        ),
        "ble.solicit": Rule(
            "Service solicitation",
            "request",
            "Solicited UUID list. The sender may be a client.",
            BT,
            13,
        ),
        "ble.address": Rule(
            "LE address field", "field", "AD 0x1B · address and type present", BT, 2
        ),
        "ble.interval": Rule("Connection interval field", "field", "AD 0x12 · 4 bytes", BT, 2),
        "ble.uuid32": Rule(
            "32-bit service list", "field", "AD 0x04 or 0x05 · little-endian entries", BT, 9
        ),
        "ble.uuid128": Rule(
            "128-bit service list", "field", "AD 0x06 or 0x07 · little-endian entries", BT, 9
        ),
        "ble.data": Rule(
            "BLE service data", "field", "Service-data structure with bounded UUID", BT, 9
        ),
        "apple.beacon": Rule("iBeacon format", "format", "0x004C · 02 15 · 21 bytes", BEACON, 72),
        "apple.handoff": Rule(
            "Apple Handoff format", "format", "0x004C · 0C 0E · 14 bytes", OWN, 55
        ),
        "apple.opaque": Rule(
            "Apple type 01 · opaque",
            "field",
            "0x004C · 01 followed by 16 opaque bytes. No TLV assumption.",
            OWN,
            23,
        ),
        "ms.cdp": Rule(
            "Microsoft Connected Devices",
            "format",
            "0x0006 · scenario 01 · 27 bytes · both version fields 1",
            PC,
            62,
        ),
        "ms.variant": Rule(
            "Microsoft · CDP-like format",
            "format candidate",
            "0x0006 · scenario 01 · 27 bytes · device version differs from published "
            "version 1. Device type unverified.",
            PC,
            46,
        ),
        "mesh.unprovisioned": Rule(
            "Bluetooth Mesh · Unprovisioned beacon",
            "format",
            "AD 0x2B · subtype 00 · 19 or 23 bytes",
            MESH,
            70,
        ),
        "mesh.private": Rule(
            "Bluetooth Mesh · Private beacon", "format", "AD 0x2B · subtype 02 · 27 bytes", MESH, 70
        ),
        "mesh.network": Rule(
            "Bluetooth Mesh · Message field",
            "protocol",
            "AD 0x2A · bounded advertising bearer · contents not interpreted",
            MESH,
            57,
        ),
        "mesh.provision": Rule(
            "Bluetooth Mesh · Provisioning service", "service", "0x1827 service", MESH, 51
        ),
        "mesh.proxy-data": Rule(
            "Bluetooth Mesh · Proxy advertisement",
            "format",
            "0x1828 service data · bounded identity format, no node assignment",
            MESH,
            66,
        ),
        "meshtastic.service": Rule(
            "Meshtastic BLE service",
            "service",
            "Exact Meshtastic service UUID · BLE only, no LoRa reception implied",
            USB,
            56,
        ),
        "google.fast": Rule(
            "Google Fast Pair service", "service", "0xFE2C · no specific product verified", PAIR, 56
        ),
        "google.fast-model": Rule(
            "Fast Pair · model ID format",
            "format",
            "0xFE2C service data · 3-byte model field, no product lookup",
            PAIR,
            67,
        ),
        "google.fast-filter": Rule(
            "Fast Pair · account data format",
            "format",
            "0xFE2C service data · version 0, bounded filter and salt",
            PAIR,
            66,
        ),
        "beacon.eddystone": Rule(
            "Eddystone service", "service", "0xFEAA · type requires service data", BEACON, 48
        ),
        "beacon.uid": Rule(
            "Eddystone UID format",
            "format",
            "0xFEAA · type 00 · 18 bytes or 20 with reserved zeros",
            BEACON,
            67,
        ),
        "beacon.url": Rule(
            "Eddystone URL format",
            "format",
            "0xFEAA · type 10 · bounded scheme and data. No URL opened.",
            BEACON,
            67,
        ),
        "beacon.tlm": Rule(
            "Eddystone telemetry", "format", "0xFEAA · type 20 · version 0 · 14 bytes", BEACON, 67
        ),
        "beacon.eid": Rule(
            "Eddystone EID format",
            "format",
            "0xFEAA · type 30 · 10 bytes, identifier not resolved",
            BEACON,
            67,
        ),
        "remote.service": Rule(
            "Remote ID service", "service", "0xFFFA · envelope not verified", BT, 47
        ),
        "remote.envelope": Rule(
            "Remote ID format",
            "format",
            "0xFFFA · 0D header and checked message size, no aircraft identity implied",
            BT,
            64,
        ),
        "wifi.update": Rule(
            "Wi-Fi access point · Android update",
            "source role",
            "Managed scan update · transmitter BSSID, not client association",
            AP,
            52,
        ),
        "wifi.cache": Rule(
            "Wi-Fi access point · cached",
            "cached",
            "Previous Android result · excluded from fresh measurements",
            AP,
            52,
        ),
        "wifi.beacon": Rule(
            "Wi-Fi access point · native beacon",
            "source role",
            "Broadcast beacon from the selected receiver channel",
            AP,
            52,
        ),
        "wifi.dwell": Rule(
            "Native Wi-Fi dwell summary",
            "aggregate",
            "Channel summary · not another individual frame",
            AP,
            36,
        ),
        "wifi.history": Rule(
            "Native Wi-Fi · historical import",
            "historical",
            "Retained import · not fresh reception",
            AP,
            36,
        ),
        "wifi.search": Rule(
            "Wi-Fi client · search only",
            "source role",
            "Direct client search · no association established",
            "Review your own client inventory. An AP name cannot verify a client.",
            55,
        ),
        "wifi.client": Rule(
            "Wi-Fi client transmitter",
            "source role",
            "Client role is distinct from the AP",
            "Review the authorized infrastructure station table.",
            53,
        ),
        "classic.reply": Rule(
            "Bluetooth Classic response",
            "active inquiry",
            "Android discovery response · separate from BLE",
            PAIR,
            46,
        ),
        "classic.local": Rule(
            "Local Bluetooth event",
            "context",
            "Handset adapter context · no remote device identified",
            PAIR,
            35,
        ),
        "gps.receiver": Rule(
            "Handset location fix",
            "receiver context",
            "Handset provider sample · not a transmitter location",
            "Check provider time, accuracy and mock status on the handset.",
            42,
        ),
        "usb.packet": Rule(
            "USB Meshtastic packet",
            "receiver journal",
            "External radio receipt · last-link signal is independent of packet origin",
            USB,
            51,
        ),
        "lora.copy": Rule(
            "Meshtastic · normalized copy",
            "normalized",
            "Normalized observation · inspect the original receiver journal when linked",
            USB,
            49,
        ),
    }
)
COMPANIES = {}
SERVICES = {}
APPEARANCES = {}
CDP_TYPES = {}
RULES["wifi.ambiguous"] = Rule(
    "Wi-Fi · role unresolved",
    "mixed evidence",
    "Role fields disagree or cannot establish an access point",
    AP,
    52,
)
RULES["wifi.mismatch"] = Rule(
    "Channel claim differs",
    "mixed evidence",
    "Advertised primary channel differs from the measured frequency",
    AP,
    14,
)
RULES["wifi.hidden"] = Rule(
    "Hidden SSID", "field", "SSID marked hidden by this radio evidence", AP, 7
)
RULES["wifi.wps"] = Rule(
    "Setup product claim",
    "self-reported",
    "WPS product fields present in retained beacon elements",
    AP,
    12,
)
RULES["wifi.short"] = Rule(
    "Partial dwell", "coverage", "Verified listening time below requested duration", AP, 5
)
ROLES = {
    "Android Wi-Fi/platform_update": "wifi.update",
    "Android Wi-Fi/platform_cache": "wifi.cache",
    "Native Wi-Fi/beacon": "wifi.beacon",
    "Native Wi-Fi/dwell": "wifi.dwell",
    "Native Wi-Fi/dwell_summary": "wifi.dwell",
    "Native Wi-Fi/historical_import": "wifi.history",
    "Bluetooth Classic/classic_response": "classic.reply",
    "Phone Bluetooth/local_event": "classic.local",
    "Handset location provider/fix": "gps.receiver",
}
for number, label in COMPANY_NAMES.items():
    key = "apple.company" if number == 76 else f"company.{number:04x}"
    COMPANIES[number] = key
    if key not in RULES:
        RULES[key] = Rule(
            f"{label} company field",
            "company",
            f"Manufacturer ID 0x{number:04X} · no product assignment",
            BT,
            20,
        )

SERVICES.update(
    {
        0x1827: "mesh.provision",
        0x1828: "mesh.proxy",
        0xFE2C: "google.fast",
        0xFEAA: "beacon.eddystone",
        0xFFFA: "remote.service",
    }
)
for number, label in SERVICE_NAMES.items():
    if number in SERVICES:
        continue
    key = f"service.{number:04x}"
    SERVICES[number] = key
    RULES[key] = Rule(
        f"{label} service",
        "service",
        f"Service UUID 0x{number:04X} · advertised function or allocation only",
        BT,
        38,
    )
for code, label in {
    0x0040: "Phone",
    0x0080: "Computer",
    0x00C0: "Watch",
    0x00C1: "Sports watch",
    0x0340: "Heart rate sensor",
    0x03C0: "Human interface device",
    0x03C1: "Keyboard",
    0x03C2: "Mouse",
    0x0940: "Wearable audio",
    0x0941: "Earbud",
    0x0942: "Headset",
    0x0943: "Headphones",
    0x0944: "Neck band",
}.items():
    key = f"appearance.{code:04x}"
    APPEARANCES[code] = key
    RULES[key] = Rule(
        f"{label} appearance", "claimed type", f"AD 0x19 · 0x{code:04X} self-reported", BT, 44
    )
for code, label in {
    1: "Xbox One",
    6: "iPhone",
    7: "iPad",
    8: "Android",
    9: "Windows desktop",
    11: "Windows phone",
    12: "Linux",
    13: "Windows IoT",
    14: "Surface Hub",
    15: "Windows laptop",
    16: "Windows tablet",
}.items():
    key = f"cdp.type-{code}"
    CDP_TYPES[code] = key
    RULES[key] = Rule(
        f"Microsoft CDP · {label} type",
        "claimed type",
        f"MS-CDP version 1 · declared SKU {code}",
        PC,
        64,
    )


UUID_WIDTH = {2: 2, 3: 2, 4: 4, 5: 4, 6: 16, 7: 16, 20: 2, 21: 16, 22: 2, 31: 4, 32: 4, 33: 16}
MESH_UUID = "6ba1b21815a8461f9fa85dcae273eafd"
BASE = "00001000800000805f9b34fb"


def uuid_code(value):
    if value == MESH_UUID:
        return -2
    if len(value) == 32 and value[8:] == BASE:
        value = value[:8]
    if len(value) in (4, 8) and re.fullmatch("[0-9a-f]+", value):
        return int(value, 16)
    return -1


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
        self.company_ids = set()
        self.repeated = False
        self.issues = set()

    def fact(self, rule, pos, n):
        if len(self.facts) >= MAX_FACTS:
            self.issues.add("truncated")
            return
        self.facts.append([rule, pos, n])

    def company(self, code, data, pos):
        n = len(data) if data is not None else 0
        if self.company_ids and not self.repeated:
            self.fact("ble.repeat", pos, 0)
            self.repeated = True
        if len(self.company_ids) == 1 and code not in self.company_ids:
            self.fact("ble.multiple", pos, 0)
        self.company_ids.add(code)
        self.fact(COMPANIES.get(code, "ble.company"), pos, n)
        if data is None:
            self.issues.add("withheld")
            return
        if code == 6:
            if n == 27 and data[0] == 1 and data[2] in (32, 33):
                kind = data[1] & 31
                if data[1] >> 5 == 1:
                    self.fact("ms.cdp", pos, n)
                    if kind in CDP_TYPES:
                        self.fact(CDP_TYPES[kind], pos, n)
                    else:
                        self.issues.add("unknown")
                elif data[1] >> 5 == 0:
                    self.fact("ms.variant", pos, n)
                    self.issues.add("unsupported")
                else:
                    self.issues.add("unsupported")
            else:
                self.issues.add("unsupported")
            return
        if code != 76:
            if code not in COMPANIES:
                self.issues.add("unknown")
            elif n:
                self.issues.add("unsupported")
            return
        if n == 17 and data[0] == 1:
            self.fact("apple.opaque", pos, n)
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
            elif tag == 2 and size == 21:
                self.fact("apple.beacon", offset, size)
            elif tag == 12 and size == 14:
                self.fact("apple.handoff", offset, size)
            elif tag == 16 and size in (2, 5, 6, 7):
                self.fact("apple.nearby", offset, size)
            elif tag == 18 and size in (2, 25):
                self.fact("apple.find-short" if size == 2 else "apple.find-long", offset, size)
            else:
                self.fact("apple.other", offset, size)
                self.issues.add("unsupported" if tag in (2, 7, 12, 16, 18) else "unknown")
            i += size

    def service(self, uuid, data, pos):
        n = len(data or b"")
        key = "meshtastic.service" if uuid == -2 else SERVICES.get(uuid, "ble.service")
        self.fact(key, pos, n)
        if key == "ble.service":
            self.issues.add("unknown")
        if data is None:
            return
        if uuid == 0x1828:
            if n and ((data[0] == 0 and n == 9) or (data[0] in (1, 2, 3) and n == 17)):
                self.fact("mesh.proxy-data", pos, n)
            else:
                self.issues.add("unsupported" if n and data[0] > 3 else "malformed")
        elif uuid == 0xFE2C:
            if n == 3:
                self.fact("google.fast-model", pos, n)
            elif (
                n >= 6
                and data[0] == 0
                and data[1] & 15 in (0, 2)
                and (size := data[1] >> 4)
                and n == 5 + size
                and data[2 + size] == 0x21
            ):
                self.fact("google.fast-filter", pos, n)
            else:
                self.issues.add("unsupported")
        elif uuid == 0xFEAA:
            if (n == 18 or n == 20 and data[-2:] == b"\x00\x00") and data[0] == 0:
                self.fact("beacon.uid", pos, n)
            elif 4 <= n <= 20 and data[0] == 0x10 and data[2] <= 3:
                self.fact("beacon.url", pos, n)
            elif n == 14 and data[:2] == b"\x20\x00":
                self.fact("beacon.tlm", pos, n)
            elif n == 10 and data[0] == 0x30:
                self.fact("beacon.eid", pos, n)
            else:
                self.issues.add("unsupported")
        elif uuid == 0xFFFA:
            if (
                n >= 27
                and data[0] == 13
                and (
                    data[2] >> 4 <= 5
                    and n == 27
                    or data[2] >> 4 == 15
                    and data[3] == 25
                    and 1 <= data[4] <= 9
                    and n == 5 + 25 * data[4]
                )
            ):
                self.fact("remote.envelope", pos, n)
            else:
                self.issues.add("unsupported")

    def field(self, tag, b, pos):
        n = len(b)
        if tag == 255:
            if n < 2:
                self.issues.add("malformed")
            else:
                self.company(int.from_bytes(b[:2], "little"), b[2:], pos + 2)
        elif tag == 43:
            if not n:
                self.issues.add("malformed")
            elif b[0] == 0 and n in (19, 23):
                self.fact("mesh.unprovisioned", pos, n)
            elif b[0] == 1 and n == 22:
                self.fact("mesh.secure", pos, n)
            elif b[0] == 2 and n == 27:
                self.fact("mesh.private", pos, n)
            elif b[0] not in (0, 1, 2):
                self.fact("mesh.other", pos, n)
                self.issues.add("unsupported")
            else:
                self.issues.add("malformed")
        elif tag == 42:
            if 14 <= n <= 29:
                self.fact("mesh.network", pos, n)
            else:
                self.issues.add("malformed")
        elif tag in (1, 10, 27, 18):
            key, size = {
                1: ("ble.flags", 1),
                10: ("ble.power", 1),
                27: ("ble.address", 7),
                18: ("ble.interval", 4),
            }[tag]
            if n == size:
                self.fact(key, pos, n)
            else:
                self.issues.add("malformed")
        elif tag in (8, 9):
            try:
                name = b.rstrip(b"\0").decode("utf-8")
                if not name or any(ord(ch) < 32 or 127 <= ord(ch) <= 159 for ch in name):
                    raise ValueError
                self.fact("ble.short" if tag == 8 else "ble.name", pos, n)
            except ValueError:
                self.issues.add("malformed")
        elif tag == 25:
            if n != 2:
                self.issues.add("malformed")
            else:
                code = int.from_bytes(b, "little")
                self.fact(APPEARANCES.get(code, "ble.appearance"), pos, n)
                if code not in APPEARANCES:
                    self.issues.add("unknown")
        elif tag in UUID_WIDTH:
            width = UUID_WIDTH[tag]
            service_data = tag in (22, 32, 33)
            if n < width or not service_data and n % width:
                self.issues.add("malformed")
            elif tag in (20, 21, 31):
                self.fact("ble.solicit", pos, n)
            else:
                if service_data:
                    self.fact("ble.data", pos, n)
                elif width > 2:
                    self.fact("ble.uuid32" if width == 4 else "ble.uuid128", pos, n)
                for j in range(0, width if service_data else n, width):
                    part = b[j : j + width]
                    if width == 16:
                        value = uuid_code(part[::-1].hex())
                    else:
                        value = int.from_bytes(part, "little")
                    self.service(value, b[width:] if service_data else None, pos + j)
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
        if (
            "data_status" in meta
            and type(meta["data_status"]) is not int
            or any(
                k in meta and type(meta[k]) is not bool
                for k in ("truncated", "malformed_ad", "record_available")
            )
        ):
            self.issues.add("malformed")
        if (
            type(meta.get("data_status")) is int
            and meta.get("data_status") == 2
            or meta.get("truncated") is True
        ):
            self.issues.add("truncated")
        if meta.get("malformed_ad") is True:
            self.issues.add("malformed")
        if meta.get("record_available") is False:
            if "raw_hex" in meta:
                self.issues.add("malformed")
            self.issues.add("unavailable")
        elif "raw_hex" in meta:
            self.scan(hex_bytes(meta["raw_hex"]))
        else:

            def items(key):
                entries = meta.get(key, [])
                if not isinstance(entries, list):
                    self.issues.add("malformed")
                    return []
                return entries

            for item in items("companies"):
                code = item.get("id")
                if type(code) is not int or not 0 <= code <= 65535:
                    self.issues.add("malformed")
                    continue
                self.company(code, hex_bytes(item["hex"]) if "hex" in item else None, -1)
            for item in items("services"):
                if not isinstance(item.get("uuid"), str):
                    self.issues.add("malformed")
                    continue
                uid = item["uuid"].lower()
                compact = uid.replace("-", "")
                if not re.fullmatch(
                    r"(?:[0-9a-f]{4}|[0-9a-f]{8}|[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})",
                    uid,
                ):
                    self.issues.add("malformed")
                    continue
                self.service(
                    uuid_code(compact),
                    hex_bytes(item["data_hex"]) if "data_hex" in item else None,
                    -1,
                )
            ad_fields = items("ad_fields")
            for item in ad_fields:
                if type(item.get("type")) is not int or not 0 <= item["type"] <= 255:
                    self.issues.add("malformed")
                elif item["type"] == 43:
                    self.fact("mesh.other", -1, 0)
                    self.issues.add("withheld")
            if not self.facts and ad_fields:
                self.issues.add("withheld")

    def wifi(self, raw):
        if raw.get("ssid_state") == "hidden":
            self.fact("wifi.hidden", -1, 0)
        ad = raw.get("advertisement")
        if isinstance(ad, dict):
            product = ad.get("wps_product")
            if isinstance(product, dict) and any(
                isinstance(product.get(k), str) and product[k].strip()
                for k in ("manufacturer", "model_name", "model_number", "device_type")
            ):
                self.fact("wifi.wps", -1, 0)
            f = raw.get("mhz")
            c = ad.get("advertised_primary_channel")
            if type(f) is int and type(c) is int and c > 0:
                heard = (
                    14
                    if f == 2484
                    else (f - 2407) // 5
                    if 2412 <= f <= 2472 and (f - 2407) % 5 == 0
                    else (f - 5000) // 5
                    if 5005 <= f <= 5895 and f % 5 == 0
                    else 0
                )
                if heard and c != heard:
                    self.fact("wifi.mismatch", -1, 0)
        requested, logged = raw.get("requested_seconds"), raw.get("listening_ms")
        if (
            type(requested) is int
            and type(logged) is int
            and 0 <= logged < requested * 1000
            and 0 < requested <= 7200
        ):
            self.fact("wifi.short", -1, 0)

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
        key = role(raw.get("src"), raw.get("class"))
        if key:
            if key.startswith("wifi."):
                role_field, address = raw.get("role") or "", raw.get("address_role") or ""
                if any(
                    raw.get(k) is not None and not isinstance(raw[k], str)
                    for k in ("role", "address_role", "bssid")
                ):
                    key = "wifi.ambiguous"
                    decoder.issues.add("malformed")
                elif (
                    role_field == "client_heard"
                    and address == "access point BSSID"
                    or (role_field == "advertising_wifi" and address == "network_client")
                ):
                    key = "wifi.ambiguous"
                elif role_field == "client_heard" or address == "network_client":
                    key = "wifi.client" if raw.get("bssid") else "wifi.search"
                elif role_field not in ("", "advertising_wifi") or address not in (
                    "",
                    "access point BSSID",
                ):
                    key = "wifi.ambiguous"
            decoder.fact(key, -1, 0)
            if key in {"wifi.update", "wifi.cache", "wifi.beacon", "wifi.dwell"}:
                decoder.wifi(raw)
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
        raw = {
            **raw,
            "src": record.get("source", ""),
            "class": raw.get("class") or record.get("event_type"),
        }
    return decode(raw)


def role(source, category):
    if source == "USB receiving radio":
        return "usb.packet"
    if source == "LoRa":
        return "lora.copy"
    return ROLES.get(f"{source}/{category}")


def eligible(source, category):
    return source == BLE and category == "advertisement" or role(source, category) is not None
