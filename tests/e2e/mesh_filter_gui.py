"""A/B exercise of the scan request path on an API 33 debug AVD. Virtual advertisements only."""

import json
import re
import subprocess
import sys
import time
from collections import Counter
from contextlib import ExitStack, contextmanager
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path[:0] = [str(ROOT / "tests"), str(ROOT / "tools/pocket_sync")]
import radio_id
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

VECTORS = {
    "mesh.network": "0f2a" + "00" * 14,
    "mesh.secure": "172b01" + "00" * 21,
    "mesh.proxy": "03032818",
}


@contextmanager
def cast(addr, data):
    helper = ROOT / "tests/guided_beacon_emulator.py"
    with subprocess.Popen(
        [sys.executable, str(helper), "--emulator-advertisement", data, addr],
        text=True,
        stdin=subprocess.PIPE,
        stdout=subprocess.PIPE,
    ) as tx:
        assert tx.stdout.readline().strip() == "ready"
        try:
            tx.stdin.write("on\n")
            tx.stdin.flush()
            assert tx.stdout.readline().strip() == "on"
            yield
        finally:
            if tx.poll() is None:
                tx.stdin.write("exit\n")
                tx.stdin.flush()


def test_mode(ui, extra):
    assert sql("select count(*) from field_run where ended is null") == "0"
    shell("input", "keyevent", "KEYCODE_WAKEUP")
    shell("wm", "dismiss-keyguard")
    shell("am", "force-stop", pkg)
    launch()
    assert ui(description="Home tab").wait(timeout=25)
    tap("Home tab")
    tap("Bluetooth LE", scroll=True)
    ui(description="Duration", className="android.widget.Spinner").click(timeout=6)
    ui(text="30 seconds", resourceId="android:id/text1").click(timeout=6)
    field = "Request Mesh message and beacon filters"
    if not ui(text=field).exists:
        ui(scrollable=True).scroll.to(text=field)
    assert not ui(text=field).info["checked"]
    if extra:
        ui(text=field).click()
        assert ui(text=field).info["checked"]
    ui(textMatches="(?i)^start collection$").click(timeout=6)
    time.sleep(2)
    sid = sql(
        "select id from field_run where ended is null and sources='Bluetooth LE' and duration=30"
    )
    assert re.fullmatch(r"[0-9a-f-]{36}", sid)
    time.sleep(5)
    shell("input", "keyevent", "KEYCODE_SLEEP")
    time.sleep(28)
    assert sql(f"select state from field_run where id='{sid}'") == "complete"
    grouped = Counter()
    rows = sql(
        f"select row from observation where sid='{sid}' and category='advertisement'"
    )
    for line in rows.splitlines():
        item = json.loads(line)
        assert item["callback_ms"] - item["at"] == item["callback_delay_ms"]
        for key, _, _ in radio_id.decode(item)["facts"]:
            if key in VECTORS:
                grouped[
                    key, "off" if item["screen_off"] else "on", item["delivery_path"]
                ] += 1
    entries = sql(f"select row from session_event where sid='{sid}' and kind='receipt'")
    capture = next(
        row["capture"]
        for row in map(json.loads, entries.splitlines())
        if row.get("state") == "capture_summary"
    )
    print(
        "extended",
        extra,
        "requested",
        capture.get("filter_status"),
        "counts",
        sorted(grouped.items()),
        flush=True,
    )
    assert ("2A 2B" in capture["filter_status"]) == extra
    assert not capture["failed"]
    assert all(any(k[0] == x for k in grouped) for x in VECTORS)


def run(apk):
    assert re.fullmatch(r"emulator-\d+", serial) and pkg.endswith(".debug")
    assert (
        shell("getprop", "ro.kernel.qemu") == "1"
        and shell("getprop", "ro.build.version.sdk") == "33"
    )
    assert "Success" in adb("install", "-r", str(Path(apk).resolve()))
    ui = enable_live_ui()
    for permission in (
        "BLUETOOTH_SCAN",
        "BLUETOOTH_CONNECT",
        "POST_NOTIFICATIONS",
        "ACCESS_COARSE_LOCATION",
        "ACCESS_FINE_LOCATION",
    ):
        shell("pm", "grant", pkg, "android.permission." + permission)
    with ExitStack() as radios:
        for n, payload in enumerate(VECTORS.values()):
            radios.enter_context(cast(f"C2:00:5E:00:53:8{n}", payload))
        for setting in (False, True):
            test_mode(ui, setting)


if __name__ == "__main__":
    run(sys.argv[1])
