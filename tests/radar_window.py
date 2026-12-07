"""Run the Android scope's production SQLite statement against synthetic observations."""
from pathlib import Path
import sqlite3
import unittest

QUERY = (Path(__file__).resolve().parents[1] / "android/app/src/main/assets/radar-window.sql").read_text()
NOW = 1_800_000_000_000


class RadarWindow(unittest.TestCase):
    def setUp(self):
        self.db = sqlite3.connect(":memory:")
        self.db.executescript("""
            CREATE TABLE observation(identity, t INTEGER, src, category, signal REAL, sid, row);
            CREATE INDEX by_identity ON observation(identity,t);
            CREATE TABLE receipt(name TEXT PRIMARY KEY,row TEXT);
            CREATE TABLE familiar_identity(protocol,addr,relationship DEFAULT 'Familiar',label DEFAULT '',PRIMARY KEY(protocol,addr));
            CREATE TABLE identity_note(identity PRIMARY KEY,label);
            CREATE TABLE asset(id PRIMARY KEY,name);
            CREATE TABLE asset_identity(protocol,addr,asset_id,confidence,hostname,PRIMARY KEY(protocol,addr));
        """)

    def tearDown(self):
        self.db.close()

    def sample(self, identity, time, level, src="Bluetooth LE", cls="advertisement", sid="A"):
        self.db.execute("INSERT INTO observation VALUES (?,?,?,?,?,?,?)",
                        (src + "|" + identity, time, src, cls, level, sid, f"{identity}@{time}"))

    def frame(self, src="All", session="", density=36, minimum=-200, rank="All"):
        return self.db.execute(QUERY, (NOW - 300_000, NOW, src, session, density, minimum, rank)).fetchall()

    def test_report_rate_and_density(self):
        for n in range(1388):
            self.sample(str(n % 27), NOW - 30_000 + n * 21, -40 - n % 27)
        self.sample("quiet", NOW - 55_000, -109)
        rows = self.frame(density=16)
        self.assertEqual(rows[0][:3], (1389, 1389, 28))
        self.assertEqual(len(rows), 16)
        self.assertIn(f"quiet@{NOW - 55_000}", [r[3] for r in self.frame()])

    def test_expiry_filter_bad_signal_and_same_millisecond(self):
        self.sample("old", NOW-300_001, -70)
        self.sample("future", NOW+1, -70)
        self.sample("edge", NOW-300_000, -75)
        self.sample("edge", NOW-300_000, None)
        self.sample("other", NOW, -66, src="LoRa", cls="fresh")
        self.sample("cache", NOW, -81, src="Android Wi-Fi", cls="platform_cache")
        self.sample("duplicate-time", NOW-300_000, -72, sid="B")
        rows = self.frame("Bluetooth LE", "A")
        self.assertEqual(rows[0][:3], (4, 1, 1))
        self.assertEqual(rows[0][3], f"edge@{NOW-300_000}")
        self.assertEqual(self.frame("Native Wi-Fi")[0][:4], (5, 0, 0, None))
        self.assertEqual(self.frame(session="missing"), [])

    def test_known_filter_precedes_density_and_does_not_follow_address_changes(self):
        self.sample("02:00:00:00:00:0a", NOW-40_000, -82)
        for n in range(75):
            self.sample(f"02:00:00:01:00:{n:02x}", NOW-n, -61)
        self.db.execute("INSERT INTO asset VALUES ('a','Owned bench asset')")
        self.db.execute("INSERT INTO asset_identity VALUES ('ble','02:00:00:00:00:0A','a','verified','')")
        hit=self.frame(density=1,rank="known")[0]
        self.assertEqual((76,1,1),hit[:3])
        self.assertEqual(("verified","Owned bench asset"),hit[6:8])
        self.assertEqual(75,self.frame(rank="unclassified")[0][2])
        self.assertEqual(75,self.frame(rank="Hide verified equipment")[0][2])
        self.db.execute("INSERT INTO receipt VALUES ('inventory-dispute/ble/02:00:00:00:00:0A/a','{}')")
        self.assertEqual(76, self.frame(rank="Hide verified equipment")[0][2])
        self.assertEqual(0, self.frame(rank="known")[0][2])
        disputed = next(r for r in self.frame(density=100) if r[6] == "disputed")
        self.assertEqual("", disputed[7])
        self.db.execute("DELETE FROM receipt")
        self.db.execute("UPDATE asset_identity SET confidence='unclassified'")
        self.assertEqual(0,self.frame(rank="known")[0][2])

    def test_independent_sources_and_reversible_exact_familiar_marker(self):
        addr = "02:00:5E:00:53:0A"
        self.sample(addr, NOW, -72)
        self.sample(addr + "||2412", NOW, -55, src="Android Wi-Fi", cls="platform_update")
        self.sample("node", NOW, -99, src="LoRa", cls="fresh")
        self.db.execute("INSERT INTO familiar_identity(protocol,addr) VALUES ('wifi',?)", (addr,))
        self.assertEqual(self.frame(src="|Bluetooth LE|Android Wi-Fi|")[0][:3], (3, 2, 2))
        self.assertEqual(self.frame(rank="familiar")[0][6], "familiar")
        self.assertEqual(self.frame(rank="unclassified")[0][2], 2)
        self.assertEqual(self.frame(rank="known")[0][2], 0)
        self.db.execute("DELETE FROM familiar_identity WHERE protocol='wifi' AND addr=?", (addr,))
        self.assertEqual(self.frame(rank="unclassified")[0][2], 3)
        self.assertEqual(self.frame(src="||")[0][2], 0)

    def test_strength_filter_uses_newest_measurement(self):
        self.sample("rec", NOW-2000, -43)
        self.sample("rec", NOW, -90)
        self.sample("near", NOW, -41)
        self.assertEqual(self.frame(minimum=-60)[0][2], 1)

    def test_family_labels_are_exact_and_do_not_upgrade_confidence(self):
        addr = "02:00:5E:00:53:0A"
        self.sample(addr, NOW, -50)
        self.sample("02:00:5E:00:53:0B", NOW, -50)
        self.sample(addr, NOW, -50, src="Bluetooth Classic", cls="classic_response")
        self.db.execute("INSERT INTO familiar_identity VALUES ('ble',?,'Family device','Bench tablet')", (addr,))
        row = self.frame(rank="familiar")[0]
        self.assertEqual(row[2], 1)
        self.assertEqual(row[5:10], ("Bench tablet", "familiar", "", "", "Family device"))
        self.assertEqual(self.frame(rank="known")[0][2], 0)
        self.assertEqual(self.frame(rank="unclassified")[0][2], 2)


if __name__ == "__main__":
    unittest.main()
