"""Independently verify a local DD Pocket Analysis Export without extracting private members."""
import hashlib
import io
import json
import re
import sys
import zipfile
from pathlib import Path


def verify(source):
    with zipfile.ZipFile(source) as archive:
        names = archive.namelist()
        assert len(names) == len(set(names)), "Duplicate ZIP path"
        sums = {}
        for line in archive.read("SHA256SUMS").decode().splitlines():
            digest, name = line.split("  ", 1)
            assert re.fullmatch("[0-9a-f]{64}", digest) and name not in sums
            sums[name] = digest
        assert set(sums) == set(names) - {"SHA256SUMS"}
        for member, expected in sums.items():
            with archive.open(member) as data:
                assert hashlib.file_digest(data, "sha256").hexdigest() == expected, "Member checksum mismatch"
        manifest = json.loads(archive.read("manifest.json"))
        assert manifest["schema"] == "dd-pocket-analysis-v1"
        assert set(manifest["entries"]) == set(sums) - {"manifest.json"}
        for member, count in manifest["entries"].items():
            if member.endswith(".jsonl"):
                with archive.open(member) as lines:
                    assert sum(1 for line in lines if json.loads(line) is not None) == count
        previous = manifest["after_cursor"]
        read = 0
        if manifest["mode"] != "diagnostic":
            with archive.open("records.jsonl") as rows:
                for line in rows:
                    row = json.loads(line)
                    assert previous < row["cursor"] <= manifest["through_cursor"], "Cursor order"
                    assert row["record_id"] == f"{manifest['installation_id']}/{row['cursor']}"
                    previous = row["cursor"]
                    read += 1
            assert previous == manifest["through_cursor"]
            assert read == manifest["indexed_in_range"]
        else:
            assert "records.jsonl" not in names
        assert read == manifest["records_exported"]
        return manifest


if __name__ == "__main__":
    doc = verify(Path(sys.argv[1]))
    print(f"Verified {doc['mode']} archive, {doc['records_exported']} records through cursor {doc['through_cursor']}.")
