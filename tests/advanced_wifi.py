"""Exercise the installed monitor commands using fake root responses and synthetic beacons only."""
import json
import os
from pathlib import Path
import subprocess
import tempfile
import time
import unittest

REPO = Path(__file__).resolve().parents[1]
FAKE_ROOT = """#!/usr/bin/env python3
import os, sys
c=sys.argv[2]
if os.environ.get("ROOT_CALLS"):
    with open(os.environ["ROOT_CALLS"],"a") as log: print(c,file=log)
mode=os.environ.get("PEER_MODE","online")
if c=="id -u": print("0" if mode!="noroot" else "2000")
elif c=="ip -o link show":
    if mode=="wired_only": print("3: rndis0: <UP>\\n4: wlan0: <UP>")
    else: print("3: bt-pan: <UP>\\n4: wlan0: <UP>\\n5: tun0: <UP>")
elif c=="ip -4 -o addr show dev rndis0 scope global": print("3: rndis0 inet 192.0.2.5/24 scope global")
elif c=="ip -4 route show table all dev rndis0": print("192.0.2.0/24 dev rndis0 scope link")
elif c=="ip -4 neigh show dev rndis0":
    for addr,state in (("192.0.2.8","REACHABLE"),("192.0.2.9","FAILED"),("192.0.2.255","STALE"),
                       ("198.51.100.8","STALE"),("192.0.2.5","STALE"),("192.0.2.0","STALE"),
                       ("192.0.2.8","STALE")): print(addr+" dev rndis0 lladdr 02:00:5e:00:53:01 "+state)
elif c=="ip -4 route show table all dev bt-pan":
    if mode=="local_only": print("192.0.2.0/24 dev bt-pan scope link")
    else: print("default via 192.0.2.1 dev bt-pan table 102")
elif c=="ip -4 -o addr show dev bt-pan scope global": print("3: bt-pan inet 192.0.2.5/24 scope global")
elif c.startswith("ip -4 route get "):
    peer=c.split()[4]
    if mode=="wired_only":
        print(peer+" dev rndis0");sys.exit(0)
    if mode=="local_only" and peer!="192.0.2.8": sys.exit(1)
    print(peer+" dev "+("wlan0" if mode=="wrongroute" else "bt-pan"))
elif c.startswith("/system/bin/ping -I bt-pan "):
    if mode=="local_only" and c.split()[-1]!="192.0.2.8": sys.exit(1)
    sys.exit(int(mode=="offline"))
elif c.startswith("/system/bin/ping -I rndis0 "):
    sys.exit(int(c.split()[-1]!="192.0.2.8"))
elif c=="cat /sys/module/wlan/parameters/con_mode": print("0")
elif c.endswith("dev wlan0 info"): print("type managed\\ntxpower 9.00 dBm")
elif c.endswith("cmd wifi status"): print("Wifi is enabled")
elif c.endswith("dev wlan0 link"): print("Not connected." if mode=="noap" else "Connected to 02:00:5e:00:53:01")
elif c=="ip -o addr show dev wlan0 scope global":
    if mode!="noap": print("3: wlan0 inet 198.51.100.5/24 scope global")
else: sys.exit(1)
"""
COLLECTOR = """set -eu
out=$(mktemp -d "$HOME/.local/share/dd-pocket/rf-surveys/20260101-120000-XXXXXX")
echo "Survey directory: $out"
echo "Listening on 2412 MHz..."
printf '%s\\n' "$@" > "$HOME/fixture-args"
finish(){
  echo '{"outcome":"verified","driver":"verified","android_wifi":"verified","association":"verified","global_ip":"verified","internet":"not_tested"}' > "$out/recovery.json"
  echo '{"observations":[{"frequency_mhz":2412,"rssi_avg":-60,"samples":3}],"coverage":[{"frequency_mhz":2412,"valid_beacons":3,"status":"observed"}]}' > "$out/inventory.json"
}
trap 'finish; exit 143' TERM
for i in $(seq 1 "$FAKE_DWELL"); do sleep .1; done
finish
"""


class MonitorTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.base = Path(temp.name)
        self.home = self.base / "home"
        self.tools = self.base / "mock"
        self.tools.mkdir()
        self.bin = self.base / "prefix/bin"
        self.bin.mkdir(parents=True)
        self.home.mkdir()
        self.env = os.environ | {"HOME": str(self.home), "PREFIX": str(self.bin.parent),
                                "PATH": str(self.tools)+":"+os.environ["PATH"], "FAKE_DWELL":"1"}
        for tool in ("iw","tcpdump","su"):
            f=self.tools/tool
            f.write_text(FAKE_ROOT if tool=="su" else "#!/bin/sh\nexit 1\n")
            f.chmod(0o755)
        subprocess.run(["bash", REPO/"install.sh","--apply"],env=self.env,stdout=subprocess.DEVNULL,check=True)
        (self.bin/"monscan").write_text(COLLECTOR)
        (self.home/".local/share/dd-pocket/rf-surveys").mkdir(parents=True)
        self.backend=["bash",str(self.bin/"dd-pocket-backend")]
        self.digest=subprocess.check_output(self.backend+["status"],env=self.env,text=True).split()[-1]
        self.sid="1"*32

    def request(self,*args,ok=True,mode="online"):
        r=subprocess.run(self.backend+["monitor",self.digest,*args],env=self.env|{"PEER_MODE":mode},
                         capture_output=True,text=True,timeout=15)
        self.assertEqual(r.returncode==0,ok,(args,r.stdout,r.stderr))
        doc=json.loads(r.stdout)
        self.assertEqual(doc["schema"],"dd-pocket-advanced-wifi-v1")
        return doc

    def configure(self):
        return self.request("configure","bt-pan","192.0.2.1")

    def test_preflight_does_not_write_and_configuration_is_verified(self):
        initial=self.request("inspect")
        self.assertTrue(initial["root"] and initial["restore"])
        self.assertFalse(initial["ready"])
        self.assertEqual(initial["interfaces"],[{"interface":"bt-pan","ipv4":True,"gateway":"192.0.2.1"}])
        file=self.home/".config/dd-pocket/recovery-peer"
        self.assertFalse(file.exists())
        self.assertTrue(self.configure()["ready"])
        for peer,mode in (("192.0.2.5","online"),("192.0.2.255","online"),("127.0.0.1","online"),
                          ("192.0.2.18","wrongroute"),("192.0.2.9","offline"),("bad;echo","online")):
            self.request("configure","bt-pan",peer,ok=False,mode=mode)
            self.assertEqual(file.read_text(),"bt-pan 192.0.2.1\n")
        self.request("configure","wlan0","192.0.2.1",ok=False)
        self.assertFalse(self.request("inspect",mode="noroot")["ready"])
        self.assertEqual(self.request("start",self.sid,"quick",mode="offline")["state"],"blocked")
        self.assertFalse(list((self.home/".local/share/dd-pocket/rf-surveys").iterdir()))

    def test_local_peer_without_internet_gateway(self):
        preflight = self.request("inspect", mode="local_only")
        self.assertEqual(preflight["interfaces"], [{"interface": "bt-pan", "ipv4": True, "gateway": ""}])
        self.assertFalse(preflight["ready"])
        configured = self.request("configure", "bt-pan", "192.0.2.8", mode="local_only")
        self.assertTrue(configured["peer_verified"] and configured["ready"])
        result = self.request("start", self.sid, "quick", mode="local_only")
        self.assertEqual(result["state"], "complete")
        saved = self.request("export", self.sid, mode="local_only")
        report = json.loads((self.home / "DD-Pocket-Reports" / saved["file"]).read_text())
        self.assertEqual(report["recovery"]["outcome"], "verified")
        self.assertEqual(report["recovery"]["internet"], "not_tested")

    def test_wired_peer_suggestion_requires_owner_selection_and_bound_reply(self):
        before=self.request("inspect",mode="wired_only")
        self.assertEqual(before["interfaces"],[{"interface":"rndis0","ipv4":True,"gateway":"","local_peers":["192.0.2.8"]}])
        self.assertFalse(before["ready"])
        self.assertFalse((self.home/".config/dd-pocket/recovery-peer").exists())
        self.request("configure","rndis0","192.0.2.9",mode="wired_only",ok=False)
        after=self.request("configure","rndis0","192.0.2.8",mode="wired_only")
        self.assertTrue(after["peer_verified"] and after["ready"])
        self.assertEqual(self.request("start",self.sid,"dual-15",mode="wired_only")["state"],"complete")

    def test_extended_plans_keep_local_peer_gate_and_record_requested_time(self):
        self.request("configure","bt-pan","192.0.2.8",mode="local_only")
        for i,(profile,dwell) in enumerate((("dual-10",10),("dual-15",15))):
            result=self.request("start",f"{i+1:032x}",profile,mode="local_only")
            self.assertEqual(result["state"],"complete")
            self.assertEqual((result["planned"],result["dwell_seconds"],result["requested_seconds"]),(12,dwell,12*dwell))
            self.assertEqual((self.home/"fixture-args").read_text().splitlines(),["--authorized","--profile",profile])
        before=(self.home/"fixture-args").stat().st_mtime_ns
        self.assertEqual(self.request("start",self.sid,"dual-15",mode="offline")["state"],"blocked")
        self.assertEqual((self.home/"fixture-args").stat().st_mtime_ns,before)
        self.request("start",self.sid,"dual-999",ok=False)
        for i,seconds in enumerate((180,240)):
            hold=f"hold@5765@{seconds}@02:00:5e:00:53:01"
            self.request("start",f"{i+3:032x}",hold,mode="local_only")
            self.assertEqual((self.home/"fixture-args").read_text().splitlines(),["--authorized","--hold","02:00:5e:00:53:01","5765",str(seconds)])

    def test_optional_site_is_explicit_and_validated_before_collection(self):
        self.configure()
        self.request("start",self.sid,"quick","bad/site",ok=False)
        self.assertFalse((self.home/"fixture-args").exists())
        result=self.request("start",self.sid,"quick","quiet-fixture")
        self.assertEqual((self.home/"fixture-args").read_text().splitlines(),["--authorized","--profile","quick","--site","quiet-fixture"])
        self.assertEqual(result["requested_site"],"quiet-fixture")
        self.assertEqual(result["site_import"],"unconfirmed")
        self.assertIn("survey",result)

    def test_custom_handset_plan_is_bounded_and_scoped(self):
        profile = "custom-" + "-".join(["180"] * 12)
        self.assertIn("error", self.request("start", self.sid, profile, ok=False))
        self.assertFalse((self.home / ".local/state/dd-pocket/monitor-sessions/latest").exists())
        for invalid in (profile + "-180", profile.replace("180", "999"), "custom-5;bad"):
            self.assertIn("error", self.request("start", self.sid, "handset@"+invalid, ok=False))
        row = self.request("start", self.sid, "handset@" + profile, mode="offline")
        self.assertEqual((row["state"], row["recovery_mode"], row["requested_seconds"]), ("complete", "handset", 2160))
        self.assertEqual(len(row["channel_plan"]),12)
        self.assertTrue(all(c["requested_seconds"] == 180 for c in row["channel_plan"]))
        self.assertEqual(self.request("session", self.sid)["requested_seconds"], 2160)
        exported=self.request("export", self.sid)
        content=json.loads((self.home/"DD-Pocket-Reports"/exported["file"]).read_text())
        self.assertEqual(content["session"]["channel_plan"],row["channel_plan"])
        # Emulate a running session with a committed stream prefix before any closed dwell.
        session=self.home/".local/state/dd-pocket/monitor-sessions"/self.sid/"session.json"
        active=json.loads(session.read_text())
        active["state"]="starting"
        session.write_text(json.dumps(active))
        reports=self.home/"DD-Pocket-Reports"
        stream=reports/"beacon-stream.json"
        live=json.loads(stream.read_text())
        live.update(session=self.sid,survey=row["survey"],beacons=17)
        stream.write_text(json.dumps(live))
        self.assertEqual(self.request("session",self.sid)["live_beacons"],17)
        live["session"]="e"*32
        stream.write_text(json.dumps(live))
        self.assertNotIn("live_beacons",self.request("session",self.sid))

    def test_handset_sweep_never_uses_the_saved_peer(self):
        self.configure()
        calls = self.base / "root-calls"
        self.env["ROOT_CALLS"] = str(calls)
        for mode in ("offline", "noap"):
            checked = self.request("inspect","handset",mode=mode)
            self.assertTrue(checked["ready"])
            self.assertEqual(checked["recovery_mode"],"handset")
            self.assertNotIn("peer_verified",checked)
            sid = ("a" if mode=="offline" else "b")*32
            row = self.request("start",sid,"handset@dual-15","fixture",mode=mode)
            self.assertEqual((row["state"],row["recovery_mode"],row["requested_seconds"]),("complete","handset",180))
            self.assertEqual((self.home/"fixture-args").read_text().splitlines(),
                             ["--authorized","--handset-beacons","--profile","dual-15","--site","fixture"])
            saved = self.request("export",sid)
            self.assertEqual(json.loads((self.home/"DD-Pocket-Reports"/saved["file"]).read_text())["session"]["recovery_mode"],"handset")
        self.assertNotRegex(calls.read_text(),r"ping|bt-pan|rndis|ip -o link show|route get")
        interrupted = self.home/".local/state/dd-pocket/monitor-sessions"/sid/"session.json"
        partial = json.loads(interrupted.read_text())
        partial.update(state="stopped_without_recovery_receipt",recovery={})
        interrupted.write_text(json.dumps(partial))
        recovered = self.request("session",sid)
        self.assertEqual((recovered["state"],recovered["recovery"]["outcome"]),("interrupted","verified"))
        self.request("start",self.sid,"handset@hold@2412@30@02:00:5e:00:53:01",ok=False)
        self.assertFalse(self.request("inspect","handset",mode="noroot")["ready"])
        (self.home/".local/state/dd-pocket/active-guard").touch()
        self.assertFalse(self.request("inspect","handset")["ready"])
        self.assertEqual(self.request("start",self.sid,"handset@quick")["state"],"blocked")

    def test_bound_path_check_is_scoped_and_exported(self):
        self.request("verify-link",self.sid,"1","-","",ok=False)
        self.request("verify-link","manual","0","-","",ok=False)
        self.request("verify-link","manual","1","-","example.test/path",ok=False)
        manual=self.request("verify-link","manual","1","-","")
        self.assertEqual((manual["dns"],manual["https"]),("not_tested","not_tested"))
        self.configure()
        self.assertEqual(self.request("start",self.sid,"quick")["state"],"complete")
        receipt=self.request("verify-link",self.sid,"1","-","")
        self.assertEqual(receipt["session"],self.sid)
        stored=self.request("session",self.sid)["wifi_path"]
        self.assertEqual(stored["checked_at_ms"],receipt["checked_at_ms"])
        saved=self.request("export",self.sid)["file"]
        self.assertEqual(json.loads((self.home/"DD-Pocket-Reports"/saved).read_text())["session"]["wifi_path"],stored)

    def test_session_report_and_cancel(self):
        self.configure()
        self.assertEqual(self.request("start",self.sid,"quick")["state"],"complete")
        summary=self.request("session","latest")
        self.assertEqual(summary["channels"][0]["valid_beacons"],3)
        self.assertEqual(summary["recovery"]["association"],"verified")
        saved=self.request("export",self.sid)
        report=self.home/"DD-Pocket-Reports"/saved["file"]
        self.assertEqual(json.loads(report.read_text())["inventory"]["coverage"][0]["valid_beacons"],3)
        self.assertEqual(self.request("export",self.sid)["file"],saved["file"])
        second="2"*32
        worker=subprocess.Popen(self.backend+["monitor",self.digest,"start",second,"dual"],
                                env=self.env|{"FAKE_DWELL":"70"},stdout=subprocess.PIPE,text=True)
        try:
            for _ in range(32):
                if self.request("session",second)["state"]=="listening":break
                time.sleep(.08)
            else:self.fail("No live state")
            self.request("start","3"*32,"2g",ok=False)
            self.request("stop",second)
            result=json.loads(worker.communicate(timeout=8)[0])
            self.assertEqual(result["state"],"cancelled")
            self.assertEqual(result["recovery"]["global_ip"],"verified")
            self.assertTrue(report.exists())
        finally:
            if worker.poll() is None:worker.terminate();worker.wait(8)


if __name__=="__main__":
    unittest.main()
