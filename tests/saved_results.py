"""Run the matched, installed fixed-argument results bridge against synthetic files only."""
import fcntl
import hashlib
import json
import os
from pathlib import Path
import struct
import subprocess
import tempfile
import unittest
import zipfile

REPO = Path(__file__).resolve().parents[1]


class SavedResults(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.home = self.root / "home"
        self.home.mkdir()
        prefix = self.root / "prefix"
        self.bin = prefix / "bin"
        self.bin.mkdir(parents=True)
        self.env = os.environ | {"HOME": str(self.home), "PREFIX": str(prefix)}
        self.run_tool("bash", REPO / "install.sh", "--apply")
        self.helper = self.bin / "dd-pocket-backend"
        self.fingerprint = self.run_tool("bash", self.helper, "source-id").strip()
        self.data = self.home / ".local/share/dd-pocket"
        self.published = self.home / "DD-Pocket-Reports"

    def run_tool(self, *args, ok=True):
        p = subprocess.run(args, env=self.env, text=True, capture_output=True)
        self.assertEqual(p.returncode == 0, ok, (args, p.stdout, p.stderr))
        return p.stdout

    def request(self, *args, ok=True):
        return json.loads(self.run_tool("bash", self.helper, "results", self.fingerprint, *args, ok=ok))

    def read(self, *args):
        receipt = self.request(*args)
        raw = (self.published / receipt["file"]).read_bytes()
        self.assertEqual(hashlib.sha256(raw).hexdigest(), receipt["sha256"])
        self.assertEqual(len(raw), receipt["bytes"])
        return json.loads(raw)

    def survey(self, day, site=None):
        d = self.data / "rf-surveys" / f"202602{day:02d}-120000-Bench"
        d.mkdir(parents=True)
        (d / "coverage.csv").write_text("frequency_mhz,status\n2412,attempted\n5200,tune_failed\n")
        (d / "2412.log").write_text("12:00:00 2412 MHz -52dBm signal BSSID:02:00:00:00:00:01 Beacon (Bench) ESS\n")
        (d / "5200.tune.txt").write_text("synthetic rejected channel\n")
        (d / "recovery.json").write_text(json.dumps(dict(schema="dd-pocket-recovery-v1", **{
            k: "verified" for k in ("outcome", "driver", "android_wifi", "association", "global_ip")})))
        if site:
            self.run_tool("bash", self.bin / "monreport", d)
            self.run_tool("bash", self.bin / "moninventory", "import", site, d)
        return d

    def test_site_history_frozen_holdout_and_missing_home(self):
        for day in range(1, 5):
            self.survey(day, "quiet-fixture")
        self.run_tool("bash", self.bin / "monbaseline", "create", "quiet-fixture", "bench",
                      "--count", "3", "--holdout-id", "4", "--training-ids", "1", "2", "3", "--approve")
        baseline = self.data / "baselines/quiet-fixture/bench.json"
        frozen = baseline.read_bytes()
        catalog = self.read("catalog")["items"]
        self.assertEqual(len(catalog), 5)
        self.assertFalse(any(r.get("site") == "home" for r in catalog))
        ref = next(r for r in catalog if r["kind"] == "reference")
        training = self.read("detail", ref["id"], "1")
        self.assertEqual(training["comparison"]["status"], "no_later_survey")
        comparison = self.read("detail", ref["id"])
        self.assertEqual(comparison["comparison"]["survey_id"], 4)
        self.assertEqual(comparison["comparison"]["comparable_mhz"], [2412])
        self.assertEqual(baseline.read_bytes(), frozen)
        source = next(r for r in catalog if r.get("survey_id") == 1)
        detail = self.read("detail", source["id"])
        self.assertEqual(detail["inventory"]["observations"][0]["ssid"], "Bench")
        self.assertEqual(detail["recovery"]["outcome"], "verified")
        # Retained import remains accessible if an operator archives the original folder elsewhere.
        (self.data / "rf-surveys" / source["title"]).rename(self.root / "moved")
        item = next(r for r in self.read("catalog")["items"] if r.get("survey_id") == 1)
        detail = self.read("detail", item["id"])
        self.assertEqual(detail["inventory"]["coverage"][0]["valid_beacons"], 1)
        self.assertEqual(detail["recovery"], {})
        history = self.read("bssid-history", "02:00:00:00:00:01")
        self.assertEqual(sum(row["samples"] for row in history["evidence"]), 4)
        retained, = [row for row in history["evidence"] if row["source_kind"] == "imported_inventory"]
        self.assertEqual((retained["source"], retained["ssid"]), ("inventory/survey-1", "Bench"))

    def test_metadata_only_hold_reopens_and_exports_after_cancellation(self):
        d=self.survey(6)
        receipt={"schema":"dd-pocket-wifi-hold-v1","state":"cancelled","listening_ms":3450,
                 "observations":[{"role":"client_heard","samples":3,"median_rssi_dbm":None}]}
        (d/"wifi-hold.json").write_text(json.dumps(receipt))
        (d/"recovery.json").write_text('{"outcome":"verified"}')
        entry=self.read("catalog")["items"][0]
        retained=self.read("detail",entry["id"])
        self.assertEqual(retained["channel_hold"],receipt)
        self.assertEqual(retained["recovery"]["outcome"],"verified")
        self.assertEqual(retained["source"],"native_channel_hold")
        self.assertNotIn("inventory",retained)
        result=self.request("bundle",entry["id"],"metadata")
        with zipfile.ZipFile(self.published/result["file"]) as z:
            member=next(k for k in z.namelist() if k.endswith("/wifi-hold.json"))
            self.assertEqual(json.loads(z.read(member)),receipt)
            self.assertIn(hashlib.sha256(z.read(member)).hexdigest(),z.read("SHA256SUMS").decode())

    def test_custom_dwell_reopens_and_exports_measured_partial(self):
        d=self.survey(6)
        timing=dict(frequency_mhz=2412,state="cancelled",requested_seconds=180,listening_ms=13750)
        (d/"2412.dwell.json").write_text(json.dumps(timing))
        entry=self.read("catalog")["items"][0]
        reopened=self.read("detail",entry["id"])
        observed=reopened["inventory"]["coverage"][0]
        self.assertEqual((observed["valid_beacons"],observed["requested_seconds"],observed["listening_ms"],observed["dwell_state"]),(1,180,13750,"cancelled"))
        self.assertNotIn("listening_ms",reopened["inventory"]["coverage"][1])
        digest=self.request("bundle",entry["id"],"metadata")
        with zipfile.ZipFile(self.published/digest["file"]) as archive:
            path=next(k for k in archive.namelist() if k.endswith("/2412.dwell.json"))
            self.assertEqual(json.loads(archive.read(path)),timing)
            self.assertIn(hashlib.sha256(archive.read(path)).hexdigest(),archive.read("SHA256SUMS").decode())

    def test_partial_survey_exports_originals_coverage_and_integrity(self):
        d = self.survey(6)
        (d / "recovery.json").write_text('{"outcome":"unverified","association":"unverified"}')
        (d / "unrelated.txt").write_text("out of scope")
        (d / "2417.log").symlink_to(d / "unrelated.txt")
        entry = self.read("catalog")["items"][0]
        incomplete = self.read("detail", entry["id"])
        self.assertIn("Partial survey", incomplete["limitation"])
        (d / "2417.log").unlink()
        m = self.read("detail", entry["id"])
        self.assertEqual(m["inventory"]["observations"][0]["rssi_avg"], -52)
        self.assertFalse((d / "inventory.json").exists())
        receipt = self.request("bundle", entry["id"], "metadata")
        self.assertEqual(receipt["limitations"], 1)
        with zipfile.ZipFile(self.published / receipt["file"]) as z:
            for line in z.read("SHA256SUMS").decode().splitlines():
                sha, name = line.split("  ", 1)
                self.assertEqual(hashlib.sha256(z.read(name)).hexdigest(), sha)
            paths = [Path(name).name for name in z.namelist()]
            self.assertTrue({"view.json","2412.log","recovery.json","coverage.csv","5200.tune.txt"} <= set(paths))
            self.assertNotIn("unrelated.txt", paths)
        self.assertFalse((self.data / "inventory.sqlite3").exists())

    def test_real_parser_and_opt_in_original_capture(self):
        p = self.home / "fieldcaptures/bench archive/set A/20260201-120000"
        p.mkdir(parents=True)
        src = p / "fixture with spaces.pcap"
        ap = bytes.fromhex("020000000001")
        rt = struct.pack("<BBHIHHb", 0, 0, 13, 0x28, 2412, 0, -52)
        frame = struct.pack("<HH",0x80,0)+b"\xff"*6+ap+ap+b"\0\0"+struct.pack("<QHH",0,100,1)+b"\0\x05Bench"
        pkt = rt+frame
        src.write_bytes(struct.pack("<IHHIIII",0xa1b2c3d4,2,4,0,0,65535,127)+struct.pack("<IIII",123,0,len(pkt),len(pkt))+pkt)
        (p/"bad.pcapng").write_bytes(b"\x0a\x0d\x0d\x0a")
        f = self.home / ".local/share/ddk-fieldkit/surveys/20260201-120000.json"
        f.parent.mkdir(parents=True)
        f.write_text('[{"ssid":"Bench","frequency_mhz":2412}]')
        rows = self.read("catalog")["items"]
        good = next(r for r in rows if r["title"].endswith(src.name))
        bad = next(r for r in rows if r["title"].endswith(".pcapng"))
        self.assertIn("classic PCAP", self.request("detail", bad["id"], ok=False)["error"])
        stats = self.read("detail", good["id"])["captures"][0]
        self.assertEqual(stats["counts"], dict(pcap_records=1,analyzed_frames=1))
        self.assertEqual(stats["access_points"][0]["rssi_avg_dbm"], -52)
        fk = next(r for r in rows if r["kind"] == "fieldkit")
        self.assertEqual(self.read("detail", fk["id"])["observations"][0]["ssid"], "Bench")
        for mode, want in (("metadata",False),("originals",True)):
            receipt=self.request("bundle","all",mode)
            with zipfile.ZipFile(self.published / receipt["file"]) as z:
                original="capture/"+good["id"]+"/original.pcap"
                self.assertEqual(original in z.namelist(), want)
                if want:self.assertEqual(src.read_bytes(),z.read(original))
                self.assertEqual(receipt["limitations"],1)

    def test_assign_existing_requires_verified_recovery_and_never_changes_reference(self):
        d=self.survey(8)
        self.run_tool("bash",self.bin/"monreport",d)
        row=self.read("catalog")["items"][0]
        health=(d/"recovery.json").read_bytes()
        (d/"recovery.json").write_text('{"outcome":"verified","association":"unverified"}')
        self.request("assign-site",row["id"],"lab",ok=False)
        self.assertFalse((self.data/"inventory.sqlite3").exists())
        (d/"recovery.json").write_bytes(health)
        self.request("assign-site",row["id"],"bad/site",ok=False)
        for _ in range(2):
            rows=self.read("assign-site",row["id"],"lab")["items"]
            self.assertEqual([(r["site"],r["survey_id"]) for r in rows],[("lab",1)])
        self.request("assign-site",row["id"],"other",ok=False)
        self.assertFalse((self.data/"baselines").exists())

    def test_site_import_matches_the_starting_wifi_state(self):
        d=self.survey(9)
        self.run_tool("bash",self.bin/"monreport",d)
        row=self.read("catalog")["items"][0]
        path=d/"recovery.json"
        h=dict(json.loads(path.read_text()),association="unverified",global_ip="unverified")
        for target in ("connected","associated","unknown"):
            path.write_text(json.dumps(dict(h,recovery_target=target)))
            self.request("assign-site",row["id"],"lab",ok=False)
        path.write_text(json.dumps(dict(h,recovery_target="managed")))
        rows=self.read("assign-site",row["id"],"lab")["items"]
        self.assertEqual(rows[0]["site"],"lab")

    def test_series_progress_does_not_export_control_state(self):
        private=self.data/"collection-sessions/session-abcdefgh/progress.json"
        private.parent.mkdir(parents=True)
        private.write_text(json.dumps(dict(schema="dd-pocket-collection-v1",site="bench",status="awaiting_operator",
            rounds=4,approval={"nonce":"synthetic-control"},passes=[{"pass":1,"role":"training","log":"private-path"}])))
        row=self.read("catalog")["items"][0]
        self.assertEqual(row["kind"],"series")
        progress=self.read("detail",row["id"])
        self.assertEqual(progress["status"],"awaiting_operator")
        self.assertNotIn("approval",progress)
        result=self.request("bundle","all","metadata")
        with zipfile.ZipFile(self.published/result["file"]) as z:
            for n in z.namelist():
                self.assertNotIn(b"synthetic-control",z.read(n))
                self.assertNotIn(b"private-path",z.read(n))

    def test_missing_mismatch_symlink_and_active_lock(self):
        self.assertEqual(self.read("catalog")["items"],[])
        self.assertFalse(self.data.exists())
        self.request("detail","../../sensitive",ok=False)
        self.run_tool("bash",self.helper,"results","0"*64,"catalog",ok=False)
        d=self.survey(7)
        (d.parent/"20260501-120000-Symlink").symlink_to(d,target_is_directory=True)
        self.assertEqual(len(self.read("catalog")["items"]),1)
        lock=self.home/".local/state/dd-pocket/radio.lock"
        lock.parent.mkdir(parents=True,exist_ok=True)
        with lock.open("w") as f:
            fcntl.flock(f,fcntl.LOCK_EX|fcntl.LOCK_NB)
            self.assertIn("active",self.request("bundle","all","metadata",ok=False)["error"])

if __name__ == "__main__":
    unittest.main()
