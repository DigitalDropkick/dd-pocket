#!/usr/bin/env bash
set -euo pipefail
here=$(cd -- "$(dirname -- "$0")" && pwd)
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
python - "$tmp" <<'PY'
import struct,sys
from pathlib import Path
p=Path(sys.argv[1])
ap=bytes.fromhex("020000000001")
other=bytes.fromhex("020000000002")
station=bytes.fromhex("020000000003")
broadcast=b"\xff"*6
def rt(rssi,flags=0):
    return struct.pack("<BBHIBBH Hbb".replace(" ",""),0,0,16,0x6e,flags,12,2412,0,rssi,-94)
def frame(fc,a1,a2,a3):
    return struct.pack("<HH",fc,0)+a1+a2+a3+b"\0\0"
beacon=frame(0x80,broadcast,ap,ap)+struct.pack("<QHH",0,100,17)+b"\0\x03Lab"
data=frame(0x4108,ap,station,other)+b"PRIVATE_PAYLOAD"
retry=frame(0x4a08,station,ap,other)+b"PRIVATE_PAYLOAD"
out=frame(0x80,broadcast,other,other)+struct.pack("<QHH",0,100,1)+b"\0\x03Out"
records=[rt(-30)+beacon,rt(-40)+data,rt(-50)+retry,rt(-20,0x40)+beacon,rt(-10)+out]
head=struct.pack("<IHHIIII",0xa1b2c3d4,2,4,0,0,65535,127)
with (p/"lab.pcap").open("wb") as f:
    f.write(head)
    for i,b in enumerate(records):
        f.write(struct.pack("<IIII",1700000000+i,0,len(b),len(b)))
        f.write(b)
(p/"broken.pcap").write_bytes(head+b"\0")
PY
bash "$here/../scripts/monpcap" "$tmp/lab.pcap" --bssid 02:00:00:00:00:01 --json-out "$tmp/out.json"
bash "$here/../scripts/monpcap" --stdin --bssid 02:00:00:00:00:01 --json-out "$tmp/stream.json" < "$tmp/lab.pcap"
if bash "$here/../scripts/monpcap" "$tmp/broken.pcap"; then
    echo "FAIL: malformed capture accepted" >&2; exit 1
fi
python - "$tmp" <<'PY'
import json,sys
from pathlib import Path
p=Path(sys.argv[1])
raw=(p/"out.json").read_text()
r=json.loads(raw)["captures"][0]
g=r["access_points"][0]
assert len(r["access_points"])==1
assert r["counts"]==dict(pcap_records=5,analyzed_frames=3,reported_bad_fcs=1,outside_scope=1)
assert g["frames"]==3 and g["beacons"]==1 and g["data_frames"]==2
assert g["rssi_avg_dbm"]==-40 and g["reported_noise_avg_dbm"]==-94
assert g["observed_data_retry_pct"]==50 and g["protected_data"]==2
assert g["to_ap_data"]==1 and g["from_ap_data"]==1
assert g["advertised"]["ssid"]=="Lab"
assert g["advertised"]["beacon_interval_tu"]==100
assert "PRIVATE_PAYLOAD" not in raw and "02:00:00:00:00:03" not in raw
assert json.loads((p/"stream.json").read_text())["captures"][0]["access_points"]==r["access_points"]
print("PASS: radiotap PCAP, scoped aggregation, stream parity, bad FCS, retry flags, payload exclusion and malformed-file rejection")
PY
python "$here/pcap_formats.py" "$tmp"
