"""Generate only synthetic, producer-created reports for Android's JVM tests."""

import json
import os
import subprocess
import sys
import tempfile
from pathlib import Path

repo = Path(__file__).resolve().parents[1]
destination = Path(sys.argv[1]) / "dashboard"
destination.mkdir(parents=True, exist_ok=True)

with tempfile.TemporaryDirectory() as temporary:
    base = Path(temporary)
    home, prefix = base / "home", base / "prefix"
    home.mkdir()
    (prefix / "bin").mkdir(parents=True)
    environment = {**os.environ, "HOME": str(home), "PREFIX": str(prefix)}

    def run(*argv):
        return subprocess.check_output(argv, env=environment, text=True)

    run("bash", repo / "install.sh", "--apply")
    helper = prefix / "bin/dd-pocket-backend"
    for name, action in (("status", "status"), ("commands", "list-commands")):
        (destination / (name + ".txt")).write_text(run("bash", helper, action))

    run(sys.executable, repo / "tests/pcap_formats.py", base)
    for name, source in (("empty", "empty"), ("filtered", "filtered"), ("mixed", "mixed"),
                         ("observed", "little-1000000-file")):
        doc = json.loads((base / (source + ".json")).read_text())
        for capture in doc["captures"]:
            capture["source"] = "fixture"
        (destination / (name + ".json")).write_text(json.dumps(doc))
        if name in ("empty", "observed"):
            # Earlier v1 producers omitted the new status fields and zero counters.
            capture = doc["captures"][0]
            del capture["observation_status"], capture["observation_reason"]
            capture["counts"] = {k: v for k, v in capture["counts"].items() if v}
            (destination / ("legacy-" + name + ".json")).write_text(json.dumps(doc))

    for name, log in (("native-empty", ""), ("native-partial",
            "12:00:00 2412 MHz -47dBm signal BSSID:02:00:00:00:00:01 Beacon (Fixture) ESS\n")):
        folder = base / name
        folder.mkdir()
        (folder / "coverage.csv").write_text("frequency_mhz,status\n2412,attempted\n5200,tune_failed\n")
        (folder / "2412.log").write_text(log)
        run("bash", prefix / "bin/monreport", folder)
        (destination / (name + ".json")).write_bytes((folder / "inventory.json").read_bytes())

    # Use the same production converters and recovery function as the handset.
    for i in range(1,5):
        folder=base/f"20260101-00000{i}-fixture"
        folder.mkdir()
        (folder/"coverage.csv").write_text("frequency_mhz,status\n2412,attempted\n5200,tune_failed\n")
        addr=f"02:00:00:00:00:{1 if i<4 else 2:02d}"
        (folder/"2412.log").write_text((f"00:00:01 2412 MHz -47dBm signal BSSID:{addr} Beacon (Fixture) ESS\n")*6)
        run("bash",prefix/"bin/monreport",folder)
        run("bash",prefix/"bin/moninventory","import","fixture",folder)
    run("bash",prefix/"bin/monbaseline","create","fixture","quiet","--holdout-id","4","--training-ids","1","2","3","--approve")
    run("bash",prefix/"bin/moninventory","label","fixture","02:00:00:00:00:01","Bench access point")
    run(sys.executable,prefix/"bin/monreview","fixture","quiet","--survey-id","4")
    (destination/"site-review.json").write_bytes((home/"DD-Pocket-Reports/site-review.json").read_bytes())
    # The shell regression exports only its explicitly synthetic diagnostic receipt.
    subprocess.run(["bash",repo/"tests/radio-common.sh"],env={**environment,"DD_TEST_RECEIPT":str(destination/"recovery-failed.json")},
                   check=True,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
