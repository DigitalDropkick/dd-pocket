#!/usr/bin/env bash
set -euo pipefail
here=$(cd -- "$(dirname -- "$0")" && pwd)
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
export HOME="$tmp/home"
mkdir -p "$HOME"
python - "$tmp" <<'PY'
import json,sys
from pathlib import Path
base=Path(sys.argv[1])
def row(b,f,n=6,avg=-50):
    return dict(bssid=b,frequency_mhz=f,ssid="Synthetic lab",samples=n,rssi_min=avg,rssi_max=avg,rssi_avg=avg)
a="02:00:00:00:00:01"
b="02:00:00:00:00:02"
c="02:00:00:00:00:03"
d="02:00:00:00:00:04"
for i in range(1,5):
    p=base/f"20261201-12000{i}-fixture"
    p.mkdir()
    rows=[row(a,2412),row(b,5200)] if i<4 else [row(c,2412),row(d,2412,1)]
    counts={f:sum(r["samples"] for r in rows if r["frequency_mhz"]==f) for f in (2412,5200)}
    coverage=[dict(frequency_mhz=f,status="observed" if n else "no_verified_beacons",valid_beacons=n) for f,n in counts.items()]
    (p/"inventory.json").write_text(json.dumps(dict(observations=rows,coverage=coverage)))
PY
inventory() { bash "$here/../scripts/moninventory" "$@"; }
baseline() { bash "$here/../scripts/monbaseline" "$@"; }
inventory import lab "$tmp/20261201-120001-fixture"
if baseline create lab normal --approve; then echo "FAIL: insufficient surveys accepted"; exit 1; fi
inventory import lab "$tmp/20261201-120002-fixture"
inventory import lab "$tmp/20261201-120003-fixture"
inventory label lab 02:00:00:00:00:01 "Owned AP A"
inventory label lab 02:00:00:00:00:02 "Owned AP B"
baseline create lab normal
ref="$HOME/.local/share/dd-pocket/baselines/lab/normal.json"
[[ ! -e "$ref" ]]
baseline create lab normal --approve
before=$(sha256sum "$ref")
baseline check lab normal | grep -F "No later survey available"
if baseline create lab normal --approve; then echo "FAIL: overwrite accepted"; exit 1; fi
inventory import lab "$tmp/20261201-120004-fixture"
baseline check lab normal > "$tmp/result"
cat "$tmp/result"
grep -Fq "Review: new AP observations on repeatedly observed frequencies (5+ samples): 1" "$tmp/result"
grep -Fq "Limited evidence: other new observations: 1" "$tmp/result"
grep -Fq "Labeled APs not observed on verified frequencies: 1" "$tmp/result"
grep -Fq "Labeled APs not comparable due to coverage: 1" "$tmp/result"
[[ "$(sha256sum "$ref")" == "$before" ]]
echo "PASS: explicit approval, frozen baseline, minimum surveys, coverage-aware comparison and no automatic learning"
python "$here/baseline_coverage.py" "$tmp"
