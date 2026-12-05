"""Exercise the RC3 scheduler and the original FD worker with synthetic USB transfers only."""
import ctypes
import json
import os
from pathlib import Path
import runpy
import sys
import tempfile
import threading
import time
from unittest.mock import patch

scripts=Path(__file__).resolve().parents[1]/"scripts"
sys.path.insert(0,str(scripts))
sandbox=tempfile.TemporaryDirectory()
os.environ["HOME"]=sandbox.name
os.environ["PREFIX"]=sandbox.name
import dd_rf_store as store
mod=runpy.run_path(str(scripts/"dd-lora"))
finish=mod["finish_state"]
assert finish({"control":"","state":"listening"},False,False)=="insufficient"
assert finish({"control":"","state":"disconnected"},False,True)=="partial"
assert finish({"control":"","state":"listening"},False,True)=="complete"
sid="ab"*16
db=store.db_open()
assert store.classify(1,2,False,1,-80,101,105,100)=="fresh"
assert store.classify(1,2,False,1,-80,91,105,100)=="historical"
assert store.classify(1,2,True,1,-80,101,105,100)=="mqtt"
assert store.classify(1,1,False,1,-80,101,105,100)=="local"
assert store.classify(1,2,False,1,-80,111,105,100)=="clock_uncertain"
fix=store.gps_fix(dict(provider="gps",latitude=0,longitude=0,accuracy=7,elapsedMs=2000),103)
assert fix["time"]==101 and store.correlate(fix,"fresh",101,105)==fix
assert store.correlate(fix,"historical",101,105) is None and store.correlate(fix,"fresh",139,140) is None
assert store.gps_fix(dict(provider="gps",latitude=999,longitude=0,accuracy=1,elapsedMs=0),100) is None

def wait(test):
    end=time.monotonic()+10
    while not test():
        if time.monotonic()>end:raise AssertionError("Timed out waiting for survey transition")
        time.sleep(.05)
def collect():
    own=store.db_open()
    try:mod["collect"](own,sid,20,"Bench",0,devices=lambda:[],dependencies=False)
    finally:own.close()
t=threading.Thread(target=collect);t.start()
wait(lambda:store.survey(db,sid) is not None and store.survey(db,sid)["state"]=="awaiting_usb")
try:mod["collect"](db,"cd"*16,20,"Bench",0,dependencies=False)
except ValueError:pass
else:raise AssertionError("second owner accepted")
store.control(db,sid,"pause");wait(lambda:store.survey(db,sid)["state"]=="paused")
store.control(db,sid,"resume");wait(lambda:store.survey(db,sid)["state"]=="awaiting_usb")
store.control(db,sid,"stop");t.join(5)
assert not t.is_alive() and store.survey(db,sid)["state"]=="stopped"
assert (store.REPORTS/("lora-"+sid+".jsonl")).exists()
print("PASS exclusive owner, consent, pause/resume/stop, partial export, GPS age and provenance")

if "--sdk" in sys.argv:
    from meshtastic.protobuf import mesh_pb2
    import importlib.metadata
    assert importlib.metadata.version("meshtastic")=="2.7.11"
    key="ef"*16;token="bd"*16;now=time.time()
    with db:db.execute("INSERT INTO surveys(id,started,seconds,antenna,gps,state,token,heartbeat) VALUES(?,?,?,?,?,?,?,?)",(key,now,120,"Bench",0,"handshake",token,now))
    class Func:
        def __init__(self,fn):self.fn=fn
        def __call__(self,*args):return self.fn(*args)
    class Usb:
        def __init__(self,node):
            self.payload=bytearray();self.node=node
            for name in ("set_option","init","wrap_sys_device","claim_interface","release_interface","close","exit","control_transfer","bulk_transfer"):
                setattr(self,"libusb_"+name,Func(getattr(self,name,lambda *a:0)))
        def wrap_sys_device(self,ctx,fd,h):
            assert fd==57;h._obj.value=1;return 0
        def control_transfer(self,dev,rt,request,value,index,buf,size,timeout):
            if rt==128:
                raw=bytearray(18);raw[8:12]=bytes.fromhex("9a232980");ctypes.memmove(buf,bytes(raw),18);return 18
            assert rt==33 and request in (32,34);return size
        def bulk_transfer(self,dev,ep,buf,size,received,timeout):
            if ep==1:
                data=buf.raw[:size]
                if data[:2]==b"\x94\xc3":
                    msg=mesh_pb2.ToRadio.FromString(data[4:])
                    if msg.want_config_id:
                        info=mesh_pb2.FromRadio();info.my_info.my_node_num=self.node
                        meta=mesh_pb2.FromRadio();meta.metadata.firmware_version="fixture-fw"
                        ack=mesh_pb2.FromRadio(config_complete_id=msg.want_config_id)
                        pkt=mesh_pb2.FromRadio();p=pkt.packet;setattr(p,"from",99);p.rx_time=int(time.time());p.rx_rssi=-83;p.transport_mechanism=1;p.id=12
                        local=mesh_pb2.FromRadio();setattr(local.packet,"from",self.node);local.packet.id=102
                        relayed=mesh_pb2.FromRadio();relayed.CopyFrom(pkt);relayed.packet.hop_start=3;relayed.packet.hop_limit=1
                        for r in (local,info,meta,ack,relayed):
                            b=r.SerializeToString();self.payload.extend(b"\x94\xc3"+len(b).to_bytes(2,"big")+b)
                received._obj.value=size;return 0
            assert ep==0x82
            if not self.payload:return -4
            chunk=bytes(self.payload[:13]);del self.payload[:13]
            ctypes.memmove(buf,chunk,len(chunk));received._obj.value=len(chunk);return 0
    for node in (42,42,91):
        with db:db.execute("UPDATE surveys SET heartbeat=?,state='handshake' WHERE id=?",(time.time(),key))
        with patch.dict(os.environ,DDP_LORA_SESSION=key,DDP_LORA_TOKEN=token),patch.object(sys,"argv",["dd-lora-usb","57"]),patch.object(ctypes,"CDLL",return_value=Usb(node)):
            try:runpy.run_path(str(scripts/"dd-lora-usb"))
            except (RuntimeError,SystemExit):pass
    rows=store.rows(db,key,"packet",10)
    fresh=[r for r in rows if r["class"]=="fresh"]
    local=[r for r in rows if r["class"]=="local"]
    assert len(fresh)==2 and all(r["rssi"]==-83 and r["snr"] is None and r["path"]=="relayed" for r in fresh)
    assert len(local)==2 and all(r["arrival_phase"]=="handshake" and r["observer_gps"] is None for r in local)
    h=store.link_totals(db,key)
    assert h["attempts"]==3 and h["counts"]["packet_local"]==2 and h["counts"]["client_heartbeats"]==2
    assert h["counts"]["usb_bytes"]>0 and h["last"]["fresh_rf"]>0
    assert store.gps_reason(fix,"local",101,105,True)=="ineligible_local"
    assert store.gps_reason(fix,"fresh",101,105,True)=="paired"
    print("PASS handshake packets retained only after verified identity, USB counters, local origin and relayed RF")
    assert store.survey(db,key)["state"]=="wrong_radio" and store.survey(db,key)["segments"]==2
    assert store.survey(db,key)["firmware"]=="fixture-fw"
    print("PASS SDK 2.7.11 real Protobuf, fragmented nonce handshake, nullable SNR, detach, same-radio reconnect and identity rejection")
db.close();sandbox.cleanup()
