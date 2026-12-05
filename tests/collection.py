"""Exercise the actual scheduler with a synthetic clock and survey subprocess."""
import contextlib
import fcntl
import io
import json
import os
import runpy
import sys
import tempfile
from pathlib import Path
from types import SimpleNamespace

scripts = Path(__file__).resolve().parents[1] / "scripts"
mod = runpy.run_path(str(scripts / "moncollect"))
args = SimpleNamespace(site="fixture", rounds=4, interval_min=3, window_min=12, import_verified=False)


def case(root, behavior):
    t = [0.]
    calls = []
    asked = []
    killed = []
    def sleep(seconds):
        t[0] += seconds
    def confirm(index, role, cutoff, stopped):
        asked.append(role)
        if behavior == "expire":
            t[0] = cutoff
        return "stop" if behavior == "decline" else "scan"
    class Child:
        def __init__(self, argv, stdout, **options):
            assert argv[1:] == ["--authorized"] and options["start_new_session"]
            calls.append(t[0])
            self.returncode = None
            self.end = t[0] + (1000 if behavior in ("limit","interrupt") else 1)
            folder = root / "rf-surveys" / f"20260101-00000{len(calls)}-fixture"
            folder.mkdir(parents=True)
            print("Survey directory:", folder, file=stdout, flush=True)
            (folder/"coverage.csv").write_text("frequency_mhz,status\n2412,attempted\n")
            (folder/"inventory.json").write_text('{"observations":[],"coverage":[]}')
            health = dict.fromkeys(("outcome","driver","association","android_wifi","global_ip"), "verified")
            if behavior == "failure":
                health.update(outcome="unverified", association="unverified", global_ip="unverified")
            (folder/"recovery.json").write_text(json.dumps(dict(health, schema="dd-pocket-recovery-v1")))
        def terminate(self):
            killed.append(1)
            self.end = t[0] + 2
        def poll(self):
            if t[0] >= self.end:
                self.returncode = 1 if behavior in ("failure","partial") or killed else 0
            return self.returncode
    state=mod["collect"](args, root, confirm, lambda: behavior == "interrupt" and t[0] > 1,
                         clock=lambda:t[0], sleep=sleep, runner=Child)
    assert state == json.loads(next(root.glob("collection-sessions/session-*/progress.json")).read_text())
    assert not (root/"inventory.sqlite3").exists() and not (root/"baselines").exists()
    if behavior == "ok":
        assert asked == ["training"]*3+["holdout"] and calls == [0,180,360,540]
        assert all(p["recovery_verified"] for p in state["passes"])
    if behavior == "failure":
        assert len(calls)==1 and state["passes"][0]["report_available"]
        assert state["passes"][0]["channel_attempts"] == {"2412":"attempted"}
    if behavior in ("limit","interrupt"):
        assert len(calls)==len(killed)==1 and state["passes"][0]["recovery_verified"]
    if behavior in ("decline","expire"):
        assert not calls
    return state["status"]

with tempfile.TemporaryDirectory() as tmp, contextlib.redirect_stdout(io.StringIO()):
    base = Path(tmp)
    for behavior, expected in dict(ok="completed", failure="recovery_unverified", partial="partial_survey",
            decline="cancelled", expire="window_ended", limit="window_ended", interrupt="cancelled").items():
        assert case(base/behavior/".local/share/dd-pocket", behavior) == expected
    active = base/"ok/.local/share/dd-pocket/collection-sessions/active.lock"
    with active.open("a") as lock:
        fcntl.flock(lock,fcntl.LOCK_EX)
        try: case(base/"ok/.local/share/dd-pocket", "decline")
        except ValueError as e: assert "active" in str(e)
        else: raise AssertionError("second session accepted")
print("PASS: bounded series, progress, stop, in-pass deadline and recovery, partial evidence and exclusive scheduling")

