import json
from pathlib import Path
import struct
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "scripts"))
from dd_wifi_hold import Hold, validate
from unittest.mock import patch
from subprocess import CompletedProcess
from dd_linkcheck import verify
from dd_wifi_frames import authentication_suites

AP = bytes.fromhex("020000000001")
STA = bytes.fromhex("020000000002")
BROADCAST = bytes.fromhex("ffffffffffff")
BSSID = AP.hex(":")
FREQ = 5765


def frame(fc, a1, a2, a3, strength=None, body=b"", freq=FREQ):
    bits = 8 if strength is None else 40
    rt = struct.pack("<BBHIHH", 0, 0, 12 if strength is None else 13, bits, freq, 0)
    if strength is not None:
        rt += struct.pack("b", strength)
    return rt + struct.pack("<HH6s6s6sH", fc, 0, a1, a2, a3, 0) + body


class ChannelHoldTest(unittest.TestCase):
    def test_roles_and_privacy(self):
        h = Hold(BSSID, FREQ)
        def hear(p, t=1):
            h.observe(t, len(p), p)
        # No receiver, decrypted data, directed-probe SSID or payload is serialized.
        hear(frame(0x0208, STA, AP, AP, -30, b"PRIVATE-DOWNLINK"))
        self.assertFalse(h.snapshot()["observations"])
        for n, level in enumerate([-70, -41, None, -50, -60]):
            hear(frame(0x0108, AP, STA, AP, level, b"PRIVATE-UPLINK"), n+2)
        hear(frame(0x40, BROADCAST, STA, BROADCAST, -37, b"PRIVATE-SEARCH"))
        hear(frame(0x0308, AP, STA, AP, -30))
        hear(frame(0x0108, AP, STA, AP, -30, freq=2412))
        b = b"\0"*8 + struct.pack("<HH",100,0x11) + b"\0\x06Tapo_X\x03\x01\x95\x30\x02\x01\x00\xdd\x04\x50\x6f\x9a\x09\xdd\x04\x00\x50\xf2\x04"
        hear(frame(0x80,BROADCAST,AP,AP,-81,b))
        r = h.snapshot()
        self.assertEqual(r["counts"],dict(frames_read=10,accepted=7,ineligible=3))
        ads, = [x for x in r["observations"] if x["role"]=="advertising_wifi"]
        clients = [x for x in r["observations"] if x["role"]=="client_heard"]
        up, = [x for x in clients if x["bssid"]]
        self.assertEqual((up["samples"],up["median_rssi_dbm"],up["rssi_samples"],up["first_heard_ms"],up["last_heard_ms"]), (5,-55,4,2000,6000))
        self.assertEqual((ads["median_rssi_dbm"],ads["advertisement"]["advertised_primary_channel"]), (-81,149))
        self.assertEqual(len(ads["advertisement"]["clues"]),3)
        self.assertEqual(ads["advertisement"]["security"],"RSN element")
        self.assertEqual(r["listening_frequency_mhz"],5765)
        self.assertEqual(next(x for x in clients if not x["bssid"])["frame_categories"], {"probe_request_search_only":1})
        self.assertNotIn("PRIVATE",json.dumps(r))
    def test_permission_denial_checks_only_own_wlan_gateway(self):
        failed=CompletedProcess([],1,b"",b"SO_BINDTODEVICE: Operation not permitted")
        routes=CompletedProcess([],0,b"default via 192.0.2.1 dev wlan0 table 7\n",b"")
        ok=CompletedProcess([],0,b"",b"")
        with patch.dict("os.environ",{"DD_WIFI_ROOT_GATEWAY":"1"}):
            with patch("dd_linkcheck.subprocess.run",side_effect=[failed,routes,ok]) as call:
                self.assertEqual(verify("1","192.0.2.1","")["gateway_method"],"root_bound_wlan0")
                self.assertEqual(call.call_args.args[0],["su","-c","/system/bin/ping -I wlan0 -c 1 -W 2 192.0.2.1"])
            with patch("dd_linkcheck.subprocess.run",side_effect=[failed,routes]) as call:
                self.assertEqual(verify("1","192.0.2.99","")["gateway"],"bind_unavailable")
                self.assertEqual(call.call_count,2)
        with patch.dict("os.environ",{"DD_WIFI_ROOT_GATEWAY":"0"}), patch("dd_linkcheck.subprocess.run",return_value=failed) as call:
            self.assertEqual(verify("1","192.0.2.1","")["gateway"],"bind_unavailable")
            self.assertEqual(call.call_count,1)

    def test_advertised_authentication_suites(self):
        oui=bytes.fromhex("000fac")
        v=bytes.fromhex("0100000fac040100000fac040200000fac02000fac08")
        self.assertEqual(authentication_suites(v,oui),["Personal (PSK)","SAE"])
        self.assertEqual(authentication_suites(v[:-1],oui),[])
        self.assertEqual(authentication_suites(v[:12],oui),[])
        self.assertEqual(authentication_suites(v[:-1]+bytes([99]),oui)[1],"Unknown suite 00:0f:ac:63")

    def test_missing_radiotap_frequency(self):
        h=Hold(BSSID,FREQ)
        data=frame(0x0108,AP,STA,AP)
        raw=struct.pack("<BBHI",0,0,8,0)+data[12:]
        h.observe(2,len(raw),raw)
        self.assertEqual(h.snapshot()["observations"],[])
        self.assertEqual(h.counts["ineligible"],1)

    def test_partial_hidden_and_no_rssi(self):
        h=Hold(BSSID,FREQ)
        p=frame(0x80,BROADCAST,AP,AP,body=bytes(12)+b"\x00\x00\x03\x01\x99")
        h.observe(3,len(p)+99,p)
        r=h.snapshot()["observations"][0]
        self.assertIsNone(r["median_rssi_dbm"])
        self.assertEqual((r["advertisement"]["ssid_state"],r["advertisement"]["security"]),("hidden","Unknown"))
        h.observe(4,len(p),p)
        self.assertEqual(h.snapshot()["observations"][0]["advertisement"]["security"],"Open advertised")
        self.assertFalse(validate("ff:ff:ff:ff:ff:ff",FREQ,15))
        self.assertFalse(validate(BSSID,5600,120))
        self.assertFalse(validate(BSSID,FREQ,999))
        self.assertTrue(validate(BSSID,FREQ,15))
        for seconds in (180,240):
            self.assertTrue(validate(BSSID,FREQ,seconds))
        for seconds in (179,241,300):
            self.assertFalse(validate(BSSID,FREQ,seconds))

if __name__=="__main__":
    unittest.main()
