"""Online SQLite backup and restore rehearsal with a synthetic WAL writer."""
from pathlib import Path
import sqlite3
import tempfile


def run():
    with tempfile.TemporaryDirectory() as tmp:
        root = Path(tmp)
        with sqlite3.connect(root / "live.db") as live, sqlite3.connect(root / "copy.db") as copy:
            live.execute("PRAGMA journal_mode=WAL")
            live.execute("PRAGMA user_version=12")
            live.execute("CREATE TABLE observation(src TEXT, k TEXT, t INTEGER, PRIMARY KEY(src,k))")
            live.executemany("INSERT INTO observation VALUES(?,?,?)", [("synthetic", str(i), 7) for i in range(20)])
            live.commit()
            assert (root / "live.db-wal").stat().st_size > 0
            live.backup(copy)
            live.execute("INSERT INTO observation VALUES('synthetic','late',1)")
            live.commit()
        with sqlite3.connect(f"file:{root / 'copy.db'}?mode=ro", uri=True) as restored:
            assert restored.execute("PRAGMA integrity_check").fetchone() == ("ok",)
            assert restored.execute("PRAGMA user_version").fetchone() == (12,)
            assert restored.execute("SELECT count(*),count(DISTINCT k) FROM observation").fetchone() == (20,20)
        print("Synthetic online backup reopened with 20 distinct committed records; late insert stayed in the source.")


if __name__ == "__main__":
    run()
