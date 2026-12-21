"""Resumable versioned projection of the private v1 history. Never advances a source cursor."""

import hashlib
import json
import time
import zlib

import radio_id

SCHEMA = """
CREATE TABLE IF NOT EXISTS broadcast_fact(
 ident INTEGER PRIMARY KEY, revision TEXT NOT NULL, body TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS broadcast_change(
 ident INTEGER NOT NULL,previous TEXT NOT NULL,revision TEXT NOT NULL,signature TEXT NOT NULL,
 prior_body TEXT NOT NULL, next_sha256 TEXT NOT NULL, reason TEXT NOT NULL, changed_ms INTEGER NOT NULL,
 PRIMARY KEY(ident,previous,revision));
CREATE TABLE IF NOT EXISTS broadcast_scope(
 source TEXT NOT NULL,revision TEXT NOT NULL,last_id INTEGER NOT NULL,
 PRIMARY KEY(source,revision));
CREATE TABLE IF NOT EXISTS broadcast_progress(
 singleton INTEGER PRIMARY KEY CHECK(singleton=1), revision TEXT NOT NULL, last_id INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS broadcast_ready(
 singleton INTEGER PRIMARY KEY CHECK(singleton=1), revision TEXT NOT NULL);
INSERT OR IGNORE INTO broadcast_ready SELECT singleton,revision FROM broadcast_progress
 WHERE last_id >= (SELECT coalesce(max(id),0) FROM reading);
"""


def index(db, ident, record, *, previous=None):
    facts = radio_id.classify(record)
    body = json.dumps(facts, separators=(",", ":"))
    if previous is not None:
        old, prior, signature = previous
        before = json.loads(prior)
        reason = (
            "version only"
            if {**before, "v": radio_id.VERSION} == facts
            else "decoder changed interpretation"
        )
        key = (ident, old, radio_id.VERSION)
        trail = (signature, prior, hashlib.sha256(body.encode()).hexdigest(), reason)
        db.execute(
            "INSERT OR IGNORE INTO broadcast_change VALUES(?,?,?,?,?,?,?,?)",
            (*key, *trail, int(time.time() * 1000)),
        )
        saved = db.execute(
            "SELECT signature,prior_body,next_sha256,reason FROM broadcast_change "
            "WHERE ident=? AND previous=? AND revision=?",
            key,
        ).fetchone()
        if tuple(saved) != trail:
            raise ValueError("Conflicting decoder history for the same revision")
        updated = db.execute(
            "UPDATE broadcast_fact SET revision=?,body=? "
            "WHERE ident=? AND revision=? AND body=?",
            (radio_id.VERSION, body, ident, old, prior),
        )
        if updated.rowcount != 1:
            raise ValueError("Concurrent projection change")
    else:
        db.execute(
            "INSERT INTO broadcast_fact VALUES(?,?,?)", (ident, radio_id.VERSION, body)
        )


def refresh(db, limit=8192, *, source=None):
    """A source-specific pass never changes the last complete publication or live cursor."""
    from history_store import unpack

    if type(limit) is not int or limit < 1:
        raise ValueError("Choose a positive reindex limit")
    if source is not None:
        if source not in {
            radio_id.BLE,
            *(key.split("/", 1)[0] for key in radio_id.ROLES),
            "USB receiving radio",
            "LoRa",
        }:
            raise ValueError("Unsupported reindex source")
        saved = db.execute(
            "SELECT last_id FROM broadcast_scope WHERE source=? AND revision=?",
            (source, radio_id.VERSION),
        ).fetchone()
    else:
        saved = db.execute(
            "SELECT last_id FROM broadcast_progress WHERE singleton=1 AND revision=?",
            (radio_id.VERSION,),
        ).fetchone()
    last = saved[0] if saved else 0
    done = 0
    while done < limit:
        chunk = db.execute(
            "SELECT r.id,r.source,r.category,r.installation,r.cursor,r.block,r.offset,f.revision,"
            "f.body,r.signature FROM reading r NOT INDEXED LEFT JOIN broadcast_fact f ON f.ident=r.id "
            "WHERE r.id>? AND (? IS NULL OR r.source=?) ORDER BY r.id LIMIT ?",
            (last, source, source, min(limit - done, 2048)),
        ).fetchall()
        if not chunk:
            return done
        block, lines = None, []
        with db:
            for ident, src, cat, inst, seq, b, pos, revision, prior, signature in chunk:
                if not radio_id.eligible(src, cat) or revision == radio_id.VERSION:
                    continue
                if b != block:
                    packed = db.execute(
                        "SELECT data,digest FROM block WHERE id=?", (b,)
                    ).fetchone()
                    data = zlib.decompress(packed[0])
                    if hashlib.sha256(data).hexdigest() != packed[1]:
                        raise ValueError("Original block digest mismatch")
                    lines = data.splitlines()
                    block = b
                if not 0 <= pos < len(lines):
                    raise ValueError("Invalid original block offset")
                record = json.loads(lines[pos])
                row = unpack(record)
                if row[:4] != (inst, seq, src, cat) or row[-1] != signature:
                    raise ValueError("Original identity does not match projection")
                previous = (
                    (revision, prior, signature) if revision is not None else None
                )
                index(db, ident, record, previous=previous)
            last = chunk[-1][0]
            if source is not None:
                db.execute(
                    "INSERT OR REPLACE INTO broadcast_scope VALUES(?,?,?)",
                    (source, radio_id.VERSION, last),
                )
            else:
                db.execute(
                    "INSERT OR REPLACE INTO broadcast_progress VALUES(1,?,?)",
                    (radio_id.VERSION, last),
                )
                db.execute(
                    "INSERT OR REPLACE INTO broadcast_ready SELECT 1,? "
                    "WHERE NOT EXISTS(SELECT 1 FROM reading WHERE id>?)",
                    (radio_id.VERSION, last),
                )
        done += len(chunk)
    return done
