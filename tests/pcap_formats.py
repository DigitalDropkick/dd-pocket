"""A known beacon in each classic-PCAP encoding, decoded independently offline."""

import json
import os
import struct
import subprocess
import sys
from pathlib import Path

analyzer = Path(__file__).resolve().parents[1] / "scripts/monpcap"
scratch = Path(sys.argv[1])
ap = bytes.fromhex("020000000001")
scope = ["--bssid", ap.hex(":")]
radio = struct.pack("<BBHIHHb", 0, 0, 13, 0x28, 2412, 0x00a0, -47)
mac_header = struct.pack("<HH", 0x0080, 0) + bytes([255]) * 6 + ap + ap + bytes(2)
beacon = radio + mac_header + struct.pack("<QHH", 0, 100, 1) + b"\x00\x07Fixture"


def header(endian="<", magic=0xa1b2c3d4, link=127):
    return struct.pack(endian + "IHHIIII", magic, 2, 4, 0, 0, 65535, link)


def read_report(name, args, data=None):
    dest = scratch / (name + ".json")
    result = subprocess.run(["bash", analyzer, *args, "--json-out", dest], input=data,
                            stdout=subprocess.PIPE, check=True)
    report = json.loads(dest.read_bytes())
    assert report["schema"] == "dd-pocket-pcap-metadata-v1"
    return report["captures"], result.stdout.decode()


for endian, order in (("<", "little"), (">", "big")):
    for magic, scale in ((0xa1b2c3d4, 10**6), (0xa1b23c4d, 10**9)):
        label = f"{order}-{scale}"
        path = scratch / (label + ".pcap")
        record = struct.pack(endian + "IIII", 1700000000, scale // 4, len(beacon), len(beacon))
        original = header(endian, magic) + record + beacon
        path.write_bytes(original)
        (file_item,), _ = read_report(label + "-file", [path, *scope])
        (stream_item,), _ = read_report(label + "-stream", ["--stdin", *scope], original)
        assert file_item.pop("source") == str(path) and stream_item.pop("source") == "stream"
        assert file_item == stream_item
        assert file_item["first_epoch"] == file_item["last_epoch"] == 1700000000.25
        assert file_item["counts"] == {"pcap_records": 1, "analyzed_frames": 1}
        assert file_item["observation_status"] == "observed" and file_item["observation_reason"] is None
        (row,) = file_item["access_points"]
        assert (row["beacons"], row["rssi_avg_dbm"], row["frequency_mhz"]) == (1, -47, 2412)
        assert row["advertised"]["ssid"] == "Fixture"
        decoded = subprocess.run(["tcpdump", "-tt", "-nn", "-e", "-r", path], capture_output=True,
                                 text=True, env={**os.environ, "LC_ALL": "C"}, check=True)
        (line,) = decoded.stdout.splitlines()
        assert float(line.split()[0]) == file_item["first_epoch"]
        assert all(value in line for value in ("2412 MHz", "-47dBm signal", "Beacon (Fixture)"))
        assert path.read_bytes() == original
        print("PASS:", label, "file, stream and offline tcpdump agree")

empty = scratch / "header-only.pcap"
empty.write_bytes(header())
observed = scratch / "little-1000000.pcap"
(item,), message = read_report("empty", ["--stdin", *scope], empty.read_bytes())
assert item["observation_status"] == "insufficient_observations" and item["observation_reason"] == "empty_capture"
assert item["counts"] == {"pcap_records": 0, "analyzed_frames": 0}
assert item["first_epoch"] is None and item["access_points"] == [] and "Insufficient observations" in message
(filtered,), message = read_report("filtered", [observed, "--bssid", "02:00:00:00:00:09"])
assert filtered["observation_status"] == "insufficient_observations" and filtered["observation_reason"] == "no_usable_frames"
assert filtered["counts"] == {"pcap_records": 1, "analyzed_frames": 0, "outside_scope": 1}
assert filtered["access_points"] == [] and "zero usable frames" in message
bad_radio = header() + struct.pack("<IIII", 0, 0, 1, 1) + bytes(1)
(unusable,), _ = read_report("undecodable", ["--stdin", *scope], bad_radio)
assert unusable["observation_reason"] == "no_usable_frames" and unusable["counts"]["invalid_radiotap"] == 1
items, _ = read_report("mixed", [empty, observed, *scope])
assert [item["observation_status"] for item in items] == ["insufficient_observations", "observed"]

for name, invalid, expected in (
    ("pcapng", b"\x0a\x0d\x0d\x0a", "Only classic PCAP"),
    ("other-link", header(link=1), "link type 127"),
    ("short-global", header()[:12], "Truncated PCAP record"),
    ("short-payload", header() + struct.pack("<IIII", 0, 0, 2, 2) + b"x", "Truncated PCAP record"),
):
    dest = scratch / (name + ".json")
    bad = subprocess.run(["bash", analyzer, "--stdin", *scope, "--json-out", dest],
                         input=invalid, capture_output=True)
    assert bad.returncode != 0 and expected in bad.stderr.decode() and not dest.exists(), name
print("PASS: empty, filtered and mixed captures report their own outcome; malformed and unsupported inputs fail")
