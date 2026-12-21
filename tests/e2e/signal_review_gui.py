"""One actual 60 s mark from a virtual broadcaster on the timed_sweep_gui AVD."""
import json
import time
import uuid

from camera_review_gui import open_registry
from mesh_filter_gui import cast
from sweep_gui import COMP, PKG, SERIAL, await_value, shell, quoted
from live_radar_emulator import sql
from timed_sweep_gui import archive, state
import uiautomator2 as u2


def main():
    assert SERIAL.startswith("emulator-") and PKG.endswith(".debug")
    assert shell("getprop", "ro.kernel.qemu") == "1"
    assert shell("getprop", "ro.build.version.sdk") == "33"
    assert sql("SELECT count(*) FROM field_run WHERE ended IS NULL") == "0"
    settings = state()
    assert settings["continuous"] == "true" and settings["cycle"] == "20"
    assert settings["root"] == settings["classic"] == "false"
    asset = str(uuid.uuid4())
    addr = "C2:00:5E:00:" + ":".join(x.upper() for x in (asset[:2], asset[2:4]))
    name = "Reference " + asset[:4]
    sql(f"INSERT INTO asset VALUES('{asset}','{name}');"
        f"""INSERT INTO asset_identity VALUES('ble','{addr}','{asset}','verified','','{{"note":"Owned fixture"}}')""")
    u = u2.connect(SERIAL)
    shell("am", "force-stop", PKG)  # idle disposable AVD, before the first collection
    u.screen_on()
    u.press("menu")
    shell("am", "start", "-W", "-n", COMP)

    def end():
        shell("am", "start", "-W", "-n", COMP)
        if u(text="Stop and save").wait(timeout=6):
            u(text="Stop and save").click()
            await_value(lambda: sql("SELECT count(*) FROM field_run WHERE ended IS NULL") == "0")

    try:
        shell("dumpsys", "battery", "set", "ac", "1")
        shell("dumpsys", "battery", "set", "temp", "325")
        with cast(addr, "03032818"):
            u(textMatches="(?i)Start collection").click(timeout=7)
            u(textMatches="(?i)Start timed collection").click(timeout=5)
            assert u(text="Stop and save").wait(timeout=12)
            run = state()["id"]
            await_value(lambda: int(sql("SELECT count(*) FROM observation WHERE radio_addr='"
                                        + addr + "' AND row like '%ble_request%'")) > 3)
            ui, find, tap, put = open_registry(None, install=False, restart=False)
            tap("Signal history and calibrated range")
            find(textContains=name).click()
            tap("Follow saved updates")
            find(textMatches='(?i)[0-9]+ s window').click()
            tap("30 seconds")
            find(textContains="Following this saved session")
            tap("New measured calibration")
            put("Site", "Lab")
            put("Fixed orientation and height", "Upright shelf")
            find(textStartsWith="Include stop statistics").click()
            find(textStartsWith="I confirm this receiver").click()
            tap("Create profile")
            find(textMatches="(?i)Mark Outward.*").click()
            tap("Confirm")
            save = find(textMatches="(?i)Save measured stop")
            assert not save.info["enabled"]
            print("Mark active. Early submission disabled.", flush=True)
            await_value(lambda: ui(textMatches="(?i)Save measured stop", enabled=True).exists, 77)
            tap("Save measured stop")
            tap("Confirm")
            if float(sql(f"select min(signal) from observation where radio_addr='{addr}'")) >= 0:
                find(textContains="Signal outside calibration limits")
                tap("OK")
                ui.press("back")
                tap("Discard pending mark")
                tap("Confirm")
                find(textMatches="(?i)Mark Outward.*")
                end()
                await_value(lambda: archive(run))
                print("Virtual positive RSSI rejected, mark withdrawn, original archive verified")
                return
            find(textContains="1 saved position")
            tap("Show placement evidence")
            find(textContains="60 s")
            ui.press("back")
            rows = [json.loads(x) for x in sql(
                "SELECT row FROM receipt WHERE name glob 'inventory-review/v1/*'").splitlines()]
            p = next(x for x in rows if x.get("asset_id") == asset and x["event"] == "register")
            stop = next(x for x in rows if x.get("profile") == p["id"] and x["event"] == "stop")
            assert stop["duration_s"] == 60 and stop["occupied"] >= 6 and stop["clean"]
            print("Verified one measured stop", stop["n"], "samples", stop["occupied"], "seconds")
            end()
            await_value(lambda: archive(run))
            print("Saved archive verified")
    finally:
        try:
            end()
        finally:
            shell("dumpsys", "battery", "reset")


