#!/usr/bin/env bash
set -euo pipefail
here=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)
fixture=$(mktemp -d)
trap 'rm -rf -- "$fixture"' EXIT
cat > "$fixture/coverage.csv" <<'EOF'
frequency_mhz,status
2412,attempted
5200,attempted
5220,tune_failed
EOF
cat > "$fixture/2412.log" <<'EOF'
12:00:01 1us tsft 6.0 Mb/s 2412 MHz 11g -30dBm signal -94dBm noise BSSID:02:00:00:00:00:01 DA:ff:ff:ff:ff:ff:ff Beacon (Lab) [6.0*] ESS CH: 1
12:00:02 2us tsft 6.0 Mb/s 2412 MHz 11g -40dBm signal -94dBm noise BSSID:02:00:00:00:00:01 DA:ff:ff:ff:ff:ff:ff Beacon (Lab) [6.0*] ESS CH: 1
12:00:03 3us tsft 6.0 Mb/s 2412 MHz 11g -50dBm signal BSSID:02:00:00:00:00:02 Beacon () [6.0*] ESS
12:00:04 4us tsft bad-fcs 6.0 Mb/s 2412 MHz 11g -20dBm signal BSSID:02:00:00:00:00:03 Beacon (Bad) [6.0*] ESS
12:00:05 5us tsft 6.0 Mb/s 5200 MHz 11a -20dBm signal BSSID:02:00:00:00:00:04 Beacon (WrongFreq) [6.0*] ESS
12:00:06 6us tsft 6.0 Mb/s 2412 MHz 11g -60dBm signal BSSID:02:00:00:00:00:05 Beacon (=1+1) [6.0*] ESS
EOF
: > "$fixture/5200.log"
bash "$here/../scripts/monreport" "$fixture"
python - "$fixture" <<'PY'
import csv, json, sys
from pathlib import Path
p = Path(sys.argv[1])
d = json.loads((p / "inventory.json").read_text())
rows = d["observations"]
assert len(rows) == 3, rows
assert all(type(c["frequency_mhz"]) is int for c in d["coverage"])
assert rows[0]["samples"] == 2 and rows[0]["rssi_avg"] == -35.0
assert rows[1]["ssid"] == ""
assert d["coverage"][0]["other_frequency_frames"] == 1
assert d["coverage"][1]["status"] == "no_verified_beacons"
assert d["coverage"][2]["status"] == "tune_failed"
with (p / "inventory.csv").open() as f:
    assert list(csv.DictReader(f))[-1]["ssid"] == "'=1+1"
print("PASS: RSSI aggregation, empty SSID, bad FCS rejection, frequency validation, coverage, safe CSV")
PY

# End-to-end: import the actual report generated above in an isolated HOME.
mkdir -p "$fixture/20261201-120000-report" "$fixture/home"
cp "$fixture/inventory.json" "$fixture/20261201-120000-report/"
HOME="$fixture/home" bash "$here/../scripts/moninventory" import synthetic "$fixture/20261201-120000-report"
HOME="$fixture/home" python - <<'PY'
import sqlite3
from pathlib import Path
with sqlite3.connect(Path.home()/".local/share/dd-pocket/inventory.sqlite3") as db:
    assert db.execute("SELECT COUNT(*) FROM observations").fetchone()[0] == 3
    assert db.execute("SELECT SUM(valid_beacons) FROM coverage").fetchone()[0] == 4
print("PASS: generated native report imports into SQLite")
PY

mkdir "$fixture/empty"
cp "$fixture/coverage.csv" "$fixture/empty/"
: > "$fixture/empty/2412.log"
bash "$here/../scripts/monreport" "$fixture/empty" > "$fixture/empty-result"
grep -Fq "Insufficient observations: zero verified beacons" "$fixture/empty-result"
grep -Fq "Frequencies with verified beacons: 0/3" "$fixture/empty-result"
grep -Fq "5200 MHz: missing_log" "$fixture/empty-result"
grep -Fq "5220 MHz: tune_failed" "$fixture/empty-result"
echo "PASS: empty native report explains missing and failed coverage"
