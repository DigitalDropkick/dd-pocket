"""Exercise the actual environment projector under a deterministic BLE burst on an API 33 AVD."""

import json
import re
import secrets
import time

from asset_registry_emulator import wait_for
from live_radar_emulator import enable_live_ui, launch, pkg, shell, sql


def main():
    assert shell("getprop", "ro.kernel.qemu") == "1"
    assert shell("getprop", "ro.build.version.sdk") == "33"
    assert int(re.search(r"versionCode=(\d+)", shell("dumpsys", "package", pkg))[1]) >= 19
    assert sql("SELECT count(*) FROM field_run WHERE state='collecting'") == "0"
    shell("am", "force-stop", pkg)
    shell("input", "keyevent", "KEYCODE_WAKEUP")
    shell("wm", "dismiss-keyguard")
    launch()
    ui = enable_live_ui()
    assert ui(description="Home tab").wait(timeout=10)

    def click(label):
        obj = ui(textMatches="(?i)" + re.escape(label))
        if not obj.wait(timeout=1):
            ui(scrollable=True).scroll.to(textMatches="(?i)" + re.escape(label))
        obj.click(timeout=5)

    click("Open overview")
    # Establish an idle projection before measuring changes from this particular burst.
    click("Receiver diagnostics")
    panel = ui(textContains="Latest ingestion-to-window")
    assert panel.wait(timeout=10)
    wait_for(lambda: "durable row-ID lag 0 ·" in panel.get_text())
    initial_evictions = int(re.search(r"capacity evictions (\d+)", panel.get_text())[1])
    sid = secrets.token_hex(16)
    start = int(shell("date", "+%s")) * 1000 - 1000
    source = "Bluetooth LE"
    ble = "C2:00:5E:00:53:42"
    mesh = "!7f0000ff"
    # Publish one low-rate receiver observation before 13,000 accepted BLE journal
    # entries. Each has its own raw key even when multiple samples share a millisecond.
    mesh_row = json.dumps(dict(src="LoRa", key=sid+"/1", session=sid, addr=mesh,
                               name="Synthetic mesh", at=start, rssi=-86, samples=1,
                               **{"class":"fresh"}))
    ble_template = json.dumps(dict(src=source, key=sid+"/cap-"+sid+"-@index@", session=sid,
                                   addr=ble, at="@measured@", name="Synthetic BLE",
                                   rssi=-62, samples=1, **{"class":"advertisement"}))
    sql(f"""PRAGMA busy_timeout=5000; BEGIN IMMEDIATE;
        INSERT INTO observation(src,k,identity,t,row,sid,category,nickname,screen,signal,radio_addr)
        VALUES('LoRa','{sid}/1','LoRa|{mesh}||',{start},'{mesh_row}','{sid}','fresh',
               'Synthetic mesh',0,-86,upper('{mesh}'));
        WITH RECURSIVE nums(i) AS (VALUES(1) UNION ALL SELECT i+1 FROM nums WHERE i<13000)
        INSERT INTO observation(src,k,identity,t,row,sid,category,nickname,screen,signal,radio_addr)
        SELECT '{source}','{sid}/cap-{sid}-'||i,'{source}|{ble}||',{start}+i/20,
            replace(replace('{ble_template}','@index@',i),'"@measured@"',{start}+i/20),
            '{sid}','advertisement','Synthetic BLE',0,-62,'{ble}' FROM nums;
        COMMIT;""")
    samples = []
    last = ""
    deadline = time.monotonic() + 95
    while time.monotonic() < deadline:
        last = panel.get_text()
        lag = re.search(r"durable row-ID lag (\d+)", last)
        delay = re.search(r"durable catch-up (\d+) ms · projection (\d+) ms", last)
        lost = re.search(r"capacity evictions (\d+)", last)
        if not (lag and delay and lost):
            raise AssertionError("Missing projector diagnostics")
        samples.append([int(lag[1]), int(delay[1]), int(delay[2]), int(lost[1])-initial_evictions])
        if samples[-1][0] == 0 and samples[-1][3] >= 1000:
            break
        time.sleep(.35)
    assert samples and samples[-1][0] == 0 and samples[-1][3] >= 1000, samples
    # Receiver rows include health, projection counts and capacity loss.
    for label in ("LoRa", "Bluetooth LE"):
        block = re.search(r"(?:^|\n\n)" + re.escape(label) + r" · [^\n]*\n([^\n]+)\n([^\n]+)", last)
        assert block and re.search(r"projected [1-9]\d* identities", block[1]), label
        if label == "LoRa":
            assert re.search(r"evicted 0(?:$|\D)", block[2]), block[2]
    assert sql("SELECT count(*) FROM observation WHERE sid='" + sid + "'") == "13001"
    assert sql("PRAGMA integrity_check") == "ok"
    print(json.dumps(dict(durable_rows=13001, readings=len(samples), max_observed_row_id_lag=max(x[0] for x in samples),
                          max_catchup_ms=max(x[1] for x in samples), max_projection_ms=max(x[2] for x in samples),
                          final_lag=samples[-1][0], capacity_evictions=samples[-1][3], projected_mesh=True)), flush=True)
    click("Done")
    wait_for(lambda: not ui(textContains="Latest ingestion-to-window").exists)


if __name__ == "__main__":
    main()
