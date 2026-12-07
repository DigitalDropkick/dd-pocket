#!/usr/bin/env python3
"""Revert only audited legacy measurement enrichments. The default is a read-only preview."""
import argparse
from contextlib import closing
import json
from pathlib import Path
import sqlite3
import sys

from pocket_records import SyncError
from pocket_sync import SCOPE, STATE, config


def restore(db_path, backup_path, audit_dir, apply=False):
    uri = db_path.absolute().as_uri() + ("?mode=rw" if apply else "?mode=ro")
    with closing(sqlite3.connect(uri, uri=True, timeout=15)) as db, closing(sqlite3.connect(
            backup_path.absolute().as_uri()+"?mode=ro", uri=True, timeout=15)) as original:
        db.execute("BEGIN IMMEDIATE" if apply else "BEGIN")
        changed=0
        for path in sorted(audit_dir.glob("*.json")):
            a=json.loads(path.read_bytes())
            if a.get("scope")!=SCOPE or not isinstance(a.get("ident"),str):
                raise SyncError("Unrecognized legacy repair audit")
            keys=(SCOPE,a["ident"])
            query="SELECT node,kind,observed,ingested,measurement_time,measurements,evidence FROM network_observations WHERE scope=? AND ident=?"
            prior=original.execute(query,keys).fetchone()
            current=db.execute(query,keys).fetchone()
            if not prior or not current or prior[1]!="packet" or prior[5]!=a["before"] or current[:5]!=prior[:5] or current[6]!=prior[6]:
                raise SyncError("Backup and current row provenance differ; leaving database untouched")
            if current[5]==a["before"]:
                continue
            if current[5]!=a["after"]:
                raise SyncError("Legacy measurement changed after enrichment; manual review required")
            changed+=1
            if apply and db.execute("UPDATE network_observations SET measurements=? WHERE scope=? AND ident=? AND measurements=?",
                                    (a["before"],*keys,a["after"])).rowcount!=1:
                raise SyncError("Concurrent legacy row update")
        if apply: db.commit()
        else: db.rollback()
        return changed


def main():
    args=argparse.ArgumentParser(description=__doc__)
    args.add_argument("--apply",action="store_true",help="restore exact backed-up fields after previewing")
    opt=args.parse_args()
    cfg=config()
    n=restore(Path(cfg["database"]).expanduser(),Path(cfg["legacy_backup"]).expanduser(),STATE/"legacy-repairs",opt.apply)
    print(("Restored" if opt.apply else "Would restore"),n,"legacy packet rows.")


if __name__=="__main__":
    try: main()
    except (SyncError,sqlite3.Error,OSError,ValueError) as e:
        print(str(e) if isinstance(e,SyncError) else type(e).__name__,file=sys.stderr)
        sys.exit(1)
