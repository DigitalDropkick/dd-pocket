"""Independent synthetic multi-stage reconciliation on a disposable Android 13 installation."""

import hashlib
import io
import json
import re
import subprocess
import sys
import tempfile
import uuid
from pathlib import Path
from xml.etree import ElementTree as ET
from zipfile import ZipFile

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from live_radar_emulator import adb, enable_live_ui, launch, pkg, serial, shell, sql
from verify_guided_home import verify

A, B, V = "02:00:00:00:00:11", "02:00:00:00:00:12", "02:00:00:00:00:13"
W, C, D = "02:00:00:00:01:10", "02:00:00:00:01:11", "02:00:00:00:00:14"
DURATIONS = [600, 300, 300, 300, 300, 600]
BLE, WIFI, CLASSIC = "Bluetooth LE", "Android Wi-Fi", "Bluetooth Classic"


def run(apk):
    assert pkg.endswith(".debug") and shell("getprop", "ro.kernel.qemu") == "1"
    assert shell("getprop", "ro.build.version.sdk") == "33"
    assert "Success" in adb("install", "-r", str(Path(apk).resolve()))
    assert shell("pm", "clear", pkg) == "Success"
    launch()
    ui = enable_live_ui()
    assert ui(description="Home tab").wait(timeout=16)
    shell("am", "force-stop", pkg)
    stamp = 1700000000000
    when = stamp
    trial = dict(
        id=str(uuid.uuid4()),
        site="Home",
        schema="dd-pocket-guided-home-v1",
        created_ms=stamp,
        stage=6,
        state="complete",
        segments=[],
        events=[],
        priorities=[A, B],
        decisions={},
    )
    statements = []
    expected = []

    def insert(table, columns, values):
        def quote(value):
            if value is None:
                return "NULL"
            if isinstance(value, (float, int)):
                return str(value)
            return "'" + str(value).replace("'", "''") + "'"

        statements.append(
            "INSERT INTO "
            + table
            + "("
            + ",".join(columns)
            + ") VALUES("
            + ",".join(map(quote, values))
            + ");"
        )

    def obs(sid, src, addr, at, signal, tag, stage=None):
        cat = (
            {
                BLE: "advertisement",
                WIFI: "platform_update",
                CLASSIC: "classic_response",
            }.get(src, "local_event")
            if tag is None
            else tag
        )
        key = str(uuid.uuid4())
        raw = dict(
            src=src,
            addr=addr,
            at=at,
            rssi=signal,
            key=key,
            session=sid,
            samples=1,
            name="Fixture",
            **{"class": cat},
        )
        if src == BLE:
            raw["metadata"] = {
                "companies": [{"id": 65535, "company": "Fixture vendor"}],
                "services": [{"uuid": "dead", "signature": "Test service"}],
            }
        insert(
            "observation",
            [
                "src",
                "k",
                "identity",
                "t",
                "row",
                "sid",
                "radio_addr",
                "category",
                "signal",
            ],
            [src, key, src + "|" + addr, at, json.dumps(raw), sid, addr, cat, signal],
        )
        if stage is not None:
            expected.append((stage, src, addr, cat, signal))

    insert("asset", ["id", "name"], ["fixture", "Owned fixture"])
    insert(
        "asset_identity",
        ["protocol", "addr", "asset_id", "confidence", "hostname", "evidence"],
        ["ble", A, "fixture", "verified", "", "{}"],
    )
    home = sql("select id from site_reference where site='home' and origin='canonical'")
    assert home.isdecimal(), "Expected one existing canonical Home"
    insert("site_survey", ["ref", "sid", "linked_at"], [int(home), "prior", stamp - 6000])
    obs("prior", BLE, A, stamp - 7000, -81, None)
    obs("unrelated", BLE, D, stamp + 3000, -10, None)
    for n, secs in enumerate(DURATIONS):
        owner = str(uuid.uuid4())
        start = when
        end = start + secs * 1000
        trial["segments"].append(
            dict(
                stage=n,
                owner=owner,
                start_ms=start,
                end_ms=end,
                start_elapsed=0,
                active_ms=secs * 1000,
                planned_ms=secs * 1000,
                outcome="Completed",
                confirmed=True,
                boot=0,
            )
        )
        for src in [BLE, WIFI, CLASSIC]:
            sid = str(uuid.uuid4())
            insert(
                "receipt",
                ["name", "row"],
                ["coverage-owner/" + owner + "/" + sid, json.dumps({"source": src})],
            )
            insert(
                "field_run",
                ["id", "started", "duration", "sources", "state", "ended", "measured"],
                [sid, start, secs, src, "complete", end, 1],
            )
            if src == BLE:
                addrs = (
                    [C]
                    + ([A] if n in [0, 1, 5] else [])
                    + ([B] if n in [0, 1, 2, 5] else [])
                    + ([V] if n == 4 else [])
                )
            elif src == WIFI:
                addrs = [C] + ([W] if n in [0, 5] else [])
            else:
                addrs = [C]
            for addr in addrs:
                for i, dbm in enumerate([-80, -65, -40]):
                    obs(sid, src, addr, start + 1000 * (i + 1), dbm, None, n)
            if src == BLE:
                obs(
                    sid,
                    "Phone Bluetooth",
                    "adapter",
                    start + 1500,
                    None,
                    "local_event",
                    n,
                )
            if src == WIFI:
                obs(sid, src, A, start + 500, -15, "cached", n)
                obs(sid, src, D, start - 30000, -13, "cached", n)
        gps = str(uuid.uuid4())
        insert(
            "receipt",
            ["name", "row"],
            ["coverage-owner/" + owner + "/" + gps, '{"source":"USB / GPS"}'],
        )
        insert(
            "session_event",
            ["sid", "kind", "t", "row"],
            [
                gps,
                "fix",
                start + 1500,
                json.dumps(
                    {
                        "time": (start + 1500) / 1000,
                        "accuracy_m": 4,
                        "lat": 0.001,
                        "lon": 0.002,
                    }
                ),
            ],
        )
        when = end + 10000
    subprocess.run(
        [
            "adb",
            "-s",
            serial,
            "shell",
            "run-as",
            pkg,
            "sqlite3",
            "databases/rf-field-v1.db",
        ],
        input="BEGIN;\n" + "\n".join(statements) + "\nCOMMIT;\n",
        text=True,
        check=True,
        capture_output=True,
    )
    tree = ET.Element("map")
    ET.SubElement(tree, "string", name="current").text = trial["id"]
    ET.SubElement(tree, "string", name="trial/" + trial["id"]).text = json.dumps(trial)
    blob = ET.tostring(tree, encoding="utf-8", xml_declaration=True)
    with tempfile.TemporaryDirectory() as temp:
        f = Path(temp) / "prefs.xml"
        f.write_bytes(blob)
        remote = "/data/local/tmp/home-test-" + uuid.uuid4().hex + ".xml"
        adb("push", str(f), remote)
        try:
            shell("run-as", pkg, "cp", remote, "shared_prefs/guided-home-v1.xml")
        finally:
            shell("rm", remote)
    launch()
    assert ui(description="Home tab").wait(timeout=12)

    def tap(label):
        obj = ui(textMatches="(?i)^" + re.escape(label) + "$")
        if not obj.wait(timeout=2) and ui(scrollable=True).exists:
            ui(scrollable=True).scroll.toBeginning(max_swipes=10)
            if not obj.exists:
                ui(scrollable=True).scroll.to(
                    textMatches="(?i)^" + re.escape(label) + "$"
                )
        obj.click(timeout=12)

    tap("Guided Home test")
    tap("Stage comparisons and candidates")
    assert ui(text="Home-Baseline").wait(timeout=18)
    tap("Review identity suggestions")
    ui(textContains="iPhone Bluetooth").click(timeout=12)
    tap("Accept candidate")
    tap("Export private test ZIP")
    tap("Choose local file")
    ui(resourceId="android:id/button1", textMatches="(?i)save").click(timeout=15)
    assert ui(textContains="Verified private ZIP saved").wait(timeout=30)
    file = shell(
        "find", "/sdcard/Download", "-name", "DD-Pocket-Home-" + trial["id"] + ".zip"
    )
    exported = subprocess.check_output(["adb", "-s", serial, "exec-out", "cat", file])
    verified = verify(io.BytesIO(exported))
    assert verified["single_window_stages_reconciled"] == 6
    assert verified["raw_observations"] == len(expected)
    with ZipFile(io.BytesIO(exported)) as z:
        for item in z.read("SHA256SUMS").decode().splitlines():
            sha, name = item.split(None, 1)
            assert hashlib.sha256(z.read(name)).hexdigest() == sha
        report = json.loads(z.read("analysis.json"))
        manifest = json.loads(z.read("manifest.json"))
        assert manifest["observation_rows"] == len(expected)
        assert len(report["suggestions"]) == 4, report["suggestions"]
        assert {r["subject"] for r in report["suggestions"]} == {
            "Beats",
            "iPad Bluetooth",
            "iPhone Bluetooth",
            "iPhone hotspot",
        }
        assert list(report["trial"]["decisions"].values()) == ["accepted candidate"]
        for i, s in enumerate(report["stages"]):
            assert (
                s["gps_fixes"] == 1
                and s["phone_local_events"] == 1
                and s["outside_stage_rows_by_source"] == {WIFI: 1}
            )
            assert s["other_rows"] == {WIFI + " / cached": 1}
            assert set(s["same_address_across_protocols"][C]) == {
                "wifi",
                "ble",
                "classic",
            }
            valid = [
                row
                for row in expected
                if row[0] == i
                and row[3] in ("advertisement", "platform_update", "classic_response")
            ]
            assert s["unique_radio_identities"] == len({(r[1], r[2]) for r in valid})
            for group in s["sources"]:
                assert group["observations"] == sum(
                    r[1] == group["source"] for r in valid
                )
                assert group["statistics"]["median_dbm"] == -65
                assert (
                    group["statistics"]["min_dbm"] == -80
                    and group["statistics"]["max_dbm"] == -40
                )
                if group["source"] == BLE:
                    assert (
                        group["statistics"]["ble_ads_per_recording_second"]
                        == group["observations"] / DURATIONS[i]
                    )
            ble = next(
                record
                for record in s["identities"]
                if record["role"] == "ble" and record["address"] == C
            )
            assert ble["companies"] == ["65535 Fixture vendor"] and ble["services"] == [
                "dead Test service"
            ]
        assert "ble|" + A in report["stages"][2]["not_reobserved"]
        assert {"ble|" + A, "ble|" + B, "wifi|" + W} <= set(
            report["stages"][5]["returned"]
        )
        assert "ble|" + V in report["stages"][4]["first_in_test"]
        evidence = [
            json.loads(line) for line in z.read("stage-evidence.jsonl").splitlines()
        ]
        assert len(
            {e["row"]["key"] for e in evidence if e["table_or_event"] == "observation"}
        ) == len(expected)
        assert (
            manifest["session_events"]
            == sum(e["table_or_event"] == "fix" for e in evidence)
            == 6
        )
        history = next(
            x
            for x in report["historical_before_trial"]
            if x["role"] == "ble" and x["address"] == A
        )
        assert history["explicit_home_surveys"] == 1 and history["measured"] == 1
        assert (
            history["registry"][0]["same_radio_role"]
            and history["registry"][0]["confidence"] == "verified"
        )
        assert all(r["address"] != D for s in report["stages"] for r in s["identities"])
    assert sql("SELECT count(*) FROM asset_identity") == "1"
    print(
        "PASS synthetic six-stage comparison, all four action patterns, separate roles, aggregate and raw totals, median, GPS, cache and boundary exclusions, prior Home/registry match, private ZIP and review without promotion"
    )


if __name__ == "__main__":
    run(sys.argv[1])
