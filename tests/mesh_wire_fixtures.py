"""Generate harmless Java compatibility vectors using the actual Meshtastic SDK."""
from importlib.metadata import version
import json
from pathlib import Path
import sys
from meshtastic.protobuf import mesh_pb2 as mesh

assert version("meshtastic") == "2.7.11"
frames = {}
info = mesh.FromRadio()
info.my_info.my_node_num = 42
frames["info"] = info.SerializeToString().hex()
meta = mesh.FromRadio()
meta.metadata.firmware_version = "synthetic-fw"
frames["metadata"] = meta.SerializeToString().hex()
ack = mesh.FromRadio(config_complete_id=901)
frames["ack"] = ack.SerializeToString().hex()
msg = mesh.FromRadio()
p = msg.packet
setattr(p, "from", 99)
p.id = 44
p.rx_rssi = -83
p.rx_snr = -3.75
p.rx_time = 1001
p.transport_mechanism = 1
p.hop_start = 3
p.hop_limit = 1
frames["packet"] = msg.SerializeToString().hex()
for name in ("want_config_id", "disconnect", "heartbeat"):
    request = mesh.ToRadio()
    if name == "heartbeat":
        request.heartbeat.CopyFrom(mesh.Heartbeat())
    else:
        setattr(request, name, 901 if name == "want_config_id" else True)
    body = request.SerializeToString()
    frames[name] = (b"\x94\xc3" + len(body).to_bytes(2, "big") + body).hex()
path = Path(__file__).resolve().parents[1] / "android/app/src/test/resources/mesh-wire.json"
content = json.dumps(frames, indent=2, sort_keys=True) + "\n"
if "--write" in sys.argv:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content)
else:
    assert path.read_text() == content, "SDK fixtures have drifted"
    print("PASS native Android wire fixtures verified independently by SDK 2.7.11")
