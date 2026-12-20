"""End-to-end regression for field controls and current site selection on a disposable Android 13 emulator."""
import json
import re
import sys
import time
import uuid
from pathlib import Path
import os
import xml.etree.ElementTree as ET

from asset_registry_emulator import wait_for
from live_radar_emulator import adb, enable_live_ui, launch, pkg, selected_site, shell, sql


def quote(value):
    return "'" + str(value).replace("'", "''") + "'"


def verify(apk):
    assert shell("getprop", "ro.kernel.qemu") == "1" and shell("getprop", "ro.build.version.sdk") == "33"
    assert sql("SELECT count(*) FROM field_run WHERE ended IS NULL") == "0"
    assert sql("SELECT count(*) FROM receiver_run WHERE ended IS NULL") == "0"
    before = int(sql("SELECT count(*) FROM observation"))
    version = sql("PRAGMA user_version")
    assert "Success" in adb("install", "-r", apk)
    for permission in ("BLUETOOTH_SCAN","BLUETOOTH_CONNECT","ACCESS_COARSE_LOCATION","ACCESS_FINE_LOCATION","POST_NOTIFICATIONS"):
        shell("pm", "grant", pkg, "android.permission." + permission)
    shell("input", "keyevent", "KEYCODE_WAKEUP")
    shell("wm", "dismiss-keyguard")
    ui = enable_live_ui()

    def home():
        shell("am", "force-stop", pkg)
        launch()
        wait_for(lambda: ui(description="Home tab").exists)

    def nodes():
        return list(ET.fromstring(ui.dump_hierarchy()).iter("node"))

    def click(label):
        sel={"textMatches":"(?i)^"+re.escape(label)+"$"}
        target=ui(**sel)
        for _ in range(4):
            if target.wait(timeout=1):
                target.click(timeout=5)
                time.sleep(.2)
                return
            scroll=ui(scrollable=True)
            if scroll.wait(timeout=1):
                scroll.scroll.to(**sel)
        raise AssertionError("Cannot reach "+label+" in "+ui.app_current()["activity"])

    def back():
        shell("input", "keyevent", "KEYCODE_BACK")
        time.sleep(.3)

    def now():
        return int(shell("date", "+%s")) * 1000

    def select_site(label, expected_ref):
        click("Select site")
        chooser = {"textMatches": "(?i)^" + re.escape(label) + "(?:$| · .*)"}
        panel = ui(resourceId="android:id/select_dialog_listview")
        assert panel.wait(timeout=8), "Site chooser did not open"
        opt = panel.child(**chooser)
        if not opt.exists:
            panel.scroll.to(**chooser)
        opt.click(timeout=5)
        assert panel.wait_gone(timeout=8), "Site chooser did not close"
        # The activity persists the reference asynchronously. Verify the file
        # the next launch reads, including when restoring the previous selection.
        wait_for(lambda: selected_site() == expected_ref, 8)

    home()
    wait_for(lambda: int(sql("PRAGMA user_version")) >= 12)
    assert int(sql("SELECT count(*) FROM observation")) >= before
    print("In-place schema", version, "→", sql("PRAGMA user_version"), "kept at least", before, "synthetic observation rows.", flush=True)
    old = selected_site()
    oldname = sql("SELECT site FROM site_reference WHERE id=" + str(old)) if old else ""
    token = uuid.uuid4().hex
    # Canonical devices deliberately hide legacy site rows. Exercise the visible chooser
    # against an unused reference in this isolated synthetic database.
    site_row = sql("SELECT id,site FROM site_reference s WHERE origin='canonical' "
                   "AND NOT EXISTS(SELECT 1 FROM site_expectation e WHERE e.ref=s.id) "
                   "ORDER BY (site='home'),site LIMIT 1")
    assert site_row, "Use a disposable AVD with an empty canonical site"
    ref_id, site = site_row.split("|")
    ref = int(ref_id)
    addr_base = "02:00:5E:" + token[:2].upper() + ":" + token[2:4].upper() + ":"
    prior, late, stale, initial = [addr_base + suffix for suffix in ("52","61","63","24")]
    marker = "Bench " + token[:6]

    def screenshot(name):
        output = os.getenv("DD_POCKET_UI_SHOTS")
        if output:
            folder = Path(output)
            folder.mkdir(exist_ok=True, parents=True)
            ui.screenshot(str(folder / (name + ".png")))


    def add(address, key, t, mhz, kind="beacon", src="Native Wi-Fi"):
        row = dict(src=src, addr=address, key=token+"/"+key, at=t, mhz=mhz, session=token,
                   name=marker+" "+key, rssi=-52, samples=1, **{"class":kind})
        fields = [src, row["key"], src+"|"+address+"||"+str(mhz), t, json.dumps(row), token, kind, -52, address]
        sql("INSERT INTO observation(src,k,identity,t,row,sid,category,signal,radio_addr) VALUES("
            + ",".join(map(quote,fields))+")")

    def arrive(label):
        home()
        click(label)
        wait_for(lambda: ui.app_current()["activity"].endswith(".AwarenessActivity"), 12)
        # At large text sizes the common controls fill the first viewport.
        # Check the destination through its own workspace action after scrolling.
        browse=ui(textMatches="(?i)^Browse observations$")
        if not browse.wait(timeout=1):
            ui(scrollable=True).scroll.to(textMatches="(?i)^Browse observations$")
        assert browse.wait(timeout=8), "Environmental overview opened without its observation browser"

    def coverage(expected):
        # Smaller screens can end at the section heading. Bring the following
        # control into view before reading the live text immediately above it.
        panel = ui(textMatches="(?i)Review coverage")
        if not panel.exists:
            ui(scrollable=True).scroll.to(textMatches="(?i)Review coverage")
        assert panel.wait(timeout=8), "Site coverage card is unreachable"
        try:
            wait_for(lambda: any(n.get("text") == expected for n in nodes()), 30)
        except AssertionError:
            print("Coverage view", [n.get("text") for n in nodes() if n.get("text")][:32], flush=True)
            raise

    try:
        # The old Home title was inert. Exercise both paths without launching an Activity by name.
        arrive("Environmental overview")
        arrive("Open overview")
        back()
        home()
        click("Baseline Manager")
        wait_for(lambda: ui(textMatches="(?i)Select site").exists)
        select_site(site, ref)
        back()
        stamp = now()
        add(prior, "expected", stamp-3600000, 5200)
        sql("INSERT INTO site_expectation VALUES("+str(ref)+",'wifi',"+quote(prior)+","
            +str(stamp)+","+str(stamp-3600000)+")")
        add(addr_base+"54", "wrong-channel", stamp, 2412)
        add(stale, "cached", stamp, 5200, "platform_cache", "Android Wi-Fi")
        expired_at = stamp - 160000
        add(stale, "expired", expired_at, 5200)
        add(stale, "future", stamp+3600000, 5200)
        arrive("Open overview")
        coverage("0 without recent reception · 1 insufficient coverage")
        screenshot("overview")
        click("Review coverage")
        assert ui(textContains=prior).wait(timeout=8) and ui(textContains="5200").exists
        click("Close")
        # Model a bounded on-channel dwell. The 20-second native freshness interval
        # also applies on a slow emulator while it is rendering the coverage panel.
        comparable = "1 without recent reception · 0 insufficient coverage"
        for sample in range(6):
            add(addr_base+"55", "comparable-"+str(sample), now()-1000, 5200)
            time.sleep(.6)
            if any(n.get("text") == comparable for n in nodes()):
                break
        coverage(comparable)
        print("Overview opens from card and button. Cached, stale, future and wrong-channel rows fail the coverage check; comparable fresh 5200 MHz passes.",flush=True)

        home()
        # These controls can take minutes to exercise under software rendering.
        # Give the snapshot its own positive and negative time-window witnesses.
        snapshot_start = now()
        add(initial, "first", snapshot_start, 2412)
        add(addr_base+"64", "older", snapshot_start-45000, 5200)
        add(addr_base+"65", "outside", snapshot_start-330000, 5200)
        click("Live readings")
        ui(scrollable=True).scroll.to(textContains="Latest measurement for each receiver")
        wait_for(lambda: ui(textContains="Latest measurement for each receiver").exists)
        def reading(text):
            label="(?s).*"+re.escape(text)+".*Native Wi-Fi.*dBm.*"
            target=ui(textMatches=label)
            if not target.exists:ui(scrollable=True).scroll.to(textMatches=label)
            return target
        click("All sources")
        click("Native Wi-Fi")
        assert reading(marker+" first").wait(timeout=10)
        screenshot("live-readings")
        reading(marker+" first").click()
        wait_for(lambda: ui(text="Measured reading").exists, 7)
        actual = ui(resourceId="android:id/message").get_text()
        assert "2412 MHz" in actual, actual
        click("Evidence fields")
        wait_for(lambda: ui(text="Reading field guide").exists, 7)
        click("Original JSON")
        wait_for(lambda: ui(textContains=token).exists, 7)
        click("Done")
        click("Hold reading")
        wait_for(lambda: ui(textMatches="(?i)save held reading").exists)
        stamp=now()
        time.sleep(1.1)
        ui(scrollable=True).scroll.to(textContains="Latest measurement for each receiver")
        held_sequence=int(re.search(r"Sequence (\d+)",ui(textContains="Latest measurement for each receiver").get_text())[1])
        old_id=sql("SELECT coalesce(max(rowid),0) FROM snapshot")
        add(late, "late-backdated", stamp-4000, 5200)
        add(late, "later", now(), 5200)
        time.sleep(2.5)
        assert str(held_sequence) in ui(textContains="Latest measurement for each receiver").get_text()
        assert sql("SELECT coalesce(max(rowid),0) FROM snapshot")==old_id
        click("Save held reading")
        wait_for(lambda: int(sql("SELECT coalesce(max(rowid),0) FROM snapshot"))>int(old_id))
        saved=json.loads(sql("SELECT row FROM snapshot ORDER BY rowid DESC LIMIT 1"))
        ids=sql("SELECT identity FROM snapshot_member WHERE snapshot_id="+quote(saved["id"]))
        assert saved["environment_sequence"]==held_sequence and saved["site_reference_id"]==ref
        assert initial in ids
        keys={r["key"] for r in saved["observations"]}
        assert token+"/late-backdated" not in keys and token+"/later" not in keys
        assert "Native Wi-Fi|"+late+"||5200" not in ids
        assert saved["window_ms"] == 300000
        cutoff = saved["at"] - saved["window_ms"]
        assert snapshot_start-330000 < cutoff <= snapshot_start-45000 <= saved["at"]
        assert "Native Wi-Fi|"+addr_base+"64||5200" in ids
        assert "Native Wi-Fi|"+addr_base+"65||5200" not in ids
        assert ("Native Wi-Fi|"+stale+"||5200" in ids) == (expired_at >= cutoff)
        assert int(sql("SELECT count(*) FROM snapshot_member WHERE snapshot_id="+quote(saved["id"])))==saved["measured_identity_count"]
        click("Save held reading")
        assert int(sql("SELECT count(*) FROM snapshot WHERE id="+quote(saved["id"])))==1
        click("Resume readings")
        wait_for(lambda: reading(marker+" later").exists)
        print("Live readings opened measured evidence. Held sequence",held_sequence,"excluded both late arrivals; saving twice kept one receipt.",flush=True)

        home()
        click("BLE + Wi-Fi")
        assert ui(text="Android observation session").wait(timeout=8)
        for name in ("Bluetooth LE advertisements","Managed Android Wi-Fi discovery"):
            box=ui(text=name,className="android.widget.CheckBox")
            if not box.info["checked"]:
                box.click()
        # A throttled CI emulator can take longer than the last operator preset to navigate.
        ui(description="Duration", className="android.widget.Spinner").click(timeout=5)
        ui(text="5 minutes").click(timeout=5)
        click("Start")
        wait_for(lambda: sql("SELECT count(*) FROM field_run WHERE ended IS NULL")=="2")
        ids=sql("SELECT id FROM field_run WHERE ended IS NULL").splitlines()
        click("Open overview")
        wait_for(lambda:ui.app_current()["activity"].endswith(".AwarenessActivity"),12)
        stop={"textMatches":"(?i)^stop and save$"}
        if not ui(**stop).wait(timeout=1):
            ui(scrollable=True).scroll.to(**stop)
        assert ui(**stop).wait(timeout=8),"Active recording did not expose Stop and save"
        click("Live readings")
        ui(scrollable=True).scroll.to(textContains="Latest measurement for each receiver")
        assert ui(textContains="Latest measurement for each receiver").wait(timeout=10)
        for _ in range(3):
            click("Stop and save")
            if ui(text="Stop and save these recordings?").wait(timeout=4):
                break
            assert sql("SELECT count(*) FROM field_run WHERE ended IS NULL") == "2"
        assert ui(text="Stop and save these recordings?").exists
        ui(resourceId="android:id/button1").click()
        wait_for(lambda:sql("SELECT count(*) FROM field_run WHERE ended IS NULL")=="0")
        assert all(sql("SELECT state FROM field_run WHERE id="+quote(ident))=="stopped" for ident in ids)
        click("Open last result")
        wait_for(lambda:ui.app_current()["activity"].endswith("SavedResultsActivity"))
        wait_for(lambda:ui(textContains="retained rows").exists)
        print("Mixed recording survived navigation; both original session IDs sealed and the newest opened directly.",flush=True)
    finally:
        if oldname:
            home(); click("Baseline Manager")
            wait_for(lambda:ui.app_current()["activity"].endswith(".BaselineManager"),12)
            select_site(oldname, old); back()
    font=shell("settings","get","system","font_scale")
    rotation=shell("settings","get","system","user_rotation")
    auto=shell("settings","get","system","accelerometer_rotation")
    try:
        shell("settings","put","system","font_scale","1.3")
        shell("settings","put","system","accelerometer_rotation","0")
        for orientation in ("0","1"):
            shell("settings","put","system","user_rotation",orientation)
            home();click("LoRa USB")
            wait_for(lambda: ui.app_current()["activity"].endswith(".LoRaSurveyActivity"),12)
            form=ui(className="android.widget.ScrollView",scrollable=True)
            gps=ui(text="Record receiver GPS",className="android.widget.CheckBox")
            if not gps.wait(timeout=1):
                form.scroll.to(text="Record receiver GPS")
            assert gps.wait(timeout=5) and gps.info["checked"]
            gps.click(timeout=4)
            assert not gps.info["checked"]
            gps.click(timeout=4)
            assert gps.info["checked"]
            form.scroll.toBeginning(max_swipes=8)
            assert ui(textMatches="(?i)^Start survey$").wait(timeout=5)
            back()
            assert sql("SELECT count(*) FROM receiver_run WHERE ended IS NULL")=="0"
        print("GPS setting toggled and Start reached in portrait and landscape at 130% text. Back left USB idle.",flush=True)
    finally:
        for key,value in (("font_scale",font),("user_rotation",rotation),("accelerometer_rotation",auto)):
            if value=="null": shell("settings","delete","system",key)
            else: shell("settings","put","system",key,value)
        home()


if __name__=="__main__":
    verify(str(Path(sys.argv[1]).resolve()))
