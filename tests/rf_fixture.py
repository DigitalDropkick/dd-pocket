"""Produce fictional receiver observations for the isolated Android debug emulator."""
import json
import math
from datetime import datetime,timezone
from pathlib import Path
import sys

at=1734008400
sid="ab"*16
antenna="Fixture-whip"
session=dict(id=sid,started=at-360,seconds=900,antenna=antenna,gps=1,state="listening",node="!f0000001",
             firmware="fixture-2.7",heartbeat=at-1,detail="Synthetic USB configuration receipt",ended=None,segments=2,packets=26)
fixes=[dict(lat=0.02+0.00015*i,lon=-0.018+0.00011*i+0.00028*math.sin(i*.27),
            accuracy_m=6+i%3,time=at-3-i*12) for i in range(22)]
packets=[]
for i in range(26):
    when=at-2-9*i
    kind=("mqtt" if i==6 else "local" if i==11 else "historical" if i in (16,18) else "fresh")
    fix=fixes[min(21,round((at-when)/12))]
    packets.append(dict(seq=1000-i,time=when,kind="packet",source=f"!{0xf0000010+i%7:08x}",packet_id=500+i,
            rx_time=when-900 if kind=="historical" else when,rssi=-62-i%8*5,snr=round(3.5-0.35*i,1) if i%5 else None,
            **{"class":kind},transport=5 if kind=="mqtt" else 1,via_mqtt=kind=="mqtt",hop_start=3,hop_limit=2+i%2,
            observer_gps=fix if kind=="fresh" else None))
lora=dict(schema="dd-pocket-lora-field-v1",session=session,packets=packets,fixes=fixes,
          receipts=[dict(state=state,detail=label,time=at-offset) for state,label,offset in (
              ("listening","Synthetic reconnect verified",32),("disconnected","Synthetic cable removal",42),("listening","Synthetic nonce verified",355))],
          history=[session,dict(session,id="cd"*16,antenna="Fixture-window",state="complete",started=at-2100,ended=at-1800,seconds=300,segments=1,packets=12)])
channels={}
for i,freq in enumerate((2412,2437,2462,5180,5200,5240)):
    obs=[]
    for n in range(3 if i!=4 else 0):
        r=-49-i*6-n*4
        obs.append(dict(bssid=f"02:00:00:00:{i:02x}:{n:02x}",ssid=f"Fixture AP {i*3+n+1:02}",frequency_mhz=freq,
            samples=8+n,rssi_min=r-3,rssi_avg=r,rssi_max=r+4))
    channels[str(freq)]=dict(frequency_mhz=freq,status="observed" if obs else "no_verified_beacons",
        valid_beacons=sum(o["samples"] for o in obs),time=at-3-i*13,observations=obs,total_rows=len(obs))
native=dict(schema="dd-pocket-wifi-field-v1",survey="20241212-120000-fixture",site="fixture-field",channels=channels)
site=dict(schema="dd-pocket-site-review-v1",site="fixture-field",status="reviewed",references=["fixture-reference"],
          comparison=dict(name="fixture-reference",site="fixture-field",rf_reference=dict(through="20241210-100000",complete=True,frequencies=[2412,2437],
              pairs=[["02:00:00:00:00:00",2412]])), equipment=[dict(bssid="02:00:00:00:00:00",name="Fixture access point")])
android=[]
for i in range(27):
    src="Bluetooth LE" if i%3 else "Android Wi-Fi";t=(at-1-i*8)*1000
    addr=f"02:00:01:00:00:{i%12:02x}"
    e=dict(src=src,key=f"fixture-{i}",addr=addr,name=("Fixture beacon" if i%3 else "Fixture managed AP")+f" {i%12:02}",at=t,
           rssi=-55-i%10*5,samples=1,session="fixture-android")
    e["class"]="advertisement" if i%3 else "platform_cache" if i==18 else "platform_update"
    if src=="Android Wi-Fi":e["mhz"]=2412
    if i==2:e["bonded"]=True
    android.append(e)
fixture=dict(schema="dd-pocket-synthetic-v1",at=at*1000,files={"lora-field.json":lora,"rf-wifi.json":native,"site-review.json":site},
             android=android)
if __name__=="__main__":
    Path(sys.argv[1]).write_text(json.dumps(fixture,separators=(",",":")))
