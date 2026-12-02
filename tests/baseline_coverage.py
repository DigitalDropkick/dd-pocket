"""Exercise approval, legacy references and coverage gaps in a temporary inventory."""

import json
import os
import shlex
import sqlite3
import subprocess
import sys
from pathlib import Path

scripts = Path(__file__).resolve().parents[1] / "scripts"
scratch = Path(sys.argv[1]) / "coverage-cases"
scratch.mkdir()
home = scratch / "home"
home.mkdir()
store = home / ".local/share/dd-pocket"


def run(tool, *args, answer=None, expected=0):
    command = ["bash", str(scripts / tool), *map(str, args)]
    if answer is not None:
        # --confirm reads /dev/tty, as it does when launched from FieldKit.
        command = ["script", "-qec", shlex.join(command), os.devnull]
    result = subprocess.run(command, input=answer, capture_output=True, text=True,
                            env={**os.environ, "HOME": str(home)}, timeout=10)
    output = result.stdout + result.stderr
    assert result.returncode == expected, (command, result.returncode, output)
    return output


def survey(site, number, channels, address="02:00:00:00:00:01"):
    folder = scratch / f"20261201-1300{number:02d}-{site}"
    folder.mkdir()
    coverage, observations = [], []
    for frequency, status in channels.items():
        samples = 25 if status == "observed" else 0
        coverage.append(dict(frequency_mhz=frequency, status=status, valid_beacons=samples))
        if samples:
            observations.append(dict(frequency_mhz=frequency, bssid=address, ssid="Fixture", samples=samples,
                                     rssi_min=-45, rssi_avg=-45, rssi_max=-45))
    (folder / "inventory.json").write_text(json.dumps(dict(coverage=coverage, observations=observations)))
    run("moninventory", "import", site, folder)


assert "Insufficient observations: no inventory" in run("monbaseline", "create", "blind", "empty", expected=1)
assert not store.exists()
for number in (1, 2, 3):
    survey("blind", number, {2412: "no_verified_beacons", 5200: "tune_failed"})
for flags, answer in (([], None), (["--approve"], None), (["--confirm"], "YES\n")):
    output = run("monbaseline", "create", "blind", "empty", *flags, answer=answer, expected=1)
    assert "Insufficient observations" in output and "2412 (0/3)" in output
    assert "Type YES" not in output
    assert not (store / "baselines/blind/empty.json").exists()

# Reconstruct the exact v1 membership an older release would have saved.
database = store / "inventory.sqlite3"
with sqlite3.connect(database) as db:
    db.row_factory = sqlite3.Row
    members = [dict(row) for row in db.execute("SELECT id,captured,digest FROM surveys WHERE site='blind' ORDER BY id")]
legacy = store / "baselines/blind/legacy.json"
legacy.parent.mkdir(parents=True)
legacy.write_text(json.dumps(dict(schema="dd-pocket-baseline-v1", site="blind", name="legacy", surveys=members)))
frozen = legacy.read_bytes()
survey("blind", 4, {2412: "observed"})
database_before = database.read_bytes()
for action in ("show", "check"):
    output = run("monbaseline", action, "blind", "legacy")
    assert "frozen reference contains zero verified beacons" in output
    if action == "check":
        assert "Comparison status: insufficient_observations" in output
        assert "25 samples" in output and "Review: new AP" not in output
assert legacy.read_bytes() == frozen and database.read_bytes() == database_before
print("PASS: both approvals refuse empty coverage; legacy reference and inventory survive read-only checks")

survey("partial", 1, {2412: "observed", 5200: "no_verified_beacons"})
survey("partial", 2, {2412: "observed", 5200: "capture_failed"})
survey("partial", 3, {2412: "missing_log", 5200: "observed"})
ref = store / "baselines/partial/normal.json"
output = run("monbaseline", "create", "partial", "normal", "--confirm", answer="NO\n")
assert not ref.exists() and "Cancelled" in output
assert "2412 (2/3)" in output and "5200 (1/3)" in output
assert "1/2 frequencies verified" in output
assert output.index("5200 capture_failed") < output.index("Type YES")
run("monbaseline", "create", "partial", "normal", "--confirm", answer="YES\n")
frozen = ref.read_bytes()
assert "No later survey available" in run("monbaseline", "check", "partial", "normal")
survey("partial", 4, {5745: "observed"})
assert "Insufficient observations for comparison" in run("moninventory", "compare", "partial")
output = run("monbaseline", "check", "partial", "normal")
assert "Comparison status: insufficient_observations" in output and "Review: new AP" not in output
survey("partial", 5, {2412: "observed", 5200: "observed"}, address="02:00:00:00:00:09")
output = run("monbaseline", "check", "partial", "normal")
assert "Priority review covers these frequencies (MHz): 2412\n" in output
assert "Review: new AP observations on repeatedly observed frequencies (5+ samples): 1" in output
assert "frequency verified in 1/3 reference surveys" in output
survey("partial", 6, {2412: "tune_failed", 5200: "no_verified_beacons"})
output = run("monbaseline", "check", "partial", "normal")
assert "current survey contains zero verified beacons" in output and "Review: new AP" not in output
assert "without verified current coverage (MHz): 2412" in output
assert ref.read_bytes() == frozen
for number, freq in enumerate((2412, 5200, 5745), start=1):
    survey("once", number, {freq: "observed"})
output = run("monbaseline", "create", "once", "limited", "--approve")
assert "no frequency had verified beacons in two surveys" in output
survey("once", 4, {5745: "observed"})
output = run("monbaseline", "check", "once", "limited")
assert "Comparison status: insufficient_observations" in output and "Review: new AP" not in output
print("PASS: interactive coverage preview, cancellation, site isolation, partial, disjoint and empty current surveys")

with sqlite3.connect(database) as db:
    ids = [str(x[0]) for x in db.execute("SELECT id FROM surveys WHERE site='partial' ORDER BY captured")]
    foreign = db.execute("SELECT id FROM surveys WHERE site='blind' LIMIT 1").fetchone()[0]
opts = ["--count", 3, "--holdout-id", ids[4], "--training-ids", ids[0], ids[1], ids[3]]
run("monbaseline", "create", "partial", "reserved", *opts, "--approve")
saved = store / "baselines/partial/reserved.json"
before = saved.read_bytes()
assert {str(s["id"]) for s in json.loads(before)["surveys"]} == {ids[0],ids[1],ids[3]}
assert "ID " + ids[4] in run("monbaseline", "check", "partial", "reserved", "--survey-id", ids[4])
assert "No later survey" in run("monbaseline", "check", "partial", "reserved", "--survey-id", ids[0])
run("monbaseline", "check", "partial", "reserved", "--survey-id", foreign, expected=1)
run("monbaseline", "create", "partial", "wrong", "--holdout-id", ids[4], "--training-ids", ids[0],ids[1],ids[5],"--approve",expected=1)
assert saved.read_bytes() == before and "ID " + ids[4] in run("moninventory","history","partial")
print("PASS: exact training IDs and held-out comparison across later imports; cross-site and future rows refused")
