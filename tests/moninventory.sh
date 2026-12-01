#!/usr/bin/env bash
set -euo pipefail
here=$(cd -- "$(dirname -- "$0")" && pwd)
fixture=$(mktemp -d)
trap 'rm -rf -- "$fixture"' EXIT
export HOME="$fixture/home"
mkdir -p "$HOME"
python - "$fixture" <<'PY'
from pathlib import Path
import sys,json
base=Path(sys.argv[1])
def row(b,f):
    return dict(bssid=b,frequency_mhz=f,ssid="Synthetic",samples=2,rssi_min=-50,rssi_max=-40,rssi_avg=-45)
def save(name,rows,coverage):
    p=base/name
    p.mkdir()
    (p/"inventory.json").write_text(json.dumps(dict(observations=rows,coverage=[dict(frequency_mhz=f,status=s,valid_beacons=n) for f,s,n in coverage])))
save("20261201-120000-test",[row("02:00:00:00:00:01",2412),row("02:00:00:00:00:02",5200)],[("2412","observed",2),("5200","observed",2)])
save("20261201-120100-test",[row("02:00:00:00:00:03",2412)],[(2412,"observed",2),(5200,"no_verified_beacons",0)])
save("20261201-120200-bad",[row("02:00:00:00:00:03",2412)],[(2412,"observed",3)])
save("20261201-120300-duplicate",[row("02:00:00:00:00:03",2412)],[(2412,"observed",2),("2412","observed",2)])
PY
run() { bash "$here/../scripts/moninventory" "$@"; }
run import lab "$fixture/20261201-120000-test"
run import lab "$fixture/20261201-120000-test"
run import lab "$fixture/20261201-120100-test"
run label lab 02:00:00:00:00:03 "Known test AP"
run compare lab > "$fixture/compare.txt"
cat "$fixture/compare.txt"
grep -Fq "Known test AP" "$fixture/compare.txt"
grep -Fq "Not comparable: prior observations on unverified frequencies:" "$fixture/compare.txt"
if run import lab "$fixture/20261201-120200-bad"; then
    echo "FAIL: inconsistent report accepted" >&2; exit 1
fi
if run import lab "$fixture/20261201-120300-duplicate"; then
    echo "FAIL: duplicate normalized frequency accepted" >&2; exit 1
fi
if run import other "$fixture/20261201-120000-test"; then
    echo "FAIL: site reassignment accepted" >&2; exit 1
fi
python - <<'PY'
import sqlite3
from pathlib import Path
db=sqlite3.connect(Path.home()/".local/share/dd-pocket/inventory.sqlite3")
assert db.execute("SELECT COUNT(*) FROM surveys").fetchone()[0]==2
assert db.execute("SELECT COUNT(*) FROM observations").fetchone()[0]==3
assert db.execute("SELECT COUNT(*) FROM labels").fetchone()[0]==1
print("PASS: inventory imports, idempotence, site isolation, label, comparison and count validation")
PY
