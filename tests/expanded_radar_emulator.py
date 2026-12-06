"""Run with ANDROID_SERIAL set to a disposable API 33 emulator and an RC4.3 debug APK.

All injected journal rows, access point lists, interface records and screenshots are synthetic.
"""
import argparse
import json
import math
from pathlib import Path
import re
import subprocess
import time

from asset_registry_emulator import choose_file, conflict_fixture, wait_for
from live_radar_emulator import adb, enable_live_ui, launch, pkg, serial, shell, sql, tap, tree, values

SITE = "Bench"
ASSET = "Bench workstation"
ASSET_ID = "12345678-0000-4000-8000-000000000043"
NIC = "02:00:00:AB:00:01"
USB = "02:00:00:AB:00:02"
NEW = "02:00:00:AB:00:03"


def screenshot(folder, name):
    if folder:
        folder.mkdir(parents=True, exist_ok=True)
        png = subprocess.check_output(["adb", "-s", serial, "exec-out", "screencap", "-p"])
        (folder / (name + ".png")).write_bytes(png)


def visible(text):
    return any(text in line for line in values())


def expect(text):
    wait_for(lambda: visible(text), 12)


def bounds(description):
    node = next(n for n in tree() if n.get("content-desc", "").startswith(description))
    return tuple(map(int, re.findall(r"\d+", node.get("bounds"))))


def load_doc(control, name, body):
    filename = f"bench-{name}-{time.time_ns()}.json"
    conflict_fixture(filename, body)
    tap(control, scroll=True)
    choose_file(filename)


def client(address, label, medium):
    return {"protocol": "network_client", "address": address, "confidence": "verified",
            "hostname": "bench.local", "evidence": {
                "label": label, "medium": medium, "recorded_ip": "192.0.2.21", "allowed": True,
                "confirmed_at": 1700000000000, "note": "Synthetic equipment plate."
            }}


def network_reports(folder):
    launch()
    tap("Home tab")
    tap("Known equipment", scroll=True)
    members = [client(NIC, "Bench Wi-Fi", "wifi"), client(USB, "Bench USB", "ethernet")]
    local = {"schema": "dd-pocket-personal-registry-v2",
             "assets": [{"id": ASSET_ID, "name": ASSET, "identities": members}]}
    load_doc("Import registry JSON", "interfaces", local)
    tap("Import")
    wait_for(lambda: sql("SELECT count(*) FROM asset_identity WHERE asset_id='" + ASSET_ID +
                         "' AND protocol='network_client'") == "2")
    tap(ASSET, scroll=True)
    tap("Bench USB", prefix=True)
    expect("192.0.2.21")
    expect("Synthetic equipment plate")
    expect("bench.local")
    screenshot(folder, "network-interface")
    tap("Done")
    tap("Network evidence", scroll=True)
    source = {"schema": "dd-pocket-ap-clients-v1", "source_kind": "ap_client_list",
              "site": SITE, "ap": "Bench AP", "ssid": "Bench", "complete": True}
    first = dict(source, observed_at="2025-04-01T09:00:00Z",
                 clients=[{"client_mac": NIC, "state": "associated", "band": "5 GHz"}])
    second = dict(source, observed_at="2025-04-01T09:05:00Z", clients=[
        first["clients"][0], {"client_mac": USB, "state": "wired", "ip": "192.0.2.40"},
        {"client_mac": NEW, "state": "associated"}, {"client_mac": "02:00:00:AB:00:04", "state": "offline"}])
    action = "Import local AP list or Wi-Fi review"
    load_doc(action, "ap-one", first)
    expect("1 current client")
    shell("input", "keyevent", "KEYCODE_BACK")
    load_doc(action, "ap-two", second)
    expect("3 current clients")
    expect("1 without an approved exact match")
    expect("2 newly connected")
    screenshot(folder, "ap-comparison")
    shell("input", "keyevent", "KEYCODE_BACK")
    coverage = {"2412": "observed", "5180": "no_verified_beacons"}
    survey = {"survey_id": 1, "captured_device_local": "2025-04-01T09:00:00",
              "verified": 1, "requested": 2, "valid_beacons": 15,
              "coverage": coverage, "missing_references": {"5 GHz": ["Bench AP"]}}
    unmatched = {"survey_id": 1, "bssid": NEW, "ssid": "Bench relay", "mean_dbm": -67,
                 "peak_dbm": -48, "frequency_mhz": 2412, "samples": 7,
                 "reasons": ["comparable_mean", "comparable_peak"],
                 "home": {"Bench AP": {"mean_dbm": -70, "peak_dbm": -52}}}
    doc = {"schema": "private-home-review-v1", "site": SITE, "wifi": {
        "surveys": [survey, dict(survey, survey_id=2)],
        "flags": [unmatched, dict(unmatched, survey_id=2)]}}
    load_doc(action, "wifi", doc)
    expect("1 repeated across surveys")
    tap("Survey 1", scroll=True)
    expect("5180 MHz")
    screenshot(folder, "wifi-coverage")
    print("PASS local registry and AP imports, interface detail, exact current matches, history and coverage", flush=True)


