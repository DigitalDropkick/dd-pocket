"""Synthetic security and evidence regressions for the offline hardware inventory."""

import argparse
import contextlib
import hashlib
import io
import json
import sys
import tempfile
import unittest
import uuid
import zipfile
from pathlib import Path
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools/asset_inventory"))
import inventory
from pocket_source import extract
from reconcile import appliance, infrastructure, mac, reconcile

A = "02:11:22:33:44:50"
B = "02:11:22:33:44:51"
ID = str(uuid.UUID(int=1))
AT = "2026-01-02T03:04:05+00:00"


def host():
    return dict(
        schema="dd-pocket-host-v1",
        hostname="bench",
        collected_at=AT,
        os="Linux",
        interfaces=[
            dict(
                name="wl-test",
                medium="wifi",
                current=A,
                permanent=B,
                ipv4=["192.0.2.7"],
            ),
            dict(name="vnet0", medium="virtual", current=A, permanent="", ipv4=[]),
        ],
        controllers=[{"Address": A}],
        peripherals=[
            dict(
                Address=B,
                Name="Shared accessory",
                Paired=True,
                Connected=False,
                transport="bluetooth_unspecified",
            )
        ],
        neighbors=[],
        usb=[],
        limitations=[],
    )


def evidence():
    return dict(
        assets=[dict(id=ID, name="Bench")],
        identities=[
            dict(
                asset_id=ID, addr=A, protocol="wifi", confidence="verified", evidence={}
            )
        ],
        observations=[
            dict(
                role="wifi",
                address=A,
                names=["Test AP"],
                rows=4,
                last=99,
                source="Native Wi-Fi",
            )
        ],
    )


