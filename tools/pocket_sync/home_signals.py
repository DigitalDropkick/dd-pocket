"""Rebuildable station-side Home day counts. All source readings remain in the private index."""

import datetime as dt
import hashlib
import json
from functools import lru_cache
from zoneinfo import ZoneInfo


EASTERN = ZoneInfo("America/New_York")
SCHEMA = """
CREATE TABLE IF NOT EXISTS home_signal_day(
 installation TEXT NOT NULL, day TEXT NOT NULL, protocol TEXT NOT NULL, address TEXT NOT NULL,
 source TEXT NOT NULL, samples INTEGER NOT NULL, first_ms INTEGER NOT NULL,
 last_ms INTEGER NOT NULL, evidence_id INTEGER NOT NULL,
 PRIMARY KEY(installation,day,protocol,address,source));
CREATE INDEX IF NOT EXISTS home_signal_identity ON home_signal_day(protocol,address,day);
CREATE INDEX IF NOT EXISTS home_signal_dates ON home_signal_day(day,protocol);
CREATE TABLE IF NOT EXISTS home_signal_checkpoint(
 installation TEXT PRIMARY KEY, high_id INTEGER NOT NULL, assignment_digest TEXT NOT NULL);
"""


@lru_cache(maxsize=4096)
def eastern_day(hour):
    # All Pocket recordings are from modern Eastern time, whose day boundaries fall on UTC hours.
    return dt.datetime.fromtimestamp(hour * 3600, EASTERN).date().isoformat()


def project(db, installation):
    """Call inside the same write transaction as reviewed site context and its checkpoint."""
    stamp = hashlib.sha256(b"home-signal-day-v1\n")
    for sql in (
        "SELECT session,site FROM association WHERE installation=? ORDER BY session",
        "SELECT session,lo,hi,site FROM segment WHERE installation=? ORDER BY session,lo,hi",
    ):
        for row in db.execute(sql, (installation,)):
            stamp.update(json.dumps(list(row), separators=(",", ":")).encode() + b"\n")
        stamp.update(b"\n")
    digest = stamp.hexdigest()
    high = db.execute(
        "SELECT coalesce(max(id),0) FROM reading WHERE installation=?", (installation,)
    ).fetchone()[0]
    last = db.execute(
        "SELECT high_id,assignment_digest FROM home_signal_checkpoint WHERE installation=?",
        (installation,),
    ).fetchone()
    if last and last[0] == high and last[1] == digest:
        return
    after = 0
    if last and last[1] == digest and last[0] <= high:
        after = last[0]
    else:
        db.execute("DELETE FROM home_signal_day WHERE installation=?", (installation,))
    db.create_function("pocket_eastern_day", 1, eastern_day, deterministic=True)
    db.execute(
        """
        INSERT INTO home_signal_day
        SELECT r.installation, pocket_eastern_day(r.recorded/3600000),
               CASE r.source WHEN 'Bluetooth LE' THEN 'ble'
                             WHEN 'Bluetooth Classic' THEN 'classic' ELSE 'wifi' END,
               upper(r.address), r.source, count(*), min(r.recorded), max(r.recorded), max(r.id)
        FROM reading r
        LEFT JOIN capture_reading cr ON cr.ident=r.id
        LEFT JOIN association ca ON ca.installation=r.installation AND ca.session='capture/'||cr.capture
        LEFT JOIN association a ON a.installation=r.installation AND a.session=r.session
        LEFT JOIN segment sg ON sg.installation=r.installation AND sg.session=r.session
                            AND r.journal>=sg.lo AND r.journal<sg.hi
        WHERE r.installation=? AND r.id>? AND r.id<=? AND r.recorded IS NOT NULL AND r.address<>''
          AND coalesce(sg.site,a.site,ca.site)='home'
          AND ((r.source='Bluetooth LE' AND r.category='advertisement')
            OR (r.source='Bluetooth Classic' AND r.category='classic_response')
            OR (r.source IN ('Android Wi-Fi','Native Wi-Fi')
                AND r.category IN ('beacon','dwell_summary','platform_update')))
        GROUP BY 1,2,3,4,5
        ON CONFLICT(installation,day,protocol,address,source) DO UPDATE SET
          samples=samples+excluded.samples, first_ms=min(first_ms,excluded.first_ms),
          last_ms=max(last_ms,excluded.last_ms), evidence_id=max(evidence_id,excluded.evidence_id)
        """,
        (installation, after, high),
    )
    db.execute(
        "INSERT OR REPLACE INTO home_signal_checkpoint VALUES(?,?,?)",
        (installation, high, digest),
    )