def key(address, source):
    return f"{source}|{address}||0"


def slot(string):
    value = 0
    for c in string:
        value = (31 * value + ord(c)) & 0xffffffff
    return (value * 0x9e3779b9 & 0xffffffff) % 36000


def sample(address, power, source="Bluetooth LE"):
    global training_tick
    training_tick += 1
    at = training_tick
    kind = {"Bluetooth LE": "advertisement", "Android Wi-Fi": "platform_update", "LoRa": "fresh"}[source]
    row = {"src": source, "key": f"bench/{address}/{at}", "addr": address, "at": at,
           "rssi": power, "class": kind, "samples": 1}
    fields = (source, row["key"], key(address, source), at, json.dumps(row), "bench-radar", kind, power)
    shell("run-as",pkg,"sqlite3","databases/rf-training-v1.db","INSERT INTO observation(src,k,identity,t,row,sid,category,signal) VALUES("
        + ",".join("'" + str(v).replace("'", "''") + "'" for v in fields) + ")")


def radar(folder):
    # Scripted replay belongs to debug training. Field Live only accepts collector callbacks.
    global training_tick
    training_tick = int(shell("date","+%s%3N"))
    fixture = json.dumps({"schema":"dd-pocket-synthetic-v1","at":training_tick+5000,"files":{},"android":[]})
    shell("run-as",pkg,"mkdir","-p","files")
    import shlex
    shell("run-as",pkg,"sh","-c","printf %s "+shlex.quote(fixture)+" > files/rf-fixture.json")
    shell("am", "force-stop", pkg)
    launch()
    tap("Live tab")
    if "Show all sources" in values():
        tap("Show all sources")
    # Two nearly identical layout angles at identical RSSI give a reproducible collision.
    ids = [f"02:00:00:CD:00:{i:02X}" for i in range(100)]
    ordered = sorted(ids, key=lambda a: slot("Bluetooth LE|"+a))
    a, b = min(zip(ordered, ordered[1:]),
               key=lambda pair: slot("Bluetooth LE|"+pair[1]) - slot("Bluetooth LE|"+pair[0]))
    sample(a, -65)
    sample(b, -65)
    for address, source, power in (("02:00:00:BA:00:02", "Android Wi-Fi", -46),
                                   ("02:00:00:BA:00:03", "Android Wi-Fi", -94),
                                   ("!AB001234", "LoRa", -108),
                                   ("!AB001678", "LoRa", -80)):
        sample(address, power, source)
    expect("Rendered 6")
    x, y, right, bottom = bounds("Relative RSSI scope")
    compact = (right - x) * (bottom - y)
    tap("Expand radar", scroll=True)
    expect("6 visible")
    x, y, right, bottom = bounds("Expanded signal strength radar")
    w, h = right - x, bottom - y
    assert w*h > 2*compact, "Expanded Canvas must materially exceed compact area"
    print(f"Canvas at enlarged text: {compact} to {w*h} pixels ({w*h/compact:.1f}x area)", flush=True)
    screenshot(folder, "expanded-radar")
    density = int(re.findall(r"\d+", shell("wm", "density"))[-1])/160
    radius = min(w/2 - 25*density, h/2 - 11*density)
    theta = math.radians(slot("Bluetooth LE|"+a)/100)
    shell("input", "tap", round(x+w/2+math.cos(theta)*radius*25/80),
          round(y+h/2+math.sin(theta)*radius*25/80))
    expect("Signals at this point")
    expect(a)
    expect(b)
    screenshot(folder, "overlap-picker")
    tap(a, prefix=True)
    expect("RSSI history")
    tap("Done")
    tap("Zoom in")
    expect("1.5×")
    tap("Pan"); tap("Left")
    tap("Fit entire radar")
    expect("1.0×")
    tap("Show recent signal strength changes")
    sample(a, -42)
    # A subsequent heartbeat must refresh the same dialog without a collector restart.
    time.sleep(3)
    tap("Signal list")
    expect(a+" · Bluetooth LE · -42 dBm")
    expect("23 dB stronger")
    tap("Close")
    screenshot(folder, "signal-change")
    tap("Zoom in")
    shell("settings", "put", "system", "accelerometer_rotation", "0")
    shell("settings", "put", "system", "user_rotation", "1")
    wait_for(lambda: bounds("Expanded signal strength radar")[2] > 2000)
    expect("1.5×")
    screenshot(folder, "expanded-radar-landscape")
    tap("Back")
    assert any(n.get("content-desc","").startswith("Relative RSSI scope") for n in tree())
    print("PASS collision selection, exact locator, zoom, pan, reset, live RSSI change and rotation", flush=True)


