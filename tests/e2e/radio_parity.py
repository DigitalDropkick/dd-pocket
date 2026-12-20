"""Compare each original envelope with the platform-independent Android decoder.

Use a private archive on the local machine. Only aggregate counts are printed.
The Java helper requires a JDK and the Android test org.json JAR.
"""
import argparse
from collections import Counter
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import threading
import zipfile

ROOT=Path(__file__).resolve().parents[2]
sys.path.insert(0,str(ROOT/"tools/pocket_sync"))
import radio_id
import reanalyze


def run(path, jar):
    sources=ROOT/"android/radio/java/com/digitaldropkick/radio"
    adapter=ROOT/"android/app/src/test/java/com/digitaldropkick/pocket/ReplayParity.java"
    with tempfile.TemporaryDirectory() as tmp, zipfile.ZipFile(path) as z:
        subprocess.run(["javac","-encoding","UTF-8","-cp",str(jar),"-d",tmp,
                        str(adapter),str(sources/"BroadcastFacts.java"),str(sources/"RadioCatalog.java")],check=True)
        checks=reanalyze.verify_members(z)
        c=reanalyze.Continuity(json.loads(z.read("manifest.json")))
        if not c.manifest["privacy_mask"]&16:raise ValueError("Private original archive required")
        with subprocess.Popen(["java","-Xmx256m","-cp",tmp+":"+str(jar),"com.digitaldropkick.pocket.ReplayParity"],
            stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.DEVNULL) as proc:
            failures=[]
            def send():
                try:
                    with z.open("records.jsonl") as f,proc.stdin as pipe:
                        for chunk in iter(lambda:f.read(262144),b""):pipe.write(chunk)
                except (OSError,ValueError,zipfile.BadZipFile):
                    failures.append("feed failed")
            writer=threading.Thread(target=send)
            writer.start()
            agreed=Counter()
            mismatch=Counter()
            try:
                for r in reanalyze.records(z,checks,c):
                    actual=json.loads(proc.stdout.readline())
                    ms=r.get("measurement") or {}
                    raw=ms.get("retained_original") or ms
                    src=r.get("source")
                    expected=None
                    if radio_id.eligible(src,raw.get("class") or r.get("event_type")):
                        expected=radio_id.classify(r)
                    group=src if src in ("Bluetooth LE","Bluetooth Classic","Native Wi-Fi","Android Wi-Fi","Phone Bluetooth","USB receiving radio","LoRa","Handset location provider") else "other"
                    if actual!=expected:mismatch[group]+=1
                    elif actual:agreed[group]+=1
                if proc.stdout.readline() or proc.wait(timeout=20) or failures:raise ValueError("Replay incomplete")
            finally:
                if proc.poll() is None:proc.terminate()
                writer.join(timeout=10)
            print(json.dumps(dict(rows=c.count,matched=agreed,mismatched=mismatch),sort_keys=True))
            return not mismatch


if __name__=="__main__":
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("archive",type=Path)
    p.add_argument("--json-jar",type=Path,required=True)
    a=p.parse_args()
    try:
        if not run(a.archive,a.json_jar):raise SystemExit(2)
    except (ValueError,KeyError,TypeError,OSError,zipfile.BadZipFile):
        raise SystemExit("Check archive and JVM replay prerequisites.") from None
