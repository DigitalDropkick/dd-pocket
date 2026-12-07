"""Run the built Finder locally on an explicitly selected owner's exported BLE asset.

Print aggregate statistics. Pipe only timestamp and RSSI to the Java oracle. No address,
location, message, or original observation is written to disk by this tool.
"""
import argparse
from collections import Counter, defaultdict
import json
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory
import zipfile

ROOT = Path(__file__).resolve().parents[1]

def inspect(path, asset):
    with zipfile.ZipFile(path) as z:
        assets = [json.loads(line) for line in z.open("context/asset.jsonl")]
        ids = [a["id"] for a in assets if a["name"].strip().casefold() == asset.strip().casefold()]
        if len(ids) != 1:
            raise ValueError("Choose one uniquely named registered asset.")
        records = (json.loads(line) for line in z.open("context/asset_identity.jsonl"))
        addresses = {r["addr"].upper() for r in records if r["asset_id"] == ids[0]
                     and r["protocol"] == "ble" and r["confidence"] == "verified"}
        if not addresses:
            raise ValueError("No verified BLE identity for this asset.")
        counts = Counter()
        series = defaultdict(list)
        for line in z.open("records.jsonl"):
            entry = json.loads(line)
            if entry.get("kind") != "observation" or entry.get("source") != "Bluetooth LE":
                continue
            row = entry.get("measurement", {}).get("retained_original") or {}
            if row.get("class") != "advertisement" or not row.get("addr"):
                continue
            addr = row["addr"].upper()
            counts[addr] += 1
            sid = entry.get("original_session_id") or row.get("session")
            signal = row.get("rssi")
            if (addr in addresses and sid and isinstance(signal,(float,int)) and -127 <= signal <= 126
                    and isinstance(row.get("at"), int) and row["at"] > 0):
                key = (addr, sid, row.get("receiver_id") or "Pocket handset")
                series[key].append((row["at"],signal))
    print(f"Advertisements {counts.total()}, exact addresses {len(counts)}, "
          f"one observation {sum(n == 1 for n in counts.values())}, "
          f"selected target {sum(map(len, series.values()))} rows across {len(series)} source/session series.", flush=True)
    return series

if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("zip")
    parser.add_argument("--asset", required=True)
    parser.add_argument("--jdk", required=True, type=Path)
    parser.add_argument("--classes", type=Path, default=ROOT/"android/app/build/intermediates/javac/debug/compileDebugJavaWithJavac/classes")
    parser.add_argument("--json-jar", type=Path, required=True,
                        help="org.json JVM jar already used by the Android unit tests")
    args=parser.parse_args()
    measured=inspect(args.zip,args.asset)
    with TemporaryDirectory() as tmp:
        src=ROOT/"tests/FinderArchiveCheck.java"
        subprocess.run([args.jdk/"bin/javac","-cp",args.classes,"-d",tmp,src],check=True)
        feed="".join(f"{index} {t} {power}\n" for index,rows in enumerate(measured.values()) for t,power in sorted(rows))
        subprocess.run([args.jdk/"bin/java","-cp",str(tmp)+":"+str(args.classes)+":"+str(args.json_jar),
                        "com.digitaldropkick.pocket.FinderArchiveCheck"],input=feed,text=True,check=True)
