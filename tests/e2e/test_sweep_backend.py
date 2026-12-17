"""Synthetic radio, filesystem and SSH-free regression for offline acquisition and export."""
import hashlib
import json
import shutil
import subprocess
import sys
from pathlib import Path
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import advanced_wifi
from beacon_fixture import HEADER, frame, record

import unittest

class SweepBackend(unittest.TestCase):
    setUp = advanced_wifi.MonitorTests.setUp
    tearDown = advanced_wifi.MonitorTests.tearDown
    request = advanced_wifi.MonitorTests.request

    def termux_python(self):
        # Match the OnePlus interpreter without changing the host Python process.
        (self.tools / "sitecustomize.py").write_text(
            "import os, sys\n"
            "if sys.argv[0].endswith('/dd-pocket-monitor') and hasattr(os, 'link'):\n"
            "    del os.link\n")
        self.env["PYTHONPATH"] = str(self.tools)
        (self.bin / "ln").symlink_to(shutil.which("ln"))
        (self.home / "fixture.pcap").write_bytes(HEADER + record(frame()))
        (self.bin / "monscan").write_text(advanced_wifi.COLLECTOR.replace(
            "finish(){", 'cp "$HOME/fixture.pcap" "$out/2412.beacons.pcap"\nfinish(){'))
        self.digest = subprocess.check_output(self.backend + ["status"], env=self.env, text=True).split()[-1]
        return self.home / "DD-Pocket-Reports" / ("beacons-" + self.sid + ".zip")

    def test_termux_without_os_link_preserves_pcap_and_final_receipt(self):
        archive = self.termux_python()
        result = self.request("start", self.sid, "sweep@quick", mode="noap")
        self.assertEqual((result["state"], result["originals"]), ("complete", "available"))
        with zipfile.ZipFile(archive) as z:
            self.assertIsNone(z.testzip())
            pcap = z.read("2412.beacons.pcap")
            self.assertEqual(pcap, (self.home / "fixture.pcap").read_bytes())
            self.assertIn(hashlib.sha256(pcap).hexdigest() + "  2412.beacons.pcap",
                          z.read("SHA256SUMS").decode().splitlines())
        self.assertFalse(list(archive.parent.glob(".beacon-*.part")))

    def test_termux_publication_refuses_existing_zip_and_persists_failure(self):
        archive = self.termux_python()
        archive.parent.mkdir(exist_ok=True)
        archive.write_bytes(b"prior archive")
        result = self.request("start", self.sid, "sweep@quick", mode="noap")
        self.assertEqual((result["state"], result["originals"]), ("complete", "unavailable"))
        self.assertEqual(archive.read_bytes(), b"prior archive")
        self.assertFalse(list(archive.parent.glob(".beacon-*.part")))

    def test_archived_offline_sweep_has_originals_and_verifiable_manifest(self):
        profile = "custom-" + "-".join(["180"]*12)
        result = self.request("start", self.sid, "sweep@" + profile, mode="noap")
        self.assertEqual(result["state"], "complete")
        self.assertEqual(result["requested_seconds"], 2160)
        self.assertEqual(result["recovery_mode"], "handset")
        self.assertEqual(result["originals"], "available")
        self.assertFalse((self.home / ".config/dd-pocket/recovery-peer").exists())
        archive = self.home / "DD-Pocket-Reports" / ("beacons-" + self.sid + ".zip")
        before = archive.read_bytes()
        with zipfile.ZipFile(archive) as z:
            self.assertIsNone(z.testzip())
            self.assertEqual({"collector.log","recovery.json","inventory.json","session.json","SHA256SUMS"}, set(z.namelist()))
            for line in z.read("SHA256SUMS").decode().splitlines():
                sha, name = line.split("  ", 1)
                self.assertEqual(hashlib.sha256(z.read(name)).hexdigest(),sha)
            self.assertEqual(json.loads(z.read("session.json"))["id"], self.sid)
        self.request("start", self.sid,"sweep@quick",ok=False)
        self.assertEqual(archive.read_bytes(), before)

    def test_operator_scoped_hold_uses_local_recovery_without_pair(self):
        self.request("start", self.sid, "listen@hold@2412@30@02:00:5e:00:53:01",mode="offline")
        self.assertEqual((self.home/"fixture-args").read_text().splitlines(),
            ["--authorized","--handset-hold","--hold","02:00:5e:00:53:01","2412","30"])
        self.request("start","2"*32,"listen@hold@2412@30@ff:ff:ff:ff:ff:ff",ok=False)
        self.request("start","3"*32,"sweep@hold@2412@30@02:00:5e:00:53:01",ok=False)