# Exercise the foreground entry point, a real private manifest, an actual inventory
# transaction and cancellation between observations. The only child survey is a fixture.
import pty
import select
import shutil
import signal
import subprocess
import time
with tempfile.TemporaryDirectory() as tmp:
    base=Path(tmp); home=base/"home"; bin_dir=base/"bin"; bin_dir.mkdir(); home.mkdir()
    for tool in ("moncollect","moninventory"): shutil.copy2(scripts/tool,bin_dir/tool)
    fixture=bin_dir/"monscan"
    fixture.write_text("""#!/bin/bash
set -eu
[[ $# == 1 && $1 == --authorized ]]
d="$HOME/.local/share/dd-pocket/rf-surveys/20260101-000001-fixture"
mkdir -p "$d"
echo "Survey directory: $d"
echo '{"schema":"dd-pocket-recovery-v1","driver":"verified","android_wifi":"verified","association":"verified","global_ip":"verified","outcome":"verified"}' > "$d/recovery.json"
echo '{"coverage":[{"frequency_mhz":2412,"valid_beacons":0,"status":"no_verified_beacons"}],"observations":[]}' > "$d/inventory.json"
""")
    fixture.chmod(0o755)
    env={k:v for k,v in os.environ.items() if not k.startswith("SSH_")};env["HOME"]=str(home)
    master,slave=pty.openpty()
    proc=subprocess.Popen([sys.executable,bin_dir/"moncollect","fixture","--rounds","4","--interval-min","3",
        "--window-min","12","--import-verified"],stdin=slave,stdout=slave,stderr=slave,env=env)
    os.close(slave)
    def until(needle):
        data=b""; end=time.monotonic()+8
        while needle not in data and time.monotonic()<end:
            if select.select([master],[],[],0.2)[0]: data+=os.read(master,8192)
        assert needle in data, data
    try:
        until(b"Type SCAN now");assert not (home/".local/share/dd-pocket/inventory.sqlite3").exists()
        os.write(master,b"SCAN\n");until(b"waiting | 1/4")
        public = json.loads((home/"DD-Pocket-Reports/collection.json").read_text())
        def cancel(site, session):
            return subprocess.run([sys.executable,bin_dir/"moncollect",site,"--cancel",session],
                                  env=env,capture_output=True,text=True)
        session = public["session_id"]
        assert cancel("other",session).returncode and cancel("fixture","../bad").returncode
        assert cancel("fixture",session).returncode == 0 and proc.wait(timeout=5)==1
        assert cancel("fixture",session).returncode
        state=json.loads((home/"DD-Pocket-Reports/collection.json").read_text())
        assert state["status"]=="cancelled" and state["passes"][0]["survey_id"]==1
        assert not (home/".local/share/dd-pocket/baselines").exists()
    finally:
        if proc.poll() is None:proc.terminate();proc.wait(timeout=5)
        os.close(master)
print("PASS: actual terminal confirmation, verified inventory import, cancel while waiting and dashboard progress")

# An unconfirmed first pass can be stopped through the typed dashboard request or local Ctrl+C.
for trigger in ("dashboard", "keyboard"):
    with tempfile.TemporaryDirectory() as tmp:
        home=Path(tmp)
        env={k:v for k,v in os.environ.items() if not k.startswith("SSH_")}
        env["HOME"]=str(home)
        master,slave=pty.openpty()
        proc=subprocess.Popen([sys.executable,scripts/"moncollect","fixture"],stdin=slave,stdout=slave,stderr=slave,env=env)
        os.close(slave)
        try:
            until(b"Type SCAN now")
            receipt=home/"DD-Pocket-Reports/collection.json"
            current=json.loads(receipt.read_text())
            assert current["status"]=="awaiting_operator"
            if trigger=="dashboard":
                subprocess.run([sys.executable,scripts/"moncollect","fixture","--cancel",current["session_id"]],check=True,env=env)
            else:
                proc.send_signal(signal.SIGINT)
            assert proc.wait(timeout=5)==1
            final=json.loads(receipt.read_text())
            assert final["status"]=="cancelled" and final["passes"]==[]
        finally:
            if proc.poll() is None:proc.terminate();proc.wait(timeout=5)
            os.close(master)
print("PASS: dashboard cancellation at first confirmation and independent local interrupt leave zero passes")

# Exercise the actual GUI consent rendezvous with a virtual clock and no radio subprocess.
with tempfile.TemporaryDirectory() as tmp:
    root = Path(tmp) / ".local/share/dd-pocket"
    gui_args = SimpleNamespace(**vars(args), dashboard=True)
    clock = [0.]
    selected = []
    def gui_sleep(delay):
        clock[0] += delay
        receipts = list((root / "collection-sessions").glob("session-*/progress.json"))
        if not receipts:
            return
        state = json.loads(receipts[0].read_text())
        if state["status"] != "awaiting_operator" or selected:
            return
        auth = state["approval"]
        sid = state["session_id"]
        try:
            mod["approve_pass"](root, "fixture", sid, auth["pass"], "0" * 32)
        except ValueError:
            pass
        else:
            raise AssertionError("Unrelated approval accepted")
        mod["approve_pass"](root, "fixture", sid, auth["pass"], auth["nonce"])
        try:
            mod["approve_pass"](root, "fixture", sid, auth["pass"], auth["nonce"])
        except FileExistsError:
            pass
        else:
            raise AssertionError("Consent reused")
        selected.append(auth["pass"])
    class FailedObservation:
        def __init__(self, *args, **kwargs):
            self.returncode = 1
        def poll(self):
            return self.returncode
        def wait(self, **kwargs):
            return self.returncode
    final = mod["collect"](gui_args, root, None, lambda: False, lambda: clock[0], gui_sleep, FailedObservation)
    assert selected == [1] and len(final["passes"]) == 1 and final["status"] == "recovery_unverified"
print("PASS GUI consent binds one exact pass; stop after unverified recovery")
