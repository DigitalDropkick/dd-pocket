"""Self-reported public product types. Never derive an asset from a network name."""
from pathlib import Path
import struct
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "scripts"))
from dd_wifi_frames import advertisement, association_policy, product_attributes
from dd_beacon import beacon_record
from beacon_fixture import frame, ie


def field(category, subtype, namespace=0x0050F204):
    return struct.pack(">HHHIH", 0x1054, 8, category, namespace, subtype)


class ProductClaim(unittest.TestCase):
    def test_association_notice_never_implies_acceptance(self):
        notice = bytes.fromhex("040102")
        vendor = bytes.fromhex("506f9a16")
        for parts, state in (([], "absent"), ([b""], "unspecified"), ([notice], "disallowed"),
                             ([b"\x04"], "malformed"), ([b"\x04\x01"], "malformed"),
                             ([bytes.fromhex("04020000")],"malformed"), ([b"\x04\x01\x00"], "unknown"),
                             ([notice, notice],"disallowed"), ([notice, b"\x04\x01\x01"], "conflict")):
            self.assertEqual(association_policy(parts, True)["state"],state)
        d = advertisement(bytes(36) + ie(221, vendor+notice), True)
        self.assertEqual(d["association_policy"]["reason"],2)
        self.assertEqual(association_policy([notice],False)["state"],"incomplete")
        self.assertEqual(advertisement(bytes(36) + ie(221, vendor+notice)+b"\x01", True)
                         ["association_policy"]["state"], "incomplete")

    def test_specific_and_generic_camera(self):
        for c, s, label in ((4, 0, "Camera"), (4, 4, "Security camera"), (4, 1, "Digital still camera"),
                            (3, 5, "All-in-one printer"), (7, 1, "Television"), (7, 4, "Monitor")):
            data = field(c, s)
            claim = product_attributes([data[:3], data[3:], data], {})
            self.assertEqual(claim, dict(revision="wps-type/1", state="reported",
                                         category=c, subtype=s, label=label))

    def test_conflicting_incomplete_and_foreign(self):
        camera = field(4, 4)
        for data, state in ((camera + field(7, 1), "conflict"), (camera[:-1], "malformed"),
                            (camera + b"\x00", "malformed"), (field(4, 4, 0), "unknown"),
                            (field(99, 1), "unknown"), (camera[:2] + b"\x00\x00", "malformed"),
                            (b"", "absent")):
            self.assertEqual(product_attributes([data], {}), dict(revision="wps-type/1", state=state))
        self.assertEqual(product_attributes([camera], {}, False)["state"], "incomplete")

    def test_vendor_name_and_signal_do_not_classify(self):
        for extra, state in ((b"", "absent"), (b"\xdd\x20\x00", "incomplete"),
                             (ie(221, bytes.fromhex("0050f2041021000443616d73")), "absent")):
            packet = frame(name=b"Tapo_Setup", extra=extra, wps=False)
            row, why = beacon_record(1700000000, len(packet), packet, 2412)
            self.assertEqual(why, "verified")
            self.assertEqual(row["advertisement"]["wps_type"]["state"], state)


if __name__ == "__main__":
    unittest.main()
