"""Exercise the producer with synthetic tcpdump output while its input still grows."""
import json
import sys
import tempfile
import unittest
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/"scripts"))
from dd_beacon import BeaconStream


class GrowingCapture(unittest.TestCase):
    def setUp(self):
        root=tempfile.TemporaryDirectory()
        self.addCleanup(root.cleanup)
        self.root=Path(root.name)
        self.survey=self.root/"20260101-120000-STAGE1"; self.survey.mkdir()
        self.log=self.survey/"2412.log"
        self.sid="c"*32
        self.stream=BeaconStream(self.root,self.sid,"quick",2)
        self.addCleanup(self.stream.file.close)
        self.line=b"1800000000.012345 2412 MHz -63dBm signal -95dBm noise BSSID:02:00:5e:00:53:01 Beacon (Bench) ESS\n"
    def status(self):
        return json.loads((self.root/"beacon-stream.json").read_text())
    def rows(self):
        return [json.loads(x) for x in Path(self.stream.file.name).read_text().splitlines()]
    def test_partial_line_retry_and_completion(self):
        self.log.write_bytes(self.line+self.line[:12])
        self.stream.poll(self.survey,False); self.stream.publish()
        self.assertEqual(self.status()["state"],"listening")
        self.assertEqual(self.status()["seq"],1)
        with self.log.open("ab") as out:out.write(self.line[12:])
        self.stream.poll(self.survey);self.stream.poll(self.survey);self.stream.publish()
        rows=self.rows()
        self.assertEqual([r["seq"] for r in rows],[1,2])
        self.assertEqual(rows[1]["log_offset"],len(self.line))
        self.assertEqual(rows[0]["at"],1800000000012)
        self.assertEqual(rows[0]["noise_dbm"],-95)
        self.assertEqual(self.status()["committed_bytes"],Path(self.stream.file.name).stat().st_size)
        self.stream.finish("complete")
        self.assertEqual(json.loads((self.root/("beacons-"+self.sid+".index.json")).read_text()),self.status())
    def test_rejected_wrong_frequency_and_drops(self):
        self.log.write_bytes(self.line.replace(b"2412",b"5200")+self.line.replace(b"Beacon",b"bad-fcs Beacon")+b"3 packets dropped by kernel\n")
        self.stream.poll(self.survey,True)
        h=self.status()
        self.assertEqual((h["frames"],h["seq"],h["rejected"],h["other_frequency"],h["drops_by_mhz"]),(2,0,1,1,{"2412":3}))
        self.assertEqual(self.rows(),[])

    def test_custom_coverage_requires_a_completed_dwell(self):
        self.stream.status["profile"] = "custom-" + "-".join(["180"] * 12)
        self.log.write_bytes(self.line)
        (self.survey/"coverage.csv").write_text("frequency_mhz,status\n2412,attempted\n5200,attempted\n")
        timing = self.survey / "2412.dwell.json"
        timing.write_text(json.dumps(dict(frequency_mhz=2412, state="listening")))
        self.stream.poll(self.survey, True)
        self.assertEqual((self.status()["completed_channels"],self.status()["beacons"]),(0,1))
        timing.write_text(json.dumps(dict(frequency_mhz=2412, state="complete", listening_ms=180100)))
        (self.survey/"5200.dwell.json").write_text(json.dumps(dict(frequency_mhz=5200, state="cancelled", listening_ms=3000)))
        self.stream.poll(self.survey, True)
        self.assertEqual((self.status()["completed_channels"],self.status()["attempted_channels"]),(1,2))
    def test_undated_beacon_cannot_get_ingestion_time_as_a_measurement(self):
        self.log.write_bytes(self.line.split(b" ",1)[1])
        self.stream.poll(self.survey,True)
        self.assertEqual((self.status()["beacons"],self.status()["undated"],self.rows()),(1,1,[]))

    def test_overlong_partial_line_cannot_become_a_second_beacon(self):
        self.log.write_bytes(b"x"*70000)
        self.stream.poll(self.survey)
        with self.log.open("ab") as out:
            out.write(self.line+self.line)
        self.stream.poll(self.survey,True)
        self.assertEqual((self.status()["seq"],self.status()["rejected"]),(1,1))
        self.assertEqual(self.rows()[0]["log_offset"],70000+len(self.line))

    def test_final_drain_has_no_artificial_line_count_limit(self):
        # Untimestamped tool diagnostics keep this cheaper than allocating 100k exported rows.
        self.log.write_bytes(b"diagnostic\n"*100005+self.line)
        self.stream.poll(self.survey)
        self.assertEqual(self.stream.status["seq"],0)
        self.stream.poll(self.survey,True)
        self.assertEqual(self.rows()[0]["log_offset"],100005*len(b"diagnostic\n"))
        self.stream.interrupt()
        self.assertEqual(self.status()["state"],"interrupted")

    def test_next_owner_preserves_the_last_committed_prefix_after_a_crash(self):
        self.log.write_bytes(self.line)
        self.stream.poll(self.survey, True)
        self.stream.file.close()
        next_stream=BeaconStream(self.root,"d"*32,"quick",2)
        self.addCleanup(next_stream.file.close)
        previous=json.loads((self.root/("beacons-"+self.sid+".index.json")).read_text())
        self.assertEqual((previous["state"],previous["seq"]),("interrupted",1))
        self.assertEqual(previous["committed_bytes"],Path(self.stream.file.name).stat().st_size)


if __name__=="__main__": unittest.main()