class InventoryTest(unittest.TestCase):
    def test_bluetooth_does_not_use_the_ethernet_group_bit(self):
        address = "C1:11:22:33:44:50"
        self.assertFalse(mac(address))
        with tempfile.TemporaryDirectory() as tmp:
            report = Path(tmp) / "report.json"
            report.write_text(json.dumps({"schema":"dd-pocket-ble-v2",
                "observations":[{"address":address,"samples":3}]}))
            sites = inventory.site_visits({"site_surveys":[{"site":"bench","path":str(report)}]})
            self.assertEqual(sites["bench"]["ble|" + address]["visits"], 1)
        record = host()
        record["controllers"][0]["Address"] = address
        record["peripherals"][0]["Address"] = address
        result = reconcile({"bench": record}, {"bench": {"state":"collected"}}, {}, {},
                           {"hosts":{"bench":{}}}, [])
        self.assertEqual(result["candidates"][0]["address"], address)
        self.assertTrue(any(i["protocol"] == "bt_controller" and i["address"] == address
                        for a in result["preview"]["assets"] for i in a["identities"]))

    def test_roles_and_rotations(self):
        d = host()
        r = reconcile(
            {"bench": d},
            {"bench": {"state": "collected"}},
            evidence(),
            {},
            {"hosts": {"bench": {"asset_id": ID}}, "client_only_asset_ids": [ID]},
            [],
        )
        members = r["preview"]["assets"][0]["identities"]
        self.assertEqual(
            {(m["protocol"], m["address"]) for m in members},
            {("network_client", A), ("network_client", B), ("bt_controller", A)},
        )
        self.assertFalse(any(m["evidence"].get("allowed", False) for m in members))
        self.assertEqual(len(r["candidates"]), 1)
        self.assertFalse(r["candidates"][0]["connected"])
        self.assertEqual(r["conflicts"][0]["journal_rows"], 4)

    def test_manual_confirmation_requires_evidence_for_transport(self):
        cfg = {
            "hosts": {"bench": {"asset_id": ID}},
            "confirmed_peripherals": [
                dict(
                    host="bench",
                    asset_id=str(uuid.UUID(int=2)),
                    asset="Keyboard",
                    role="ble",
                    address=B,
                    confirmed_at=AT,
                    note="Owner confirmed pairing record",
                )
            ],
        }
        with self.assertRaises(ValueError):
            reconcile(
                {"bench": host()},
                {"bench": {"state": "collected"}},
                evidence(),
                {},
                cfg,
                [],
            )
        cfg["confirmed_peripherals"][0]["role"] = "bt_pairing"
        r = reconcile(
            {"bench": host()},
            {"bench": {"state": "collected"}},
            evidence(),
            {},
            cfg,
            [],
        )
        self.assertEqual(
            r["preview"]["assets"][-1]["identities"][0]["protocol"], "bt_pairing"
        )

    def test_disagreement_blocks_both_proposals(self):
        opts = {
            "hosts": {
                "bench": {"asset_id": ID},
                "second": {"asset_id": str(uuid.UUID(int=2))},
            }
        }
        r = reconcile(
            {"bench": host(), "second": host()},
            {k: {"state": "collected"} for k in opts["hosts"]},
            evidence(),
            {},
            opts,
            [],
        )
        self.assertEqual(r["preview"]["assets"], [])
        self.assertIn("candidate", r["conflicts"][0])

    def test_tables_do_not_claim_wifi_association(self):
        rows = infrastructure(
            "execute dhcp lease-list\ninternal\n192.0.2.1 "
            + A
            + " bench\nget system arp\n192.0.2.1 7 "
            + A
            + " internal\n198.51.100.1 2 "
            + B
            + " wan1",
            "operator",
            "date",
        )
        self.assertEqual([r["kind"] for r in rows], ["dhcp", "arp"])
        self.assertNotIn("bssid", rows[0])
        self.assertEqual(rows[1]["age_minutes"], 7)
        self.assertFalse(mac("02:00:00:00:00:00"))
        self.assertFalse(mac("FF:FF:FF:FF:FF:FF"))

    def test_station_snapshot_preview_keeps_only_association_evidence(self):
        rows=[dict(kind="dhcp",address=B,source="lease",observed=AT),
              dict(kind="arp",address=B,source="neighbor",observed=AT),
              dict(kind="associated_client",address=B,bssid=A,source="Owned AP station table",
                   observed=AT,hostname="private-host",ip="192.0.2.8")]
        preview=reconcile({}, {}, evidence(), {}, {}, rows)["preview"]
        self.assertEqual(preview["station_snapshots"],[dict(address=B,bssid=A,
                         source="Owned AP station table",observed=AT)])
        self.assertFalse(preview["assets"])
        leases_only = reconcile({}, {}, evidence(), {}, {}, rows[:2])["preview"]
        self.assertNotIn("station_snapshots", leases_only)

    def test_masked_android_wifi_preserves_bssid_only(self):
        h = appliance(
            "time\t"
            + AT
            + "\nhost\tbench\tAndroid\tExample\tModel\t13\nwifi\tlab\t"
            + A
            + "\t02:00:00:00:00:00\t192.0.2.1"
        )
        self.assertEqual(h["associated_wifi"][0]["bssid"], A)
        self.assertEqual(h["associated_wifi"][0]["current"], "")
        with self.assertRaises(ValueError):
            inventory.validate(h, ["other"])

    def test_owner_scoped_survey_dedup(self):
        with tempfile.TemporaryDirectory() as tmp:
            p = Path(tmp) / "survey.json"
            p.write_text(
                json.dumps(
                    dict(
                        schema="dd-pocket-ble-v2",
                        observations=[dict(address=A, samples=2)],
                        outcome="complete",
                    )
                )
            )
            entry = dict(site="Bench", path=str(p))
            visits = inventory.site_visits(
                {"site_surveys": [entry, entry, dict(entry, site="Other")]}
            )
            self.assertEqual(visits["Bench"]["ble|" + A]["visits"], 1)
            self.assertIn("Other", visits)

    def test_journal_manifest_and_role(self):
        def write(p, good):
            val = dict(
                src="Android Wi-Fi",
                t=1000,
                row=dict(
                    addr=A,
                    name="Bench",
                    samples=3,
                    **{"class": "platform_cache"},
                    payload="private",
                    gps={"lat": 3},
                ),
            )
            body = (json.dumps(val) + "\n").encode()
            name = "android/observation.jsonl"
            with zipfile.ZipFile(p, "w") as z:
                z.writestr(name, body)
                z.writestr(
                    "SHA256SUMS",
                    (hashlib.sha256(body).hexdigest() if good else "0" * 64)
                    + "  "
                    + name
                    + "\n",
                )

        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "e.zip"
            write(path, True)
            v = extract(path)
            self.assertEqual(v["observations"][0]["category"], "platform_cache")
            self.assertNotIn("payload", json.dumps(v))
            self.assertNotIn('"gps"', json.dumps(v))
            write(path, False)
            with self.assertRaises(ValueError):
                extract(path)

    def test_durable_session_overlap_and_digest(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            full = root / "base.zip"
            s = root / "dd-pocket-android-bench.zip"

            def archive(path, member, lines):
                raw = b"".join((json.dumps(x) + "\n").encode() for x in lines)
                with zipfile.ZipFile(path, "w") as z:
                    z.writestr(member, raw)
                    z.writestr(
                        "SHA256SUMS",
                        hashlib.sha256(raw).hexdigest() + "  " + member + "\n",
                    )

            row = {
                "key": "one",
                "src": "Bluetooth LE",
                "addr": A,
                "at": 1000,
                "class": "advertisement",
                "rssi": -77,
            }
            archive(
                full,
                "android/observation.jsonl",
                [{"src": row["src"], "t": 1000, "k": "one", "row": row}],
            )
            archive(
                s,
                "survey.jsonl",
                [
                    {"kind": "observation", "record": row},
                    {"kind": "observation", "record": dict(row, key="two", rssi=-59, samples=18)},
                ],
            )
            d = extract(full, root)
            self.assertEqual(sum(d["row_counts"].values()), 2)
            self.assertEqual(d["session_receipts"][0]["overlap_rows"], 1)
            self.assertEqual(d["session_receipts"][0]["additional_rows"], 1)
            group = d["observations"][0]
            self.assertEqual((group["rssi_rows"], group["rssi_min_dbm"], group["rssi_max_dbm"],
                              group["rssi_sum_dbm"], group["samples"]), (2, -77, -59, -136, 19))

    def test_ap_summaries_do_not_double_count(self):
        with tempfile.TemporaryDirectory() as tmp:
            p = Path(tmp) / "summary"
            p.write_text(
                json.dumps(
                    {"observed_bssids": [{"bssid": A, "surveys_observed": [1, 1, 2]}]}
                )
            )
            e = {"site": "lab", "path": str(p)}
            self.assertEqual(
                inventory.site_visits({"site_wifi_summaries": [e, e]})["lab"][
                    "wifi|" + A
                ]["visits"],
                2,
            )

    def test_refresh_then_failure_then_owner_import(self):
        with tempfile.TemporaryDirectory() as tmp:
            p = Path(tmp)
            target = p / "private"
            conf = p / "cfg"
            conf.write_text(
                json.dumps(
                    {"hosts": {"x": {"platform": "local", "hostnames": ["bench"]}}}
                )
            )
            opt = argparse.Namespace(
                config=str(conf),
                output=str(target),
                host=None,
                all=True,
                dry_run=False,
                incremental_hours=0,
                import_host=[],
            )

            def latest():
                return target / "runs" / (target / "latest").read_text().strip()

            with (
                patch.object(inventory, "peer_map", return_value=[]),
                contextlib.redirect_stdout(io.StringIO()),
            ):
                with patch.object(inventory, "refresh", return_value=host()):
                    inventory.run(opt)
                before = latest()
                with patch.object(
                    inventory, "refresh", side_effect=ValueError("offline")
                ):
                    inventory.run(opt)
                after = latest()
                s = inventory.read(after / "source-status.json")["x"]
                self.assertEqual(s["state"], "unavailable")
                self.assertEqual(s["last_success"], AT)
                self.assertEqual(
                    inventory.read(before / "hosts.json"),
                    inventory.read(after / "hosts.json"),
                )
                self.assertEqual((after / "hosts.json").stat().st_mode & 0o777, 0o600)
                cfg = inventory.read(conf)
                restored = inventory.read(before / "registry-preview.json")["assets"]
                registry_file = p / "owner.json"
                current = {"schema": "dd-pocket-personal-registry-v3", "assets": restored}
                registry_file.write_text(json.dumps(current))
                cfg["current_registry"] = str(registry_file)
                conf.write_text(json.dumps(cfg))
                inp = p / "host.json"
                inp.write_text(json.dumps(host()))
                opt.import_host = ["x=" + str(inp)]
                inventory.run(opt)
                self.assertEqual(
                    inventory.read(latest() / "source-status.json")["x"]["state"],
                    "owner_import",
                )
                self.assertFalse(inventory.read(latest() / "registry-preview.json")["assets"])
                last_good = latest()
                current["assets"] = restored + restored
                registry_file.write_text(json.dumps(current))
                with self.assertRaises(ValueError):
                    inventory.run(opt)
                self.assertEqual(latest(), last_good)
                for line in (latest() / "SHA256SUMS").read_text().splitlines():
                    digest, name = line.split(None, 1)
                    self.assertEqual(
                        hashlib.sha256((latest() / name).read_bytes()).hexdigest(),
                        digest,
                    )


if __name__ == "__main__":
    unittest.main()
