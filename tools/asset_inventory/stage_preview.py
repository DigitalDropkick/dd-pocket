#!/usr/bin/env python3
"""Deliver one checked inventory document without overwriting different owner data."""
import argparse
import hashlib
import json
import re
import subprocess
from pathlib import Path

FOLDER = "/sdcard/Download/DD-Pocket-Inventory"


def stage(path, serial, evidence_only=False):
    contents = path.read_bytes()
    preview = json.loads(contents)
    if preview.get("schema") != "dd-pocket-asset-inventory-v1" or not isinstance(preview.get("assets"), list):
        raise ValueError("Expected a DD Pocket inventory preview")
    count = sum(len(asset["identities"]) for asset in preview["assets"])
    if evidence_only and count:
        raise ValueError("An evidence-only delivery must have zero proposed assignments")
    digest = hashlib.sha256(contents).hexdigest()
    filename = f"site-evidence-{digest[:12]}.json" if evidence_only else "registry-preview.json"
    target = f"{FOLDER}/{filename}"

    def adb(*args):
        return subprocess.check_output(["adb", "-s", serial, *args], text=True, timeout=30).strip()

    if adb("shell", "getprop", "ro.product.model") != "LE2115":
        raise ValueError("Select the authorized OnePlus 9 LE2115 ADB serial")
    adb("shell", "mkdir", "-p", FOLDER)
    if adb("shell", f"if test -e {target}; then echo exists; fi") != "exists":
        temp = adb("shell", "mktemp", f"{FOLDER}/.ddp-XXXXXXXX")
        if not re.fullmatch(re.escape(FOLDER) + r"/\.ddp-[A-Za-z0-9]{8}", temp):
            raise RuntimeError("Unexpected staging path")
        try:
            adb("push", str(path), temp)
            if adb("shell", "sha256sum", temp).split()[0] != digest:
                raise ValueError("Staged file checksum mismatch")
            adb("shell", "mv", "-n", temp, target)
        finally:
            adb("shell", "rm", "-f", temp)
    # Reopen the public path as the document reader would, independently of the staging copy.
    readback = subprocess.check_output(["adb", "-s", serial, "exec-out", "cat", target], timeout=30)
    if readback != contents:
        raise ValueError("A different owner file occupies the destination. Both source and destination are preserved.")
    return {"path": target, "bytes": len(readback), "sha256": digest, "proposed": count}


if __name__ == "__main__":
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("file", type=Path)
    cli.add_argument("--serial", required=True)
    cli.add_argument("--evidence-only", action="store_true")
    args = cli.parse_args()
    print(json.dumps(stage(args.file, args.serial, args.evidence_only), indent=2))
