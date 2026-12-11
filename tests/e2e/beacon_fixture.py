"""Synthetic public Wi-Fi beacons with no operational identifiers."""
import struct
import sys

AP = bytes.fromhex("020000000001")
ADDR = AP.hex(":")
HEADER = struct.pack("<IHHIIII", 0xa1b2c3d4, 2, 4, 0, 0, 65535, 127)

def ie(tag, data):
    return bytes([tag,len(data)]) + data

def attr(tag, data):
    return struct.pack(">HH",tag,len(data)) + data

def frame(freq=2412, addr=AP, name=b"Fixture", model=b"Bench One", flags=0, extra=b"",
          kind=0x80, signal=-47, wps=True):
    rt = struct.pack("<BBHIBxHHbb",0,0,16,0x6a,flags,freq,0,signal,-96)
    header = bytes([kind,0,0,0]) + b"\xff"*6 + addr + addr + bytes(2)
    fixed = struct.pack("<QHH",0,100,17)
    ss = ie(0,name)
    rsn = bytes.fromhex("0100000fac040100000fac040100000fac080000")
    ies = ss + ie(3,b"\x06") + ie(1,b"\x82\x84\xff") + ie(7,b"US "+bytes(3))
    ies += ie(45,bytes(26)) + ie(191,bytes(12)) + ie(255,b"\x23"+bytes(21)) + ie(48,rsn)
    if wps:
        claims = attr(0x1021,b"Bench Works")+attr(0x1023,model)+attr(0x1024,b"S-1")
        claims += attr(0x1054,bytes.fromhex("00040050f2040004"))+attr(0x1042,b"EXCLUDED-SERIAL")
        ies += ie(221,bytes.fromhex("0050f204")+claims) + ie(221,bytes.fromhex("506f9a09"))
    return rt + header + fixed + ies + extra

def record(packet, sec=1700000000, sub=123456, orig=None):
    return struct.pack("<IIII",sec,sub,len(packet),len(packet) if orig is None else orig) + packet

if __name__ == "__main__":
    sys.stdout.buffer.write(HEADER + record(frame(int(sys.argv[1]))))
