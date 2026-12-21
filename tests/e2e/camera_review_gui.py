"""Confirmed synthetic assets on an explicitly selected disposable API 33 emulator."""
import json
import re
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from live_radar_emulator import adb, enable_live_ui, launch, pkg, shell, sql, tree
from asset_registry_emulator import wait_for


def open_registry(apk, *, install=True, restart=True):
    assert shell("getprop", "ro.kernel.qemu") == "1" and shell("getprop", "ro.build.version.sdk") == "33"
    assert pkg.endswith(".debug")
    if install:
        assert "Success" in adb("install", "-r", Path(apk).resolve())
    ui = enable_live_ui()
    if restart:
        shell("am", "force-stop", pkg)
    shell("input", "keyevent", "KEYCODE_WAKEUP")
    shell("wm", "dismiss-keyguard")
    launch()

    def find(**sel):
        if not ui(**sel).wait(timeout=0.9) and ui(scrollable=True).wait(timeout=3):
            ui(scrollable=True).scroll.to(**sel)
        assert ui(**sel).wait(timeout=4), sel
        return ui(**sel)

    def tap(text):
        find(textMatches="(?i)" + re.escape(text)).click(timeout=4)
        time.sleep(.2)

    def put(title, value):
        find(description=title).set_text(value)
        time.sleep(.18)
        if "mInputShown=true" in shell("dumpsys", "input_method"):
            ui.press("back")
            time.sleep(.35)

    assert ui(description="Home tab").wait(timeout=10)
    ui(description="Home tab").click()
    tap("Known equipment")
    return ui, find, tap, put


def run(apk, share=False):
    ui, find, tap, put = open_registry(apk)
    addr="02:05:11:00:AB:10"
    ble="02:05:11:00:AB:11"
    assert sql("select count(*) from asset_identity where addr in ('"+addr+"','"+ble+"')") == "0"
    before = sql("select count(*) from site_expectation")
    reviews = "select count(*) from receipt where name glob 'inventory-local-review/v1/*'"
    synced = "select count(*) from receipt where name glob 'inventory-share/v1/*'"
    before_sync = int(sql(synced))
    prior = int(sql(reviews))
    tap("Add my camera")
    tap("Create a new asset")
    put("Equipment name", "Fixture Camera")
    put("Camera model","Fixture 1")
    put("Site as recorded on AP list","Lab")
    put("Exact SSID or wired network scope","Scope")
    put("Permanent client MAC (optional)",addr)
    tap("Save camera")
    assert ui(textMatches="(?i)Save camera").exists  # approval required
    if share:
        find(textStartsWith="Share with private MeshDeck").click()
    find(textStartsWith="I am authorized.").click()
    tap("Save camera")
    assert ui(textContains="Verified interface").wait(timeout=4)
    evidence = json.loads(sql("select evidence from asset_identity where addr='"+addr+"'"))
    assert evidence["allowed"] is False
    tap("Import or record a dated AP list")
    tap("Record AP client list")
    put("Site","Lab")
    put("Access point","Test AP")
    put("SSID scope (optional)","Scope")
    put("Client rows",addr+",associated,5 GHz,,-55")
    tap("Save snapshot")
    assert ui(textContains="AP client comparison").wait(timeout=6)
    ui, find, tap, put = open_registry(apk,install=False)
    tap("Camera review")
    tap("Attach dated AP evidence")
    find(textContains="AP reported Wi-Fi association").click()
    tap("Attach")
    find(textContains="-55 dBm at this AP")
    tap("Mark setup start")
    tap("Save mark")
    tap("Confirm another interface")
    ui(description="Interface role").click(timeout=3)
    tap("Setup BLE")
    put("Exact interface address",ble)
    find(textStartsWith="I confirm this exact interface").click()
    tap("Confirm link")
    tap("Mark network joined")
    tap("Save mark")
    tap("Mark setup ended")
    tap("Save mark")
    assert sql("select count(*) from asset_identity where addr='"+ble+"'") == "0"
    ui, find, tap, put = open_registry(apk,install=False)
    tap("Camera review")
    find(textContains="Operator mark · setup end")
    find(textContains="Operator setup history")
    assert sql("select count(*) from site_expectation") == before
    for i in range(7):
        tap("Correct last step")
        tap("Withdraw step")
    find(textContains="No matching camera evidence")
    assert sql("select count(*) from asset_identity where addr='"+addr+"'") == "0"
    assert int(sql(reviews)) == prior + (0 if share else 14)
    assert int(sql(synced)) == before_sync + (14 if share else 0)
    if share:
        rows = sql("SELECT hex(row) FROM receipt WHERE name GLOB 'inventory-share/v1/*' "
                   "ORDER BY rowid DESC LIMIT 14").splitlines()
        events = [json.loads(bytes.fromhex(r)) for r in rows]
        assert len({e["profile"] for e in events}) == 1
        assert all(e["topic"] == "camera" and e["share"] for e in events)
        assert all(not set(e).intersection({"site","network","reference","ap"}) for e in events)
        print("PASS owner-only station projection and seven corrections")
    print("Camera registration, exact client, dated AP evidence, BLE setup, marker lifecycle, rebooted activity and explicit corrections passed.")


if __name__ == "__main__":
    try:
        run(sys.argv[1], "--share" in sys.argv[2:])
    except Exception:
        print([n.get("text")[:52] for n in tree() if n.get("text")][:18])
        raise
