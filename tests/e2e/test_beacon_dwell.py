"""Exercise the production timing/controller/EOF path with an unprivileged synthetic radio."""
import json
import os
from pathlib import Path
import shlex
import subprocess
import sys
import tempfile
import time
import unittest

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT/'scripts'))
from dd_beacon import decoded_pcap
from dd_beacon_dwell import FREQUENCIES, deadline, parse_plan

SU = """#!/usr/bin/env python3
import os, shlex, sys
args = shlex.split(sys.argv[2])
assert args[4] == '/system/bin/sh'
args[4] = '/bin/sh'
os.execv(args[0], args)
"""
TCP = """#!/usr/bin/env python3
import os, signal, sys, time
assert sys.argv[-1] == 'type mgt subtype beacon'
def stopped(*_):
    print('3 packets dropped by kernel', file=sys.stderr, flush=True)
    sys.exit(0)
signal.signal(signal.SIGINT, stopped)
if os.getenv('STALLED_CAPTURE'):
    signal.signal(signal.SIGINT, signal.SIG_IGN)
    signal.signal(signal.SIGTERM, signal.SIG_IGN)
if os.getenv('FAIL_CAPTURE'):
    sys.exit(1)
print('tcpdump: listening on wlan0, synthetic', file=sys.stderr, flush=True)
sys.path.insert(0,os.environ['BEACON_FIXTURES'])
from beacon_fixture import HEADER, frame, record
sys.stdout.buffer.write(HEADER + record(frame()))
sys.stdout.buffer.flush()
while True: time.sleep(.1)
"""


class BeaconDwellTests(unittest.TestCase):
    def test_explicit_limits(self):
        def profile(times): return "custom-" + "-".join(map(str, times))
        uniform = parse_plan(profile([180]*12))
        self.assertEqual((list(uniform),sum(uniform.values()),deadline(uniform)),(list(FREQUENCIES),2160,2460))
        plan = parse_plan(profile([5,0,190]+[0]*9))
        self.assertEqual(plan,{2412:5,2437:190})
        self.assertEqual(deadline(parse_plan(profile([600]*12))),7500)
        for values in ([0]*12,[901]*12,[3]+[0]*11,[610]*12,[5]*11,['5;true']+[0]*11,['05']+[0]*11):
            with self.subTest(values=values), self.assertRaises(ValueError):
                parse_plan(profile(values))

    def test_measured_dwell_stop_and_failure(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for name, txt in [('su',SU),('tcpdump',TCP)]:
                (root/name).write_text(txt)
                (root/name).chmod(0o755)
            for case in ('complete','cancelled','stalled','capture_failed'):
                with self.subTest(case=case):
                    folder=root/case
                    folder.mkdir()
                    stop=folder/'stop'
                    env=os.environ | {'BEACON_FIXTURES':str(Path(__file__).parent),'PATH':str(root)+':'+os.environ['PATH'],'DD_HOLD_STOP':str(stop)}
                    if case=='capture_failed':env['FAIL_CAPTURE']='1'
                    if case=='stalled':env['STALLED_CAPTURE']='1'
                    cancel=case in ('cancelled','stalled')
                    proc=subprocess.Popen([sys.executable,str(ROOT/'scripts/dd_beacon_dwell.py'),'listen',str(folder),'2412','180' if cancel else '5'],env=env)
                    timing=folder/'2412.dwell.json'
                    if cancel:
                        until=time.monotonic()+4
                        while not timing.exists() and time.monotonic()<until:time.sleep(.025)
                        self.assertTrue(timing.exists())
                        self.assertEqual(json.loads(timing.read_text())['state'],'listening')
                        stop.touch()
                    rc=proc.wait(timeout=12)
                    result=json.loads(timing.read_text())
                    wanted='cancelled' if cancel else case
                    self.assertEqual((result['state'],rc),(wanted,{'complete':0,'cancelled':130,'capture_failed':1}[wanted]))
                    if case=='complete':
                        self.assertGreaterEqual(result['listening_ms'],5000)
                        self.assertLess(result['listening_ms'],6500)
                        log=(folder/'2412.log').read_text()
                        self.assertIn('3 packets dropped by kernel',log)
                        rows=list(decoded_pcap(folder/'2412.beacons.pcap',2412))
                        self.assertEqual(rows[0][1]['advertisement']['wps_product']['model_name'],'Bench One')
                    else:self.assertLess(result['listening_ms'],3500)


if __name__ == '__main__':
    unittest.main()
