"""Synthetic radio, filesystem and SSH-free regression for offline acquisition and export."""
from concurrent.futures import ThreadPoolExecutor
import fcntl
import hashlib
import os
import runpy
import json
import shutil
import subprocess
import sys
from pathlib import Path
import zipfile
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import advanced_wifi
from beacon_fixture import HEADER, frame, record

import unittest

class SweepBackend(unittest.TestCase):
    setUp = advanced_wifi.MonitorTests.setUp
    tearDown = advanced_wifi.MonitorTests.tearDown
    request = advanced_wifi.MonitorTests.request

    def test_restoring_sweep_only_identifies_an_active_managed_recovery(self):
        root = self.home / ".local/state/dd-pocket"
        lease = root / "guard-12345678"
        folder = root / "monitor-sessions" / self.sid
        actual = self.home / ".local/share/dd-pocket/rf-surveys/20261201-103000-abc"
        for path in (lease, folder, actual):
            path.mkdir(parents=True)
        (root / "active-guard").write_text(lease.name + "\n")
        (lease / "handset-target").write_text("connected")
        (lease / "survey").write_text(actual.name)
        born = Path("/proc/self/stat").read_text().rsplit(") ", 1)[1].split()[19]
        (lease / "ready").write_text(f"{os.getpid()} {born}\n")
        (folder.parent / "latest").write_text(self.sid)
        current = dict(id=self.sid, state="starting", recovery_mode="handset", sweep=True)
        (folder / "session.json").write_text(json.dumps(current))
        log = folder / "collector.log"
        log.write_text(f"Survey directory: {actual}\nListening on 2412 MHz\n")
        calls = self.base / "root-calls"
        self.env["ROOT_CALLS"] = str(calls)

        def check(allowed=False, mode="noap"):
            response = self.request("inspect", "handset", mode=mode)
            self.assertFalse(response["ready"])
            self.assertTrue(response["guard_present"])
            self.assertEqual(response.get("restoring_sweep"), self.sid if allowed else None)
            self.assertNotIn(lease.name, json.dumps(response))

        with (folder.parent / "operation.lock").open("w") as lock:
            fcntl.flock(lock, fcntl.LOCK_EX)
            check()
            log.write_text(log.read_text() + "Restoring managed Wi-Fi before processing saved observations...\n")
            check(True)
            check(mode="online")
            check(mode="noroot")
            for path, value in ((lease / "handset-target", "managed"), (lease / "survey", "different"),
                                (lease / "ready", f"{os.getpid()} 0\n"),
                                (folder / "session.json", json.dumps(dict(current, sweep=False))),
                                (folder / "session.json", json.dumps(dict(current, state="complete"))),
                                (folder.parent / "latest", "x/../1")):
                original = path.read_text()
                path.write_text(value)
                check()
                path.write_text(original)
            for path in (lease / "unverified", folder / "stop", actual / "recovery.json"):
                path.touch()
                check()
                path.unlink()
        check()
        self.assertEqual((root / "active-guard").read_text().strip(), lease.name)
        self.assertNotRegex(calls.read_text(), "ping |start-scan|svc wifi |ip link set| > ")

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

    def denied_hardlinks(self):
        archive = self.termux_python()
        # The Android app sandbox can deny hard links even with both names in
        # the same directory. Reproduce the refusal without changing host policy.
        (self.bin / "ln").unlink()
        (self.bin / "ln").write_text("#!/bin/sh\nexit 1\n")
        (self.bin / "ln").chmod(0o700)
        return archive

    def test_termux_denied_hardlinks_still_publishes_complete_archive(self):
        archive = self.denied_hardlinks()
        result = self.request("start", self.sid, "sweep@quick", mode="noap")
        self.assertEqual((result["state"], result["originals"]), ("complete", "available"))
        self.assertEqual(archive.stat().st_mode & 0o077, 0)
        with zipfile.ZipFile(archive) as z:
            self.assertIsNone(z.testzip())
            self.assertEqual(z.read("2412.beacons.pcap"), (self.home / "fixture.pcap").read_bytes())
            for line in z.read("SHA256SUMS").decode().splitlines():
                sha, name = line.split("  ", 1)
                self.assertEqual(hashlib.sha256(z.read(name)).hexdigest(), sha)
        self.assertFalse(list(archive.parent.glob(".beacon-*")))

    def test_denied_hardlinks_do_not_replace_an_existing_name(self):
        archive = self.denied_hardlinks()
        archive.parent.mkdir(exist_ok=True)
        for i, kind in enumerate(("file", "directory", "dangling link"), 1):
            with self.subTest(kind=kind):
                sid = str(i) * 32
                dest = archive.with_name("beacons-" + sid + ".zip")
                if kind == "file":
                    dest.write_bytes(b"frozen evidence")
                elif kind == "directory":
                    dest.mkdir()
                else:
                    dest.symlink_to("absent")
                original = dest.lstat().st_ino
                result = self.request("start", sid, "sweep@quick", mode="noap")
                self.assertEqual((result["state"], result["originals"]), ("complete", "unavailable"))
                self.assertEqual(dest.lstat().st_ino, original)
                if kind == "file":
                    self.assertEqual(dest.read_bytes(), b"frozen evidence")
                elif kind == "directory":
                    self.assertEqual(list(dest.iterdir()), [])
                else:
                    self.assertTrue(dest.is_symlink())
                    self.assertFalse((dest.parent / "absent").exists())
                self.assertFalse(list(dest.parent.glob(".beacon-*")))

    def originals_publisher(self):
        with patch.dict(os.environ, HOME=str(self.home)), patch.object(
            sys, "path", [str(self.bin), *sys.path]
        ), patch.object(sys, "dont_write_bytecode", True):
            return runpy.run_path(str(self.bin / "dd-pocket-monitor"))["sweep_originals"]

    def test_two_publishers_one_complete_winner(self):
        publish = self.originals_publisher()
        reports = self.home / "DD-Pocket-Reports"
        before = set(reports.iterdir())
        dest = reports / ("beacons-" + self.sid + ".zip")

        def writer(index):
            try:
                publish(self.sid, self.home, None, {"writer": index})
                return index
            except FileExistsError:
                return None

        with patch.object(os, "link", side_effect=PermissionError), ThreadPoolExecutor(2) as pool:
            winners = [n for n in pool.map(writer, range(2)) if n is not None]
        self.assertEqual(len(winners), 1)
        with zipfile.ZipFile(dest) as z:
            self.assertIsNone(z.testzip())
            self.assertEqual(json.loads(z.read("session.json")), {"writer": winners[0]})
        self.assertEqual(set(reports.iterdir()), before | {dest})

    def test_unavailable_atomic_publication_or_failed_sync_leaves_no_partial(self):
        publish = self.originals_publisher()
        reports = self.home / "DD-Pocket-Reports"
        before = set(reports.iterdir())
        for fault in (patch("ctypes.CDLL", return_value=object()),
                      patch.object(os, "fsync", side_effect=OSError("interrupted"))):
            with patch.object(os, "link", side_effect=PermissionError), fault:
                with self.assertRaises(OSError):
                    publish(self.sid, self.home, None, {"state": "complete"})
            self.assertEqual(set(reports.iterdir()), before)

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
