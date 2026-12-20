"""Exercise the shareable ZIP queries on WAL with an independent writer."""

import json
from pathlib import Path
import re
import sqlite3
from contextlib import closing
import tempfile
import unittest

SOURCE = (
    Path(__file__).resolve().parents[2]
    / "android/app/src/main/java/com/digitaldropkick/pocket/ShareableExport.java"
).read_text()


def statement(name):
    match = re.search(r"static final String " + name + r"\s*=(.*?);", SOURCE, re.S)
    return "".join(map(json.loads, re.findall(r'"[^"]*"', match[1])))


class ShareableSnapshot(unittest.TestCase):
    def test_writer_progress_during_pages_and_reused_rowid(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "synthetic.db"
            with (
                closing(sqlite3.connect(path)) as db,
                closing(sqlite3.connect(path, timeout=0)) as writer,
            ):
                db.executescript("""
                    PRAGMA journal_mode=WAL;
                    CREATE TABLE observation(row TEXT);
                    CREATE TABLE analysis_stream(seq INTEGER PRIMARY KEY AUTOINCREMENT, kind TEXT, k TEXT);
                    CREATE TRIGGER record AFTER INSERT ON observation BEGIN
                        INSERT INTO analysis_stream(kind,k) VALUES('observation',NEW.rowid);
                    END;
                    CREATE TRIGGER remove AFTER DELETE ON observation BEGIN
                        INSERT INTO analysis_stream(kind,k)
                        SELECT 'removed',CAST(seq AS TEXT) FROM analysis_stream
                        WHERE kind='observation' AND k=OLD.rowid;
                    END;
                """)
                db.executemany(
                    "INSERT INTO observation VALUES(?)", [(str(i),) for i in range(700)]
                )
                db.commit()
                high, seq = db.execute(statement("BOUNDS")).fetchone()
                self.assertEqual((high, seq), (700, 700))
                rows = []
                last = 0
                while last < high:
                    page = db.execute(statement("PAGE"), (str(last), str(high)))
                    first = next(page)
                    writer.execute("INSERT INTO observation VALUES('late')")
                    writer.commit()
                    entries = [first, *page]
                    self.assertLessEqual(len(entries), 256)
                    last = entries[-1][0]
                    rows.extend(value for _, value in entries)
                self.assertEqual(rows, list(map(str, range(700))))
                self.assertEqual(
                    writer.execute("SELECT count(*) FROM observation").fetchone()[0],
                    703,
                )
                watermark = (str(seq), str(seq))
                writer.execute("DELETE FROM observation WHERE rowid=703")
                writer.commit()
                self.assertIsNone(
                    db.execute(statement("REMOVED"), watermark).fetchone()
                )
                writer.execute(
                    "DELETE FROM observation WHERE rowid BETWEEN 700 AND 702"
                )
                writer.execute("INSERT INTO observation VALUES('reused')")
                writer.commit()
                self.assertEqual(
                    writer.execute("SELECT max(rowid) FROM observation").fetchone()[0],
                    high,
                )
                self.assertTrue(db.execute(statement("REMOVED"), watermark).fetchone())
                self.assertNotIn("beginTransaction", SOURCE)

    def test_one_exact_verified_label_set(self):
        with closing(sqlite3.connect(":memory:")) as db:
            db.executescript("""
                CREATE TABLE asset(id TEXT PRIMARY KEY,name TEXT);
                CREATE TABLE asset_identity(protocol TEXT,addr TEXT,asset_id TEXT,confidence TEXT,evidence TEXT);
                CREATE TABLE receipt(name TEXT PRIMARY KEY);
                INSERT INTO asset VALUES('bench','Reviewed title');
                INSERT INTO asset_identity VALUES
                    ('ble','A','bench','verified','{}'),
                    ('wifi','A','bench','verified','{}'),
                    ('ble','B','bench','probable','{}');
                INSERT INTO receipt VALUES('inventory-dispute/wifi/A/bench');
            """)
            self.assertEqual(
                db.execute(statement("REVIEWED"), ("inventory-dispute/",)).fetchall(),
                [("ble", "A", "bench", "Reviewed title", "verified", "{}")],
            )
