"""Check the feature ledger against tracked app entry points, implementation and test evidence."""
from collections import Counter
import json
from pathlib import Path
import re
import subprocess
import xml.etree.ElementTree as ET

import yaml

ROOT = Path(__file__).resolve().parents[2]
JAVA = Path("android/app/src/main/java/com/digitaldropkick/pocket")
STATUSES = {"unimplemented", "implemented-untested", "simulated-pass", "hardware-pass",
            "partial", "failed", "blocked"}


class UniqueLoader(yaml.SafeLoader):
    pass


def unique_mapping(loader, node):
    pairs = loader.construct_pairs(node, deep=True)
    if len(dict(pairs)) != len(pairs):
        raise ValueError("Duplicate key in feature metadata")
    return dict(pairs)


UniqueLoader.add_constructor(yaml.resolver.BaseResolver.DEFAULT_MAPPING_TAG, unique_mapping)


def valid_file(value):
    path = (ROOT / value).resolve()
    return path.is_relative_to(ROOT) and path.is_file()


def audit():
    data = yaml.load((ROOT / "FEATURES.yaml").read_text(), Loader=UniqueLoader)
    assert data["schema"] == "dd-pocket-feature-inventory-v1"
    assert set(data["status_values"]) == STATUSES
    fields = {"permissions", "dependencies", "inputs", "outputs", "persistence",
              "failure_conditions", "recovery"}
    counts, physical, emulator = Counter(), Counter(), Counter()
    ids, linked = set(), set()
    for row in data["features"]:
        ident = row["id"]
        assert re.fullmatch("[a-z][a-z0-9.-]+", ident) and ident not in ids, ident
        ids.add(ident)
        profile = data["profiles"][row["profile"]]
        assert all(profile.get(key, "").strip() for key in fields), ident
        for key in ["purpose", "entry_points", "emulator", "physical", "limitations",
                    "evidence", "automated", "implementation"]:
            assert row.get(key), f"{ident} requires {key}"
        assert row["status"] in STATUSES, ident
        assert all(valid_file(x) for x in row["automated"] + row["evidence"] + row["implementation"]), ident
        assert all("test" in x.lower() for x in row["automated"]), ident
        if row["status"] == "hardware-pass":
            assert re.search(r"Signed RC[0-9.]+", row["physical"]) and "DEVICE.md" in row["evidence"], ident
        if row["status"] == "simulated-pass":
            assert row["emulator"].startswith("pass · "), ident
        counts[row["status"]] += 1
        emulator[row["emulator"].split(" · ")[0]] += 1
        physical["hardware-pass" if row["status"] == "hardware-pass" else
                 "pending" if row["physical"].startswith("pending") else "partial or prior"] += 1
        linked.update(row["implementation"])

    manifest = ET.parse(ROOT / "android/app/src/main/AndroidManifest.xml")
    name = "{http://schemas.android.com/apk/res/android}name"
    entrypoints = {str(JAVA / (component.attrib[name].rsplit(".", 1)[-1] + ".java"))
                   for typ in ("activity", "service", "receiver")
                   for component in manifest.findall("application/" + typ)}
    for directory in ("scripts", "lora/baselines", "release"):
        entrypoints.update(subprocess.check_output(["git", "ls-files", directory], cwd=ROOT, text=True).splitlines())
    java = {str(path.relative_to(ROOT)) for path in (ROOT / JAVA).rglob("*.java")}
    sweep_main = ROOT / "android/sweep/src/main"
    java.update(str(p.relative_to(ROOT)) for p in (sweep_main/"java").rglob("*.java"))
    java.update(str(path.relative_to(ROOT)) for path in (ROOT/"android/radio/java").rglob("*.java"))
    missing = (entrypoints | java) - linked
    assert not missing, "Unregistered product components: " + ", ".join(sorted(missing))
    assert {"analysis.incremental", "analysis.period", "live.identity-review", "usb", "live.radar", "recovery", "migration"} <= ids
    return {"workflows": len(ids), "by_status": dict(sorted(counts.items())),
            "emulator": dict(emulator), "hardware": dict(physical),
            "enforced_entrypoints": len(entrypoints), "production_java_sources": len(java)}


if __name__ == "__main__":
    print(json.dumps(audit(), indent=2))
