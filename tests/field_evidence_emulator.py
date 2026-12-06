"""Exercise the operator snapshot and site history on an Android 13 test emulator."""
import json
import re
import secrets
import time

from asset_registry_emulator import wait_for
from live_radar_emulator import enable_live_ui, launch, pkg, shell, sql

def main():
    assert shell("getprop", "ro.kernel.qemu") == "1" and shell("getprop", "ro.build.version.sdk") == "33"
    assert int(re.search(r"versionCode=(\d+)", shell("dumpsys", "package", pkg))[1]) >= 19
    assert sql("SELECT count(*) FROM field_run WHERE state='collecting'") == "0"
    shell("am", "force-stop", pkg)
    shell("input","keyevent","KEYCODE_WAKEUP")
    shell("wm","dismiss-keyguard")
    launch()
    ui = enable_live_ui()
    assert ui(description="Home tab").wait(timeout=12)

    def click(label):
        obj = ui(textMatches="(?i)" + re.escape(label))
        for attempt in range(10):
            if obj.wait(timeout=0.8):
                obj.click(timeout=2)
                time.sleep(0.25)
                return
            ui.swipe_ext("down" if attempt < 3 else "up", scale=0.6)
            time.sleep(0.6)  # Wait for the scroll animation before tapping the item.
        raise AssertionError("Missing control " + label)

    def quote(v):
        return "'" + str(v).replace("'", "''") + "'"

    sid = secrets.token_hex(16)
    stamp = int(shell("date", "+%s")) * 1000 - 1500
    mesh, ble = "!7f" + sid[:6], "C2:00:5E:00:53:4E"
    def add(source, address, kind, at, rssi, label):
        row = dict(src=source, addr=address, at=at, rssi=rssi, name=label,
                   key=sid + "/" + label, session=sid, samples=1, **{"class":kind})
        values = [source,row["key"],source+"|"+address+"||0",at,json.dumps(row),sid,kind,rssi,address.upper()]
        sql("INSERT INTO observation(src,k,identity,t,row,sid,category,signal,radio_addr) VALUES("
            + ",".join(map(quote,values)) + ")")

    add("LoRa",mesh,"fresh",stamp-3000,-113,"rare-rf")
    add("LoRa",mesh,"historical_import",stamp-2900,-114,"cached-import")
    add("Android Wi-Fi","02:00:5E:00:53:4E","platform_cache",stamp-2700,-44,"platform-cache")
    add("Bluetooth LE",ble,"advertisement",stamp+86400000,-90,"future")
    # Recent BLE saturates the old 1,000-row slice. Use compact SQLite generation on the AVD.
    template = json.dumps(dict(src="Bluetooth LE", addr=ble, at=stamp, rssi=-43, name="Bench BLE",
                               key=sid+"/ble#INDEX#", session=sid, samples=1, **{"class":"advertisement"}))
    sql(f"""WITH RECURSIVE n(i) AS (VALUES(1) UNION ALL SELECT i+1 FROM n WHERE i<1600)
         INSERT INTO observation(src,k,identity,t,row,sid,category,signal,radio_addr)
         SELECT 'Bluetooth LE','{sid}/ble'||i,'Bluetooth LE|{ble}||0',{stamp},
          replace({quote(template)},'#INDEX#',i),
          '{sid}','advertisement',-43,'{ble}' FROM n""")
    last = sql("SELECT coalesce(max(rowid),0) FROM snapshot")
    for attempt in range(3):
        click("Take snapshot")
        if ui(text="Save environmental snapshot?").wait(timeout=4):
            break
        if not ui(description="Home tab").exists:
            raise AssertionError("Snapshot confirmation did not open from Home")
    assert ui(text="Save environmental snapshot?").exists
    click("Save snapshot")
    wait_for(lambda:int(sql("SELECT coalesce(max(rowid),0) FROM snapshot")) > int(last))
    # This database is synthetic. Fetch a single bounded snapshot to verify its detail and bins.
    ident = sql("SELECT id FROM snapshot ORDER BY rowid DESC LIMIT 1")
    where = " FROM snapshot WHERE id=" + quote(ident)
    head = json.loads(sql("SELECT row"+where))
    assert head["schema"] == "dd-pocket-snapshot-v2" and head["clipped"]
    window = f" WHERE t BETWEEN {head['at']-head['window_ms']} AND {head['at']}"
    measured = " AND category IN ('advertisement','platform_update','beacon','classic_response','fresh')"
    assert head["window_totals"]["rows"] == int(sql("SELECT count(*) FROM observation"+window))
    assert head["window_totals"]["measured_rows"] == int(sql("SELECT count(*) FROM observation"+window+measured))
    assert head["measured_identity_count"] == int(sql("SELECT count(DISTINCT identity) FROM observation"+window+measured))
    assert head["measured_identity_count"] == int(sql("SELECT count(*) FROM snapshot_member WHERE snapshot_id="+quote(ident)))
    for src, bins in head["signal_bins"].items():
        assert sum(bins) == int(sql("SELECT count(signal) FROM observation"+window+measured+" AND src="+quote(src)))
    assert len(head["observations"]) <= 1000
    assert any(r["key"] == sid+"/rare-rf" for r in head["observations"])
    assert not head.get("receiver_fix")
    print("Complete snapshot totals, every source histogram and frozen membership reconcile. Rare RF survived 1,600 BLE rows in the bounded detail preview.",flush=True)

    ui(description="Home tab").click(timeout=8)
    click("Baseline Manager")
    click("Create site")
    site = "Field evidence bench " + sid[:7]
    ui(className="android.widget.EditText").set_text(site)
    click("Create")
    wait_for(lambda:bool(sql("SELECT id FROM site_reference WHERE site="+quote(site))))
    ref=sql("SELECT id FROM site_reference WHERE site="+quote(site))
    click("Import saved survey")
    options = ui(resourceId="android:id/select_dialog_listview")
    assert options.wait(timeout=5)
    ui(textContains=sid).click(timeout=5)
    click("Link selected survey to site")
    click("Link survey")
    check="SELECT count(*) FROM site_survey WHERE ref="+ref+" AND sid="+quote(sid)
    wait_for(lambda:sql(check)=="1")
    assert sql("SELECT count(*) FROM site_expectation WHERE ref="+ref)=="0"
    shell("am","force-stop",pkg);launch();ui(description="Home tab").wait(timeout=10)
    click("Baseline Manager");click("Site survey history")
    assert ui(text="Site survey history").wait(timeout=5)
    options.child(index=0).click()
    assert ui(text=sid).wait(timeout=4)
    click("Remove link")
    wait_for(lambda:sql(check)=="0")
    assert sql("SELECT count(*) FROM observation WHERE sid="+quote(sid))=="1604"
    assert sql("PRAGMA integrity_check")=="ok"
    print("Site survey link survived cold restart, then detached without changing any original row or site expectation.",flush=True)

if __name__ == "__main__":
    main()
