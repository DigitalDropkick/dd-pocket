"""Real SQLite page exhaustion on a bounded disposable file, followed by a retry."""
from pathlib import Path
import sqlite3
import tempfile
import unittest


class StorageLimit(unittest.TestCase):
    def test_failed_transaction_retains_source_and_confirmed_cursor(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "synthetic.db"
            with sqlite3.connect(path) as db:
                db.execute("PRAGMA page_size=1024")
                db.execute("CREATE TABLE source(id INTEGER PRIMARY KEY, data BLOB NOT NULL)")
                db.execute("CREATE TABLE cursor(value INTEGER NOT NULL)")
                db.execute("INSERT INTO source VALUES(1, x'05')")
                db.execute("INSERT INTO cursor VALUES(1)")
                db.commit()
                pages, = db.execute("PRAGMA page_count").fetchone()
                db.execute(f"PRAGMA max_page_count={pages + 1}")
                with self.assertRaises(sqlite3.OperationalError) as caught, db:
                    db.execute("UPDATE cursor SET value=2")
                    db.execute("INSERT INTO source VALUES(2, zeroblob(16384))")
                self.assertEqual(caught.exception.sqlite_errorcode, sqlite3.SQLITE_FULL)
            with sqlite3.connect(path) as db:
                self.assertEqual(db.execute("PRAGMA integrity_check").fetchone(), ("ok",))
                self.assertEqual(db.execute("SELECT value FROM cursor").fetchone(), (1,))
                self.assertEqual(db.execute("SELECT id,data FROM source").fetchall(), [(1, b"\x05")])
                with db:
                    db.execute("PRAGMA max_page_count=128")
                    db.execute("INSERT INTO source VALUES(2, zeroblob(16384))")
                    db.execute("UPDATE cursor SET value=2")
                self.assertEqual(db.execute("SELECT count(*) FROM source").fetchone(), (2,))