def passive():
    shell("settings","put","system","accelerometer_rotation","0")
    shell("settings","put","system","user_rotation","0")
    shell("run-as",pkg,"rm","-f","files/rf-fixture.json")
    shell("am", "force-stop", pkg)
    launch()
    wait_for(lambda:any(n.get("content-desc")=="Home tab" for n in tree()))
    tap("Home tab")
    tap("Start passive monitoring", scroll=True)
    before = sql("SELECT count(*) FROM observation")
    tap("Expand radar", scroll=True)
    # Ask only the emulator OS for a fresh virtual Wi-Fi measurement. The app is passive.
    shell("cmd", "wifi", "start-scan")
    wait_for(lambda: any(re.search(r"· [1-9][0-9]* visible", line) for line in values()))
    tap("Signal list")
    expect("Android Wi-Fi")
    tap("Close")
    shell("settings", "put", "system", "user_rotation", "1")
    wait_for(lambda: bounds("Expanded signal strength radar")[2] > 2000)
    # Rotation can leave a stale previous-frame hitbox; wait for the compact view.
    for _ in range(3):
        if any(n.get("content-desc","").startswith("Relative RSSI scope") for n in tree()):
            break
        tap("Back"); time.sleep(.5)
    wait_for(lambda: any(n.get("content-desc","").startswith("Relative RSSI scope") for n in tree()))
    tap("Home tab")
    wait_for(lambda:any(n.get("text")=="Known equipment" for n in tree()))
    assert sql("SELECT count(*) FROM observation") == before
    print("PASS emulator OS Wi-Fi callback reached expanded passive view; rotation and exit kept journal unchanged",flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--screens", type=Path)
    parser.add_argument("--only", choices=("inventory", "radar", "passive"))
    args = parser.parse_args()
    assert shell("getprop", "ro.kernel.qemu") == "1" and shell("getprop", "ro.build.version.sdk") == "33"
    assert "Success" in adb("install", "-r", args.apk.resolve())
    for k in ("BLUETOOTH_SCAN", "BLUETOOTH_CONNECT", "ACCESS_COARSE_LOCATION", "ACCESS_FINE_LOCATION"):
        shell("pm", "grant", pkg, "android.permission."+k)
    enable_live_ui()
    for setting, value in (("accelerometer_rotation", "0"),("user_rotation","0")):
        shell("settings", "put", "system", setting, value)
    shell("settings", "put", "system", "font_scale", "1.0")
    if args.only in (None, "inventory"):
        network_reports(args.screens)
    if args.only in (None, "radar"):
        shell("settings", "put", "system", "font_scale", "1.3")
        try:
            radar(args.screens)
        finally:
            shell("settings", "put", "system", "user_rotation", "0")
            shell("settings", "put", "system", "font_scale", "1.0")
    if args.only in (None, "passive"):
        try:
            passive()
        finally:
            shell("settings","put","system","user_rotation","0")
