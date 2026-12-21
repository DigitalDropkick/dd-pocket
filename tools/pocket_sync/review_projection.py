"""V1 owner-approved camera and calibration facts. No private form text or implicit links."""
import json
import math
import re

PREFIX = "inventory-share/v1/"
COMMON = set("id profile asset_id topic event sequence started ended share".split())
CAMERA = {
    "register": ("model", "source"),
    "setup_start": (), "network_joined": (), "setup_end": (),
    "link": ("address", "protocol", "role", "source"),
    "snapshot": ("address", "link", "digest", "measured", "state", "band"),
    "withdraw": ("target",),
}
RANGE = {
    "register": ("source", "revision", "receiver", "address", "mode", "band", "path"),
    "begin": ("index", "metres"),
    "stop": ("index", "metres", "begin", "duration_s", "n", "occupied", "gap_ms", "q1", "median", "q3", "clean"),
    "withdraw": ("target",),
}
MARKS = (1,2,4,8,8,4,2,1,3,6,3,6)
BANDS = ("2.4 GHz", "5 GHz", "6 GHz")
ROLES = {"wifi": "network_client", "wired": "network_client", "setup_ap": "wifi", "setup_ble": "ble"}
MODES = {"Bluetooth LE": ("balanced", "low_power"), "Android Wi-Fi": ("managed",), "Native Wi-Fi": ("native",)}


def require(condition):
    if not condition:
        raise ValueError("Invalid approved equipment review")


def plain(value, limit):
    return isinstance(value, str) and 0 < len(value) <= limit and value.isprintable()


def validate(inst, entry):
    require(isinstance(entry, dict) and isinstance(entry.get("row"), str))
    x = json.loads(entry["row"])
    require(isinstance(x, dict) and x.keys() >= COMMON and x["share"] is True)
    topic, event = x["topic"], x["event"]
    require(topic in ("range", "camera") and isinstance(event, str))
    fields = (CAMERA if topic == "camera" else RANGE).get(event)
    require(fields is not None)
    needed = COMMON.union(fields)
    extra = {"rssi_dbm"} if event == "snapshot" else {"also"} if event == "withdraw" and topic == "range" else set()
    require(needed <= x.keys() <= needed.union(extra))
    for key in ("id","profile","link","target","also","begin"):
        if key in x:
            require(plain(x[key],36) and re.fullmatch(r"[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}",x[key]))
    require(entry["name"] == PREFIX + x["id"] and plain(x["asset_id"],128))
    for key in ("started","ended","sequence","measured","index","metres","duration_s","n","occupied","gap_ms","rssi_dbm"):
        if key in x:
            require(type(x[key]) is int and abs(x[key]) < 2**53)
    require(0 < x["started"] <= x["ended"] and x["sequence"] > 0)
    require(event == "stop" or x["started"] == x["ended"])
    require((event == "register") == (x["sequence"] == 1) == (x["id"] == x["profile"]))
    if "address" in x:
        require(plain(x["address"],17) and re.fullmatch(r"(?:[A-F0-9]{2}:){5}[A-F0-9]{2}",x["address"]))
        require(x["address"] not in ("00:00:00:00:00:00","FF:FF:FF:FF:FF:FF"))
    if topic == "camera":
        if "source" in x:
            require(x["source"] in ("Manufacturer app","Equipment label","Authorized NVR inventory"))
        if event == "register":
            require(plain(x["model"],100))
        elif event == "link":
            require(isinstance(x["role"],str) and x["role"] in ROLES and x["protocol"] == ROLES[x["role"]])
            require(x["protocol"] == "ble" or not int(x["address"][:2],16) & 1)
        elif event == "snapshot":
            require(plain(x["digest"],64) and re.fullmatch("[0-9a-f]{64}", x["digest"]))
            require(0 < x["measured"] <= x["started"] and x["band"] in BANDS + ("",))
            require(x["state"] in ("associated","wired","dhcp","offline","unknown"))
            if "rssi_dbm" in x:
                require(x["state"] == "associated" and -127 <= x["rssi_dbm"] < 0)
    elif event == "register":
        require(x["receiver"] == inst and x["revision"] == "range/1")
        require(x["path"] in ("Line of sight","Wall obstructed") and x["band"] in BANDS)
        require(isinstance(x["source"],str) and x["mode"] in MODES.get(x["source"],()))
        require(x["source"] != "Bluetooth LE" or x["band"] == BANDS[0])
    elif event in ("begin","stop"):
        require(0 <= x["index"] < len(MARKS) and x["metres"] == MARKS[x["index"]])
        if event == "stop":
            duration = x["duration_s"]
            require(x["clean"] is True and (45 <= duration <= 60 or duration == 480))
            require(x["ended"] - x["started"] == duration*1000 and 6 <= x["occupied"] <= x["n"] <= 4096)
            require(x["occupied"] <= duration+1 and 0 <= x["gap_ms"] <= (90000 if duration == 480 else 20000))
            for key in ("q1","median","q3"):
                require(type(x[key]) in (int,float) and -127 <= x[key] < 0 and math.isfinite(x[key]))
            require(x["q1"] <= x["median"] <= x["q3"] and x["q3"] - x["q1"] <= 8)
    return x