def seeded():
    # A separate session in a disposable database. Never modify scanner rows.
    assert SERIAL.startswith("emulator-") and PKG.endswith(".debug")
    assert shell("getprop", "ro.kernel.qemu") == "1"
    assert shell("getprop", "ro.build.version.sdk") == "33"
    assert sql("SELECT count(*) FROM field_run WHERE ended IS NULL") == "0"
    asset, sid = str(uuid.uuid4()), str(uuid.uuid4())
    addr = "C2:00:5E:02:" + ":".join(x.upper() for x in (asset[:2], asset[2:4]))
    name = "Shelf " + asset[:4]
    now = int(shell("date", "+%s"))*1000
    sql(f"INSERT INTO asset VALUES('{asset}','{name}');"
        f"""INSERT INTO asset_identity VALUES('ble','{addr}','{asset}','verified','','{{"note":"Owned fixture"}}')""")

    def seed(at, n):
        rows = []
        for i in range(n):
            t = at + i*1000
            key = sid + "/" + str(t)
            raw = dict(src="Bluetooth LE", session=sid, key=key, addr=addr, at=t, rssi=-46,
                       ble_request="balanced", **{"class":"advertisement"})
            rows.append(f"('Bluetooth LE','{key}','fixture',{t},{quoted(json.dumps(raw))},"
                        f"'{sid}','advertisement',-46,'{addr}')")
        sql("INSERT INTO observation(src,k,identity,t,row,sid,category,signal,radio_addr) VALUES " + ",".join(rows))

    seed(now - 5000, 6)
    ui, find, tap, put = open_registry(None, install=False)
    tap("Signal history and calibrated range")
    find(textContains=name).click()
    tap("Follow saved updates")
    tap("New measured calibration")
    put("Site", "Lab")
    put("Fixed orientation and height", "Upright shelf")
    find(textStartsWith="Include stop statistics").click()
    find(textStartsWith="I confirm this receiver").click()
    tap("Create profile")
    seed(int(shell("date","+%s"))*1000,1)
    time.sleep(2.4)
    find(textMatches="(?i)Mark Outward.*").click()
    tap("Confirm")
    assert not find(textMatches="(?i)Save measured stop").info["enabled"]
    print("Independent fixture pending", flush=True)
    def receipts():
        return [json.loads(x) for x in sql("SELECT row FROM receipt WHERE name glob 'inventory-review/v1/*' "
                                           f"AND row like '%{asset}%' order by rowid").splitlines()]
    mark = receipts()[-1]
    assert mark["event"] == "begin"
    await_value(lambda: ui(textMatches="(?i)Save measured stop", enabled=True).exists, 77)
    seed(mark["started"] + 500, 60)
    tap("Save measured stop")
    tap("Confirm")
    find(textContains="1 saved position")
    tap("Show placement evidence")
    find(textContains="60 s")
    ui.press("back")
    stop = receipts()[-1]
    assert stop["event"] == "stop" and stop["n"] == stop["occupied"] == stop["duration_s"] == 60
    assert stop["median"] == -46 and stop["clean"]
    print("Verified stop with 60 samples and 60 occupied seconds. No premature distance.")
    tap("Withdraw last position")
    tap("Confirm")
    find(textMatches="(?i)Mark Outward.*")
    withdrawal = receipts()[-1]
    assert withdrawal["target"] == stop["id"] and withdrawal["also"] == mark["id"]


if __name__ == "__main__":
    import sys
    if "--virtual" in sys.argv:
        main()
    else:
        seeded()
