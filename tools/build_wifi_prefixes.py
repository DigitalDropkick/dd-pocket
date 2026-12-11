"""Build the offline IEEE prefix-to-registrant lookup from public registry CSVs."""
import argparse
import collections
import csv
import gzip
from pathlib import Path

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("registry_directory", type=Path)
parser.add_argument("output", type=Path)
args = parser.parse_args()
names = collections.defaultdict(set)
for filename, width in (("oui",6),("mam",7),("oui36",9),("iab",9)):
    with (args.registry_directory / (filename+".csv")).open(encoding="utf-8-sig",newline="") as src:
        for row in csv.DictReader(src):
            key = row["Assignment"].upper()
            if len(key) != width or any(c not in "0123456789ABCDEF" for c in key):
                raise ValueError("Invalid registry assignment")
            names[key].add(" ".join(row["Organization Name"].split()))
with args.output.open("wb") as output:
    with gzip.GzipFile(filename="",mode="wb",fileobj=output,mtime=0) as dst:
        for key, organizations in sorted(names.items()):
            dst.write((key+"\t"+" / ".join(sorted(organizations))+"\n").encode())
print(len(names),"public registry prefixes")
