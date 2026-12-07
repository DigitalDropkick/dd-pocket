"""The offline reader must reject damaged exports even when Python optimizations are enabled."""
import hashlib
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
import zipfile


class VerifyAnalysis(unittest.TestCase):
    def test_member_integrity_and_source_totals_with_and_without_optimization(self):
        row = {"kind": "observation", "source": "Bluetooth LE", "cursor": 1, "record_id": "bench/1"}
        manifest = {"schema": "dd-pocket-analysis-v1", "mode": "complete",
                    "after_cursor": 0, "through_cursor": 1, "indexed_in_range": 1, "records_exported": 1,
                    "installation_id": "bench", "entries": {"records.jsonl": 1, "context/write_health.jsonl": 1}}
        verify = Path(__file__).with_name("verify_analysis.py")
        for fault in ("none", "checksum", "source total", "invalid context line", "wrong context count", "duplicate context ID", "unselected private context"):
            with self.subTest(fault=fault), tempfile.TemporaryDirectory() as tmp:
                manifest["records_by_source"] = {"Bluetooth LE": 2 if fault == "source total" else 1}
                health = b'{"received":1}\n'
                if fault == "invalid context line":
                    health += b'false\n'
                notes = json.loads((Path(__file__).resolve().parents[1] / "fixtures/operator-context.json").read_text())
                if fault == "duplicate context ID":
                    notes["entries"][1]["id"] = notes["entries"][0]["id"]
                manifest["entries"]["context/operator-context.json"] = 1
                manifest["privacy_mask"] = 0 if fault == "unselected private context" else 15
                manifest["operator_context_entries"] = 1 if fault == "wrong context count" else 2
                members = {"context/operator-context.json": json.dumps(notes).encode(), "manifest.json": json.dumps(manifest).encode(), "records.jsonl": json.dumps(row).encode(),
                           "context/write_health.jsonl": health}
                path = Path(tmp) / "synthetic.zip"
                with zipfile.ZipFile(path, "w") as archive:
                    sums = []
                    for name, data in members.items():
                        archive.writestr(name, data)
                        digest = hashlib.sha256(data).hexdigest()
                        if fault == "checksum" and name == "records.jsonl":
                            digest = "0" * 64
                        sums.append(digest + "  " + name)
                    archive.writestr("SHA256SUMS", "\n".join(sums) + "\n")
                for flags in ([], ["-O"]):
                    result = subprocess.run([sys.executable, *flags, str(verify), str(path)], capture_output=True)
                    self.assertEqual(result.returncode == 0, fault == "none")
