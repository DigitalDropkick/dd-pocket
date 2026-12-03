"""The live projection uses the dwell clock and preserves partial coverage and final recovery."""
import json
import os
from pathlib import Path
import subprocess
import tempfile

script=Path(__file__).resolve().parents[1]/"scripts/monreport"
with tempfile.TemporaryDirectory() as directory:
    home=Path(directory)
    env={**os.environ,"HOME":str(home),"DD_FIELD_SITE":"fixture"}
    folder=home/".local/share/dd-pocket/rf-surveys/20250101-100000-fixture"
    folder.mkdir(parents=True)
    (folder/"coverage.csv").write_text("frequency_mhz,status\n2412,attempted\n5200,tune_failed\n")
    log=folder/"2412.log"
    log.write_text("100 2412 MHz -73dBm signal BSSID:02:00:00:00:00:01 Beacon (Fixture) ESS\n")
    os.utime(log,(1700000000,1700000000))
    def call(op,arg):
        subprocess.run(["bash",script,op,folder,arg],env=env,check=True)
        return json.loads((home/"DD-Pocket-Reports/rf-wifi.json").read_text())
    d=call("--field-channel","2412")
    assert d["state"]=="dwell" and d["site"]=="fixture"
    assert d["channels"]["2412"]["time"]==1700000000 and d["channels"]["2412"]["observations"][0]["samples"]==1
    d=call("--field-channel","5200");assert d["channels"]["5200"]["status"]=="tune_failed"
    d=call("--field-end","recovery_unverified");assert len(d["channels"])==2 and d["state"]=="recovery_unverified"
    assert not (home/".local/share/dd-pocket/inventory.sqlite3").exists()
print("PASS native dwell source timestamp, failure coverage and terminal recovery state")
