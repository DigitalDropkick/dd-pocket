import hashlib
import json
from pathlib import Path
import sys
import tempfile
import unittest
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "tools" / "asset_inventory"))
from analysis_package import checked_members, evidence, publish
from stage_preview import stage


class InventoryHandoff(unittest.TestCase):
    def test_source_provenance_and_destination_preservation(self):
        with tempfile.TemporaryDirectory() as tmp:
            p = Path(tmp)
            record = b'{"schema":"synthetic"}'
            (p / "preview.json").write_bytes(record)
            lines = hashlib.sha256(record).hexdigest() + "  preview.json\n"
            manifest = p / "SHA256SUMS"
            manifest.write_text(lines)
            files = checked_members(p, ["preview.json"])
            digest = publish(files, p / "out.zip")
            self.assertEqual(digest, hashlib.sha256((p / "out.zip").read_bytes()).hexdigest())
            self.assertEqual((p / "out.zip").stat().st_mode & 0o777, 0o600)
            with zipfile.ZipFile(p / "out.zip") as z:
                self.assertEqual(set(z.namelist()), {"preview.json", "SHA256SUMS"})
                self.assertEqual(z.read("SHA256SUMS").decode(), lines)
            with self.assertRaises(FileExistsError):
                publish({"different": b"file"}, p / "out.zip")
            manifest.write_text(lines * 2)
            with self.assertRaises(ValueError):
                checked_members(p, ["preview.json"])
            manifest.write_text(lines)
            (p / "preview.json").write_bytes(b"changed")
            with self.assertRaises(ValueError):
                checked_members(p, ["preview.json"])

    def test_typed_matching_with_dispute_and_unmatched_historical_records(self):
        a = {"id": "a", "name": "Bench", "identities": [
            {"protocol": "ble", "address": "A", "confidence": "verified", "journal_rows": 3},
            {"protocol": "network_client", "address": "B", "confidence": "verified", "journal_rows": 0},
            {"protocol": "wifi", "address": "C", "confidence": "verified", "journal_rows": 1}]}
        def row(role, addr, src, cat, n):
            return dict(role=role, address=addr, source=src, category=cat, rows=n, samples=n, day="D")
        journal = [row("ble","A","BLE","advertisement",3), row("wifi","B","Wi-Fi","platform_cache",2),
                   row("wifi","C","Wi-Fi","platform_update",1)]
        conflict = dict(asset_id="a", role="wifi", address="C")
        report = evidence([a], journal, [conflict])
        self.assertEqual(report["journal_rows"],6)
        self.assertEqual(report["exact_rows_by_assignment"],{"verified":3,"disputed":1})
        self.assertEqual(report["rows_without_scoped_assignment"],2)
        full = evidence([a], journal, [conflict], {"D": 7, "E": 2})
        self.assertEqual((9,3,5), (full["journal_rows"], full["rows_without_radio_index"], full["rows_without_scoped_assignment"]))
        with self.assertRaises(ValueError):
            evidence([a], journal, [conflict], {"D": 5})
        with self.assertRaises(ValueError):
            evidence([a,a],journal,[conflict])

    def test_evidence_only_rejects_assignments_before_contacting_phone(self):
        with tempfile.TemporaryDirectory() as tmp:
            f=Path(tmp)/'preview.json'
            f.write_text(json.dumps(dict(schema="dd-pocket-asset-inventory-v1",assets=[dict(identities=[{}])])))
            with self.assertRaisesRegex(ValueError,"zero proposed"):
                stage(f,"unused",True)
