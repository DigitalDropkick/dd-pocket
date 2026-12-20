"""Verify the bounded shareable copy against synthetic channels on a disposable emulator."""

import hashlib
import io
import json
from pathlib import Path
import re
import subprocess
import sys
import time
import uuid
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from asset_registry_emulator import saved_document, wait_for
from live_radar_emulator import (
    adb,
    enable_live_ui,
    launch,
    pkg,
    serial,
    shell,
    sql,
    tap,
)


def run():
    assert re.fullmatch(r"emulator-\d+", serial) and pkg.endswith(".debug")
    assert (
        shell("getprop", "ro.kernel.qemu") == "1"
        and shell("getprop", "ro.build.version.sdk") == "33"
    )
    ui = enable_live_ui()
    shell("input", "keyevent", "KEYCODE_WAKEUP")
    shell("wm", "dismiss-keyguard")
    launch()
    assert ui(description="Home tab").wait(timeout=15)
    time.sleep(1.5)
    assert sql("pragma user_version") == "13"
    assert sql("SELECT count(*) FROM field_run WHERE ended IS NULL") == "0"
    assert sql("SELECT count(*) FROM receiver_run WHERE ended IS NULL") == "0"
    tag = uuid.uuid4().hex[:6]

    def quote(s):
        return "'" + str(s).replace("'", "''") + "'"

    now = int(shell("date", "+%s%3N"))
    before = int(sql("select count(*) from observation"))
    for i in range(3):
        addr = "02:00:5E:" + tag[0:2].upper() + ":" + tag[2:4].upper() + ":0" + str(i)
        name = "Reviewed-" + tag + "-" + str(i)
        token = tag + str(i)
        confidence = "probable" if i == 1 else "verified"
        raw = json.dumps(
            {
                "src": "Bluetooth LE",
                "class": "advertisement",
                "addr": addr,
                "rssi": -45 - i,
                "name": "Private-" + tag,
                "metadata": {"private": tag},
                "at": now,
            }
        )
        sql("INSERT INTO asset VALUES(" + quote(token) + "," + quote(name) + ")")
        sql(
            "INSERT INTO asset_identity VALUES("
            + ",".join(map(quote, ("ble", addr, token, confidence, "", "{}")))
            + ")"
        )
        if i == 2:
            sql(
                "INSERT INTO receipt VALUES("
                + quote("inventory-dispute/ble/" + addr + "/" + token)
                + ",'{}')"
            )
        sql(
            "WITH RECURSIVE n(i) AS (VALUES(1) UNION ALL SELECT i+1 FROM n WHERE i<257) "
            "INSERT INTO observation(src,k,identity,t,row,sid,category,signal,radio_addr) "
            f"SELECT 'Bluetooth LE','{token}-'||i,'ble|{addr}',{now},{quote(raw)},'{tag}',"
            f"'advertisement',{-45 - i},'{addr}' FROM n"
        )
    expected = before + 771
    assert int(sql("select count(*) from observation")) == expected

    def click(text):
        sel = {"textMatches": "(?i)" + re.escape(text)}
        if not ui(**sel).wait(timeout=1):
            ui(scrollable=True).scroll.to(**sel)
        ui(**sel).click(timeout=7)

    for labels in (False, True):
        shell("am", "force-stop", pkg)
        launch()
        assert ui(description="Home tab").wait(timeout=15)
        tap("Home tab")
        tap("Export all", scroll=True)
        click("Sanitized copy")
        assert ui(text="Equipment names").wait(timeout=8)
        if labels:
            click("Equipment names")
        click("Create local ZIP")
        assert ui(packageName="com.android.documentsui").wait(timeout=22)
        out = "share-" + uuid.uuid4().hex + ".zip"
        ui(className="android.widget.EditText").set_text(out)
        ui(textMatches="(?i)^save$").click(timeout=8)
        wait_for(lambda: ui(textContains="SHA-256").exists, 20)
        path = saved_document(out)
        body = subprocess.check_output(["adb", "-s", serial, "exec-out", "cat", path])
        with zipfile.ZipFile(io.BytesIO(body)) as z:
            docs = z.read("measurements.jsonl").decode()
            manifest = json.loads(z.read("manifest.json"))
            assert manifest["records"] == len(docs.splitlines()) == expected
            assert manifest["included_private_fields"] == (["label"] if labels else [])
            assert "Private-" + tag not in docs and "02:00:5E:" not in docs.upper()
            assert (
                "Reviewed-" + tag + "-1" not in docs
                and "Reviewed-" + tag + "-2" not in docs
            )
            assert docs.count("Reviewed-" + tag + "-0") == (257 if labels else 0)
            for line in z.read("SHA256SUMS").decode().splitlines():
                sha, name = line.split("  ", 1)
                assert hashlib.sha256(z.read(name)).hexdigest() == sha
        print(
            "PASS",
            expected,
            "rows, equipment names",
            labels,
            "only undisputed exact verified labels, both hashes",
        )


if __name__ == "__main__":
    run()
