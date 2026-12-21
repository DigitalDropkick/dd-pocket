"""Open a synthetic unsealed mesh journal, then exercise framework Wi-Fi on an Android 13 AVD."""
import argparse
import json
from pathlib import Path
import secrets
import time
import xml.etree.ElementTree as ET

from asset_registry_emulator import wait_for
from live_radar_emulator import adb, enable_live_ui, launch, pkg, shell, sql, tap


def quoted(value):
    return "'" + str(value).replace("'", "''") + "'"


def run(apk, pictures):
    assert shell("getprop", "ro.kernel.qemu") == "1"
    assert shell("getprop", "ro.build.version.sdk") == "33"
    assert sql("SELECT count(*) FROM receiver_run WHERE ended IS NULL") == "0"
    assert sql("SELECT count(*) FROM field_run WHERE ended IS NULL") == "0"
    assert "Success" in adb("install", "-r", str(apk.resolve()))
    import re
    assert int(re.search(r"versionCode=(\d+)", shell("dumpsys", "package", pkg))[1]) >= 20
    for perm in ("CAMERA", "ACCESS_COARSE_LOCATION", "ACCESS_FINE_LOCATION", "POST_NOTIFICATIONS"):
        shell("pm","grant",pkg,"android.permission."+perm)
    shell("input", "keyevent", "KEYCODE_WAKEUP")
    shell("wm", "dismiss-keyguard")
    shell("am","force-stop",pkg)
    launch()
    ui = enable_live_ui()
    def click(label):
        for attempt in range(14):
            for n in ET.fromstring(ui.dump_hierarchy()).iter("node"):
                if n.get("text","").casefold()!=label.casefold(): continue
                x,y,r,b=map(int,re.findall(r"\d+",n.get("bounds","")))
                if r>x and b>y:
                    ui.click((x+r)//2,(y+b)//2)
                    return
            ui.swipe_ext("down" if attempt < 3 else "up",scale=.65)
            time.sleep(.2)
        raise AssertionError("Missing control " + label)

    def expect_graph(total, samples, reading, chart=""):
        # An accessibility snapshot can see the meter before the graph refresh.
        # Require the counter, text and plot to agree in one frame on the open run.
        end = time.monotonic() + 18
        while time.monotonic() < end:
            tree = ET.fromstring(ui.dump_hierarchy())
            labels = [node.get("text", "") for node in tree.iter("node")]
            plots = [node.get("content-desc", "") for node in tree.iter("node")]
            if (any(f"{total} packet deliveries" in t for t in labels)
                    and any(reading in t for t in labels)
                    and any(f"{chart}{samples} plotted samples" in t for t in plots)):
                return
            time.sleep(.3)
        raise AssertionError(f"Expected {total} deliveries with {samples} plotted samples")

    def open_workspace():
        # Home reflows when its first recorder receipt arrives. Confirm the destination
        # before interacting, and retry only if Home is still in the foreground.
        for attempt in range(3):
            click("Mesh workspace")
            if ui(text="Active sweep").wait(timeout=4):
                return
            if not ui(description="Home tab").exists:
                break
        raise AssertionError("Mesh workspace did not open from Home")

    def shot(name):
        if pictures:
            pictures.mkdir(parents=True, exist_ok=True)
            ui.screenshot(str(pictures / (name + ".png")))

    sid = secrets.token_hex(16)
    address = "!7f000016"
    def now(): return int(shell("date", "+%s"))
    body = {"id":sid,"native":True,"radio":True,"started":now()-5,
            "seconds":600,"gps":0,"antenna":"Bench fixture","ended":None,
            "node":"!7f000099","state":"listening","packets":0,"heartbeat":now(),
            "detail":"Synthetic journal fixture"}
    def heartbeat():
        body["heartbeat"] = now()
        sql("UPDATE receiver_run SET body="+quoted(json.dumps(body))+" WHERE id="+quoted(sid))
    def packet(kind, rssi, path="unknown", gap=0, via=False):
        stamp = now()
        raw = {"source":address,"receiver_node":body["node"],"time":stamp+.02,
               "rx_time":stamp-gap, "class":kind, "rssi":rssi, "snr":-5.25,
               "path":path,"via_mqtt":via, "transport":1,"arrival_phase":"listening"}
        sql("INSERT INTO session_event(sid,kind,t,row) VALUES("+
            ",".join(map(quoted,(sid,"packet",stamp*1000,json.dumps(raw))))+")")
    sql("INSERT INTO receiver_run(id,started,body) VALUES("+
        ",".join(map(quoted,(sid,body["started"]*1000,json.dumps(body))))+")")
    try:
        open_workspace()
        assert ui(textContains="0 packet deliveries").wait(timeout=14)
        packet("local",-61)
        packet("historical",-65,gap=600)
        packet("mqtt",-59,via=True)
        expect_graph(3, 0, "Waiting for a measured incoming RF packet")
        heartbeat()
        packet("fresh",-115,"relayed")
        expect_graph(4, 1, "-115 dBm · -5.25 dB SNR")
        assert ui(textContains="1 historical").exists
        shot("sweep-bench")
        click("Camera overlay")
        assert ui(textContains="LoRa · receiver trail").wait(timeout=12)
        click("Graph SNR")
        assert ui(textContains="SNR (dB)").wait(timeout=5)
        heartbeat()
        packet("fresh",-91,"no_hop_decrement")
        expect_graph(5, 2, "-91 dBm", "Received link SNR, dB · ")
        assert sql("SELECT count(*) FROM session_event WHERE kind='packet' AND sid="+quoted(sid)) == "5"
        assert sql("SELECT ended IS NULL FROM receiver_run WHERE id="+quoted(sid)) == "1"
        print("Open synthetic USB session: 5 deliveries, 2 measured points. The camera graph updated with a second packet before closure.",flush=True)
        shell("input","keyevent","KEYCODE_BACK")
        shell("input","keyevent","KEYCODE_BACK")
    finally:
        only = quoted(sid)
        # Only the unique synthetic journal created by this test is removed.
        sql("DELETE FROM session_event WHERE sid="+only+"; DELETE FROM receiver_run WHERE id="+only)
    shell("am","force-stop",pkg)
    launch()
    open_workspace()
    click("Start LoRa survey")
    click("Start survey")
    assert ui(textContains="Android sees no external USB device").wait(timeout=8)
    assert ui(textContains="Waiting for a USB receiver").wait(timeout=8)
    assert sql("SELECT count(*) FROM receiver_run WHERE ended IS NULL") == "0"
    click("Cancel USB request")
    assert ui(text="USB request canceled.").wait(timeout=6)
    print("The mesh workspace opened the receiver controls, waited for real USB and canceled without creating an empty recording.",flush=True)
    shell("am","force-stop",pkg)
    launch()
    assert ui(description="Inventory tab").wait(timeout=12)
    inventory = ui(text="Nearby Wi-Fi access points")
    for _ in range(3):
        tap("Inventory tab")
        if inventory.wait(timeout=4):
            break
    assert inventory.exists, "Tapping Inventory did not open the Wi-Fi inventory"
    row = ui(textMatches=r"(?is)Measured · 02:15:b2:00:00:01.*")
    # Android's reference AVD exposes AndroidWifi through framework scan broadcasts.
    wait_for(lambda:row.exists, 85)
    text = row.get_text()
    assert "MHz" in text and "dBm" in text
    assert ui(textContains="Last successful scan").exists
    row.click()
    assert ui(text="Wi-Fi observation").wait(timeout=5)
    assert ui(textMatches=r"(?is)Measured · 02:15:b2:00:00:01.*").exists
    shell("input","keyevent","KEYCODE_BACK")
    shot("wifi-inventory-avd")
    assert sql("SELECT count(*) FROM observation WHERE sid LIKE 'inventory-%'") == "0"
    print("AVD framework scan: AndroidWifi appeared in Inventory with AP address, RSSI, frequency and scan health; no Termux or saved survey.",flush=True)


if __name__ == "__main__":
    p = argparse.ArgumentParser()
    p.add_argument("apk",type=Path)
    p.add_argument("--screens",type=Path)
    a = p.parse_args()
    termux = "package:com.termux" in shell("pm","list","packages","-e","com.termux").splitlines()
    try:
        if termux:
            assert shell("getprop", "ro.kernel.qemu") == "1"
            shell("pm","disable-user","--user","0","com.termux")
        assert "package:com.termux" not in shell("pm","list","packages","-e","com.termux").splitlines()
        run(a.apk, a.screens)
    finally:
        if termux: shell("pm","enable","com.termux")
