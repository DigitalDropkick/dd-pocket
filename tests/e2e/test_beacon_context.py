"""Public beacons only. Exercise the live byte cursor, history decoder and actual saved formats."""
import hashlib
import io
import json
import os
from pathlib import Path
import struct
import subprocess
import sys
import tempfile
import unittest
import zipfile

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT/"scripts"))
sys.path.insert(0, str(Path(__file__).parent))
from beacon_fixture import ADDR, AP, HEADER, frame, ie, record
from dd_beacon import BeaconStream, beacon_record, bssid_history, decoded_pcap
from dd_wifi_frames import address_allocation, packets, prefix_table


class BeaconContext(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.home = Path(tmp.name)
        self.folder = self.home/".local/share/dd-pocket/rf-surveys/20260101-010000-Test"
        self.folder.mkdir(parents=True)
        self.raw = self.folder/"2412.beacons.pcap"
        (self.folder/"2412.log").write_text("3 packets dropped by kernel\n")
        (self.folder/"coverage.csv").write_text("frequency_mhz,status\n2412,attempted\n")
        self.env = os.environ | {"HOME": str(self.home)}
        self.bins = ROOT/"scripts"

    def tool(self, *args):
        return subprocess.run(args, env=self.env, capture_output=True, check=True)

    def test_ieee_registry_is_offline_and_longest_prefix_wins(self):
        table=prefix_table()
        self.assertGreater(len(table),50000)
        for size in (6,7,9):
            prefix=next(k for k in table if len(k)==size and int(k[:2],16)&3==0
                        and not any(k.ljust(12,"0")[:n] in table for n in (7,9) if n>size))
            address=bytes.fromhex(prefix.ljust(12,"0")).hex(":")
            result=address_allocation(address)
            self.assertEqual((result["prefix"],result["bits"],result["registrant"]),(prefix,size*4,table[prefix]))
        self.assertNotIn("registrant",address_allocation(ADDR))

    def test_hidden_and_product_facts(self):
        p = frame(name=bytes(4))
        row, reason = beacon_record(1700000000,len(p),p,2412)
        ad = row["advertisement"]
        self.assertEqual((reason,ad["ssid_state"],row["mhz"],ad["advertised_primary_channel"]),("verified","hidden",2412,6))
        self.assertEqual(ad["advertised_authentication"],["SAE"])
        self.assertEqual(ad["wps_product"],dict(manufacturer="Bench Works",model_name="Bench One",model_number="S-1",device_type="Security camera (4/4)"))
        self.assertEqual(ad["advertised_phy"],["HE (802.11ax)","HT (802.11n)","VHT (802.11ac)"])
        self.assertEqual(ad["supported_rates_mbps"],[1,2])
        self.assertEqual((ad["country_code"],ad["beacon_interval_tu"]),("US",100))
        self.assertNotIn("EXCLUDED-SERIAL",json.dumps(row))
        for pkt in [frame(flags=64),frame(kind=0x08),frame(kind=0x50),frame(addr=bytes(6))]:
            self.assertIsNone(beacon_record(1,len(pkt),pkt,2412)[0])
        self.assertEqual(beacon_record(1,len(p),p,5200)[1],"other_frequency")
        rt = struct.pack("<BBHIHH",0,0,12,8,2412,0) # radio with frequency but no RSSI
        pkt = rt + frame()[16:]
        self.assertNotIn("rssi",beacon_record(1,len(pkt),pkt,2412)[0])
        pkt=frame(wps=False,extra=b"\xdd\x20\x00")
        self.assertFalse(beacon_record(1,len(pkt),pkt,2412)[0]["advertisement"]["information_elements_complete"])
        truncated=frame(flags=16) + bytes(2)
        ad = beacon_record(1,len(truncated)+2,truncated,2412)[0]["advertisement"]
        self.assertTrue(ad["information_elements_complete"])

    def test_beacon_without_receiver_signal_remains_selectable(self):
        rt = struct.pack("<BBHIHH",0,0,12,8,2412,0)
        self.raw.write_bytes(HEADER + record(rt + frame()[16:]))
        self.tool("bash", self.bins/"monreport", self.folder)
        saved = json.loads((self.folder/"inventory.json").read_bytes())
        self.assertEqual(saved["observations"], [])
        row, = saved["identity_only_observations"]
        self.assertEqual((row["bssid"], row["samples"], row["advertisement"]["ssid"]), (ADDR,1,"Fixture"))
        self.assertNotIn("rssi_avg", row)
        self.assertEqual(saved["coverage"][0]["valid_beacons"], 0)

    def test_frame_inspector_paging_scope_and_byte_reconciliation(self):
        from dd_beacon import frame_page
        extra = ie(250,bytes.fromhex("01ac77"))+ie(250,b"")+ie(255,b"\x7f")+ie(221,bytes.fromhex("0001027f"))
        packet = frame(name=b"",extra=extra,flags=16)+b"ABCD"
        raw = HEADER + record(frame(kind=8)) + record(frame(addr=bytes.fromhex("020000000003")))
        self.raw.write_bytes(raw + record(packet)*10)
        source = self.folder.name+"/"+self.raw.name
        history = bssid_history([self.folder],ADDR)["evidence"][0]
        args = [sys.executable,self.bins/"dd-pocket-results","bssid-frames",ADDR]
        def read(offset):
            receipt=json.loads(self.tool(*args,history["capture_key"]+"@"+str(offset)).stdout)
            return json.loads((self.home/"DD-Pocket-Reports"/receipt["file"]).read_bytes())
        first, start = read(history["first_frame_offset"]), len(raw)
        self.assertEqual((first["frames"][0]["offset"], first["records_checked"]), (start,8))
        last = read(first["next_offset"])
        self.assertEqual((len(last["frames"]), last["records_checked"]), (2,2))
        self.assertNotIn("next_offset", last)
        self.assertEqual(frame_page(self.raw,source,ADDR,2412,0)["records_checked"],10)
        for f in first["frames"]+last["frames"]:
            self.assertEqual(f["initial_radiotap_fields"],[1,3,5,6])
            original = bytes.fromhex(f["radiotap_hex"]+f["header_hex"])
            for field in f["fields"]:
                self.assertEqual(field["offset"],len(original))
                original += bytes((field["id"],field["declared_bytes"])) + bytes.fromhex(field["value_hex"])
            original += bytes.fromhex(f["trailer_hex"])
            self.assertEqual(original,packet)
            self.assertEqual(hashlib.sha256(original).hexdigest(), f["sha256"])
            self.assertEqual([x["value_hex"] for x in f["fields"] if x["id"]==250],["01ac77",""])
        self.raw.write_bytes(HEADER+record(frame(extra=b"\xdd\x09\x02")))
        truncated=read(0)["frames"][0]
        self.assertFalse(truncated["fields"][-1]["complete"])
        self.assertEqual(truncated["fields"][-1]["value_hex"],"02")
        for bad in ("../../etc/passwd@0", history["capture_key"]+"@-5",history["capture_key"]+"@12"):
            attempt=subprocess.run([*args,bad],env=self.env,capture_output=True)
            self.assertNotEqual(attempt.returncode,0)

    def test_unfinalized_legacy_survey_preserves_original_scope(self):
        (self.folder/"2412.log").write_text(f"1700000000.123 2412 MHz -51dBm signal BSSID:{ADDR} Beacon (Bench) ESS\n")
        item, = bssid_history([self.folder],ADDR)["evidence"]
        self.assertEqual((item["source_kind"],item["first_heard_ms"],item["ssid"],item["rssi_avg"]),
                         ("legacy_text",1700000000123,"Bench",-51))
        self.assertNotIn("product_evidence",item)

    def test_growing_queue_and_failed_tail(self):
        p = record(frame(name=b""))
        stream = BeaconStream(self.home/"reports", "a"*32,"quick",2)
        self.addCleanup(stream.interrupt)
        self.raw.write_bytes(HEADER + p + p[:9])
        stream.poll(self.folder)
        self.assertEqual((stream.status["seq"],stream.status["pending_capture_bytes"]),(1,9))
        with self.raw.open("ab") as f: f.write(p[9:])
        stream.poll(self.folder)
        stream.poll(self.folder)
        with self.raw.open("ab") as f: f.write(b"123")
        stream.poll(self.folder,True)
        stream.finish("partial")
        rows=[json.loads(l) for l in Path(stream.file.name).read_text().splitlines()]
        self.assertEqual([r["pcap_offset"] for r in rows],[24,24+len(p)])
        self.assertEqual(rows[0]["at"],1700000000123)
        self.assertEqual((stream.status["seq"],stream.status["pending_capture_bytes"]),(2,3))
        self.assertIn("Truncated",stream.raw_errors[2412])
        self.assertEqual(stream.status["drops_by_mhz"],{"2412":3})

    def test_reanalysis_history_and_export(self):
        p1 = record(frame(name=b"",extra=bytes.fromhex("0b050200803000")), sub=1000)
        p2 = record(frame(name=b"",wps=False),sub=2000)
        second = self.folder.parent/"20260102-010000-Test"
        second.mkdir()
        other = frame(addr=bytes.fromhex("020000000002"))
        self.raw.write_bytes(HEADER+p1+p2*100+record(other))
        (second/"2412.beacons.pcap").write_bytes(HEADER+record(frame(model=b"Bench Two")))
        for f in (self.folder,second):
            (f/"coverage.csv").write_text("frequency_mhz,status\n2412,attempted\n")
            self.tool("bash",self.bins/"monreport",f)
        old=self.folder.parent/"20251230-010000-Old"
        old.mkdir()
        (old/"coverage.csv").write_text("frequency_mhz,status\n2412,attempted\n")
        (old/"2412.log").write_text(f"1700000000.0 2412 MHz -51dBm signal BSSID:{ADDR} Beacon (Old) ESS\n")
        self.tool("bash",self.bins/"monreport",old)
        checksum=hashlib.sha256(self.raw.read_bytes()).digest()
        receipt=json.loads(self.tool(sys.executable,self.bins/"dd-pocket-results","bssid-history",ADDR).stdout)
        reports=self.home/"DD-Pocket-Reports"
        doc=json.loads((reports/receipt["file"]).read_bytes())
        self.assertEqual((doc["captures_checked"],doc["raw_frames_checked"],doc["limitations_count"]),(2,103,0))
        self.assertEqual(sum(r["samples"] for r in doc["evidence"]),103)
        choices=[r["product_evidence"]["model_name"][0]["value"] for r in doc["evidence"] if "product_evidence" in r]
        self.assertEqual(choices,["Bench One","Bench Two"])
        original = next(r for r in doc["evidence"] if "ap_reported_load" in r)
        self.assertEqual((original["ap_reported_load"]["stations_min"], original["ap_reported_load"]["utilization_255_max"]), (2,128))
        self.assertEqual(original["broadcast_clues"]["security_details"]["Pairwise cipher CCMP-128"]["samples"],101)
        self.assertIn("Protected management frames not advertised as capable", original["broadcast_clues"]["security_details"])
        self.assertIn("50:6f:9a:09",original["broadcast_clues"]["vendor_element_prefixes"])
        self.assertIn("35",original["broadcast_clues"]["extension_ids"])
        self.assertTrue(any(r["source_kind"]=="saved_summary" for r in doc["evidence"]))
        self.assertEqual(checksum,hashlib.sha256(self.raw.read_bytes()).digest())
        pc=self.home/"analysis.json"
        self.tool("bash",self.bins/"monpcap","--bssid",ADDR,"--json-out",pc,self.raw)
        ap=json.loads(pc.read_bytes())["captures"][0]["access_points"][0]
        self.assertEqual((ap["frames"],ap["product_evidence"]["model_name"][0]["samples"]),(101,1))
        rawid=hashlib.sha256(("beacons\0"+self.folder.name).encode()).hexdigest()[:32]
        for mode,want in (("metadata",False),("originals",True)):
            rec=json.loads(self.tool(sys.executable,self.bins/"dd-pocket-results","bundle",rawid,mode).stdout)
            with zipfile.ZipFile(reports/rec["file"]) as z:
                names=[n for n in z.namelist() if n.endswith(".beacons.pcap")]
                self.assertEqual(bool(names),want)
                if want: self.assertEqual(hashlib.sha256(z.read(names[0])).digest(),checksum)
                for line in z.read("SHA256SUMS").decode().splitlines():
                    digest,name=line.split("  ",1)
                    self.assertEqual(hashlib.sha256(z.read(name)).hexdigest(),digest)
        self.assertRaises(ValueError,bssid_history,[self.folder],"ff:ff:ff:ff:ff:ff")

    def test_external_pcap_and_targeted_hold_do_not_double_count(self):
        self.raw.write_bytes(HEADER+record(frame()))
        (self.folder/"wifi-hold.json").write_text(json.dumps(dict(selected_bssid=ADDR,listening_frequency_mhz=2412,
            observations=[dict(role="advertising_wifi",transmitter=ADDR,samples=3,frame_categories=dict(beacon=1,probe_response=2))])))
        external=self.home/"archived.pcap"
        packets=[frame(kind=0x50),frame(kind=0x08),frame(addr=bytes.fromhex("020000000002"))]
        external.write_bytes(HEADER+b"".join(record(p) for p in packets))
        evidence=bssid_history([self.folder],ADDR,[(external,"fieldcaptures/test.pcap")])["evidence"]
        self.assertEqual([(r["source_kind"],r["samples"]) for r in evidence],
                         [("raw_beacons",1),("hold_probe_responses",2),("archived_pcap",1)])
        self.assertEqual(evidence[-1]["frame_categories"],{"probe_response":1})

    def test_malformed_header_and_partial_signals(self):
        p=frame()
        self.raw.write_bytes(HEADER+record(p)+b"bad")
        result=subprocess.run(["bash",self.bins/"monreport",self.folder],env=self.env,capture_output=True)
        self.assertNotEqual(result.returncode,0)
        data=json.loads((self.folder/"inventory.json").read_bytes())
        self.assertEqual(data["observations"][0]["samples"],1)
        self.assertTrue(data["coverage"][0]["partial"])
        self.assertNotIn("beacons.pcap",json.dumps(data["observations"][0]["advertisement"]))
        self.assertRaisesRegex(ValueError,"Truncated",list,packets(io.BytesIO(HEADER[:-1])))

if __name__ == "__main__":
    unittest.main()
