"""Check the Android live read statements with a growing synthetic history."""

import json
import re
import sqlite3
import unittest
from pathlib import Path

SRC = Path(__file__).resolve().parents[2] / "android/app/src/main/java/com/digitaldropkick/pocket"


def statement(owner, constant):
    java = (SRC / (owner + ".java")).read_text()
    expression = java.split("private static final String " + constant + " =", 1)[1].split(";", 1)[0]
    literals = re.split(r"\s*\+\s*", expression.strip())
    return "".join(json.loads(value) for value in literals)


REFERENCE = statement("EnvironmentState", "REFERENCE_WIFI")
WRITERS = statement("EnvironmentEngine", "LATEST_WRITERS")
NATIVE, WIFI = "Native Wi-Fi", "Android Wi-Fi"


class ProjectionCost(unittest.TestCase):
    def setUp(self):
        self.db = sqlite3.connect(":memory:")
        self.addCleanup(self.db.close)
        self.db.executescript("""
            CREATE TABLE observation(src, radio_addr, t INTEGER, category, identity);
            CREATE INDEX observations_by_radio ON observation(src, radio_addr, t);
            CREATE TABLE site_expectation(ref INTEGER, protocol, addr, observed INTEGER,
                                          PRIMARY KEY(ref,protocol,addr));
            CREATE TABLE field_run(id TEXT PRIMARY KEY, sources TEXT, started INTEGER, state TEXT, ended INTEGER);
            CREATE INDEX field_ended ON field_run(ended,id);
            CREATE TABLE write_health(sid TEXT PRIMARY KEY,received,inserted,duplicates,failed);
        """)

    def work(self, query, args=()):
        # Compare SQLite instructions, independent of CPU speed or cache warmth.
        steps = 0

        def account():
            nonlocal steps
            steps += 10
            return 0

        self.db.set_progress_handler(account, 10)
        try:
            rows = sorted(self.db.execute(query, args))
        finally:
            self.db.set_progress_handler(None, 0)
        return rows, steps

    def test_probe_only_exact_reference_times_and_roles(self):
        self.db.executemany(
            "INSERT INTO site_expectation VALUES(?,?,?,?)",
            [
                (1, "wifi", "one", 100),
                (1, "wifi", "two", 200),
                (1, "ble", "three", 100),
                (2, "wifi", "other", 300),
                (1, "wifi", "unknown", None),
            ],
        )
        self.db.executemany(
            "INSERT INTO observation VALUES(?,?,?,?,?)",
            [
                (NATIVE, "one", 100, "beacon", "a"),
                (NATIVE, "one", 100, "beacon", "b"),
                (WIFI, "two", 200, "platform_update", "c"),
                (WIFI, "two", 200, "platform_cache", "cache"),
                (NATIVE, "one", 99, "beacon", "earlier"),
                (NATIVE, "other", 300, "beacon", "elsewhere"),
                (NATIVE, "three", 100, "beacon", "wrong-role"),
                ("Phone Bluetooth", "one", 100, "beacon", "wrong-source"),
            ],
        )
        args = (NATIVE, WIFI, "1")
        expected, small = self.work(REFERENCE, args)
        self.assertEqual(expected, [("one", "a"), ("one", "b"), ("two", "c")])
        self.db.executemany(
            "INSERT INTO observation VALUES(?,?,?,?,?)",
            ((NATIVE, "one", 1000 + i, "beacon", "older") for i in range(30000)),
        )
        observed, big = self.work(REFERENCE, args)
        self.assertEqual(observed, expected)
        self.assertLessEqual(big, 2 * small + 100)
        self.assertEqual(self.work(REFERENCE, (NATIVE, WIFI, 0))[0], [])
        self.assertEqual(self.work(REFERENCE, (NATIVE, WIFI, 2))[0], [("other", "elsewhere")])

    def test_latest_run_selected_before_joining_health(self):
        self.db.executemany(
            "INSERT INTO field_run VALUES (?,?,?,?,?)",
            [
                ("early", WIFI, 100, "complete", 101),
                ("empty", WIFI, 120, "collecting", None),
                ("first", "Bluetooth LE", 111, "stopped", 112),
                ("tie", "Bluetooth LE", 111, "partial", 113),
                ("missing", None, 200, "partial", 201),
            ],
        )
        self.db.executemany(
            "INSERT INTO write_health VALUES(?,4,3,1,0)",
            [(key,) for key in ("early", "first", "tie", "missing")],
        )
        self.assertEqual(
            self.work(WRITERS)[0], [("Bluetooth LE", "first", 111, "stopped", 4, 3, 1, 0)]
        )
        self.db.execute("INSERT INTO write_health VALUES ('empty',10,7,2,1)")
        self.assertIn((WIFI, "empty", 120, "collecting", 10, 7, 2, 1), self.work(WRITERS)[0])

    def test_more_runs_do_not_trigger_quadratic_work(self):
        def grow(low, high):
            self.db.executemany(
                "INSERT INTO field_run VALUES(?,?,?,'complete',?)",
                ((str(i), (WIFI, "Bluetooth LE")[i % 2], i, i + 1) for i in range(low, high)),
            )
            self.db.executemany(
                "INSERT INTO write_health VALUES(?,1,1,0,0)", ((str(i),) for i in range(low, high))
            )

        grow(0, 250)
        before, small = self.work(WRITERS)
        grow(250, 1000)
        after, big = self.work(WRITERS)
        self.assertEqual({row[1] for row in before}, {"248", "249"})
        self.assertEqual({row[1] for row in after}, {"998", "999"})
        self.assertLess(big, 6 * small)
