"""Exercise restart of the production recording service inside an isolated debug emulator."""
import json
import re

from asset_registry_emulator import wait_for
from live_radar_emulator import enable_live_ui, launch, pkg, shell, sql, tap


def main():
    assert shell("getprop", "ro.kernel.qemu") == "1"
    assert shell("getprop", "ro.build.version.sdk") == "33"
    ui = enable_live_ui()
    for perm in ("ACCESS_COARSE_LOCATION", "ACCESS_FINE_LOCATION", "BLUETOOTH_SCAN",
                 "BLUETOOTH_CONNECT", "POST_NOTIFICATIONS"):
        shell("pm", "grant", pkg, "android.permission." + perm)
    assert sql("SELECT count(*) FROM field_run WHERE state='collecting'") == "0"
    shell("input", "keyevent", "KEYCODE_WAKEUP")
    shell("wm", "dismiss-keyguard")
    shell("am", "force-stop", pkg)
    launch()
    assert ui(description="Home tab").wait(timeout=8)
    tap("Home tab")
    before = int(sql("SELECT coalesce(max(rowid),0) FROM field_run"))
    scope = " WHERE rowid>" + str(before)
    tap("BLE + Wi-Fi")
    ui(description="Duration", className="android.widget.Spinner").click()
    tap("2 minutes")
    for label in ("Bluetooth LE advertisements", "Managed Android Wi-Fi discovery"):
        if not ui(text=label).info["checked"]:
            ui(text=label).click()
    tap("Start")
    wait_for(lambda: sql("SELECT count(*) FROM field_run" + scope) == "2")
    ids = sql("SELECT id FROM field_run" + scope + " ORDER BY id").splitlines()
    key = re.compile(r"^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$")
    assert all(key.fullmatch(s) for s in ids)
    captured = "sid IN ('" + "','".join(ids) + "')"
    wait_for(lambda: int(sql("SELECT count(*) FROM observation WHERE " + captured)) > 0)
    retained_before = int(sql("SELECT count(*) FROM observation WHERE " + captured))
    shell("input", "keyevent", "KEYCODE_HOME")
    # Exercise the system-managed restart path for the isolated debug package.
    shell("am", "crash", "--user", "current", pkg)
    def interrupted_ids():
        rows = sql("SELECT sid,row FROM session_event WHERE " + captured + " AND kind='receipt'")
        interrupted = set()
        for line in rows.splitlines():
            sid, record = line.split("|", 1)
            if json.loads(record).get("state") == "interruption":
                interrupted.add(sid)
        return interrupted

    wait_for(lambda: interrupted_ids() == set(ids), 60)
    assert sql("SELECT id FROM field_run" + scope + " ORDER BY id").splitlines() == ids
    print("Android restarted the recorder. Both original session IDs recorded an interruption.",
          flush=True)
    wait_for(lambda: int(sql("SELECT count(*) FROM field_run" + scope
                             + " AND state='partial'")) == 2, 150)
    assert int(sql("SELECT count(*) FROM observation WHERE " + captured)) >= retained_before
    assert sql("SELECT count(*) FROM field_run" + scope) == "2"
    assert sql("SELECT count(*) FROM field_run" + scope
               + " AND ended >= started+duration*1000-1500 AND ended <= started+duration*1000+10000") == "2"
    assert sql("PRAGMA integrity_check") == "ok"
    print("Both sessions sealed at their original deadlines as partial, retaining pre-death rows.",
          flush=True)


if __name__ == "__main__":
    main()
