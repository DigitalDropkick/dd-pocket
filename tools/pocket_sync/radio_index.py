"""Disposable versioned projection of the private v1 history. Never advances a source cursor."""

import json
import zlib

import radio_id

SCHEMA = """
CREATE TABLE IF NOT EXISTS broadcast_fact(
 ident INTEGER PRIMARY KEY, revision TEXT NOT NULL, body TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS broadcast_progress(
 singleton INTEGER PRIMARY KEY CHECK(singleton=1), revision TEXT NOT NULL, last_id INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS broadcast_ready(
 singleton INTEGER PRIMARY KEY CHECK(singleton=1), revision TEXT NOT NULL);
INSERT OR IGNORE INTO broadcast_ready SELECT singleton,revision FROM broadcast_progress
 WHERE last_id >= (SELECT coalesce(max(id),0) FROM reading);
"""


def index(db, ident, record):
    facts = radio_id.classify(record)
    db.execute(
        "INSERT INTO broadcast_fact VALUES(?,?,?) ON CONFLICT(ident) DO UPDATE "
        "SET revision=excluded.revision,body=excluded.body",
        (ident, radio_id.VERSION, json.dumps(facts, separators=(",", ":"))),
    )


def refresh(db, limit=8192):
    """Bounded resume even if the journal did not change. Rebuild in immutable ID order."""
    saved = db.execute(
        "SELECT last_id FROM broadcast_progress WHERE singleton=1 AND revision=?",
        (radio_id.VERSION,),
    ).fetchone()
    last = saved[0] if saved else 0
    done = 0
    while done < limit:
        chunk = db.execute(
            "SELECT r.id,r.source,r.category,r.installation,r.cursor,r.block,r.offset,f.revision "
            "FROM reading r LEFT JOIN broadcast_fact f ON f.ident=r.id WHERE r.id>? "
            "ORDER BY r.id LIMIT ?",
            (last, min(limit - done, 2048)),
        ).fetchall()
        if not chunk:
            return done
        block, lines = None, []
        with db:
            for ident, src, cat, inst, seq, b, pos, revision in chunk:
                if not radio_id.eligible(src, cat) or revision == radio_id.VERSION:
                    continue
                if b != block:
                    packed = db.execute("SELECT data FROM block WHERE id=?", (b,)).fetchone()
                    lines = zlib.decompress(packed[0]).splitlines()
                    block = b
                record = json.loads(lines[pos])
                if record.get("record_id") != f"{inst}/{seq}":
                    raise ValueError("Original identity does not match projection")
                index(db, ident, record)
            last = chunk[-1][0]
            db.execute(
                "INSERT OR REPLACE INTO broadcast_progress VALUES(1,?,?)",
                (radio_id.VERSION, last),
            )
            # While a later decoder is catching up, keep the last complete publication tag.
            # New journal rows still publish immediately using their independent source cursor.
            db.execute(
                "INSERT OR REPLACE INTO broadcast_ready SELECT 1,? "
                "WHERE NOT EXISTS(SELECT 1 FROM reading WHERE id>?)",
                (radio_id.VERSION, last),
            )
        done += len(chunk)
    return done
