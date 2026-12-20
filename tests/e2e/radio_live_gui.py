"""Verify virtual Live, concurrent recording, reopen and analysis on a disposable API 33 AVD.

Run with the repository's Bumble environment and ANDROID_SERIAL set to the emulator.
The only transmitters use local netsim. The selected emulator must be idle.
"""

import io
import json
import re
import subprocess
import sys
import time
import zipfile
from contextlib import contextmanager
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path[:0] = [str(ROOT / "tests"), str(ROOT / "tools/pocket_sync")]
import radio_id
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
    tree,
)
from unified_live_emulator import BLE, PEER, hit, point
from verify_analysis import verify

assert (
    serial.startswith("emulator-")
    and shell("getprop", "ro.kernel.qemu") == "1"
    and shell("getprop", "ro.build.version.sdk") == "33"
)
assert pkg.endswith(".debug")
assert "Success" in adb("install", "-r", sys.argv[1])
ui = enable_live_ui()
for perm in (
    "BLUETOOTH_SCAN",
    "BLUETOOTH_CONNECT",
    "ACCESS_COARSE_LOCATION",
    "ACCESS_FINE_LOCATION",
    "POST_NOTIFICATIONS",
):
    shell("pm", "grant", pkg, "android.permission." + perm)
shell("input", "keyevent", "KEYCODE_WAKEUP")
shell("wm", "dismiss-keyguard")
shell("am", "force-stop", pkg)
launch()


def txs():
    return "\n".join(n.get("text", "") for n in tree() if n.get("text", ""))


def click(text):
    sel = {"textMatches": "(?i)" + re.escape(text)}
    if not ui(**sel).wait(timeout=0.6):
        ui(scrollable=True).scroll.to(**sel)
    ui(**sel).click(timeout=5)
    time.sleep(0.3)


@contextmanager
def cast(address, vector):
    with subprocess.Popen(
        [
            sys.executable,
            str(ROOT / "tests/guided_beacon_emulator.py"),
            "--emulator-advertisement",
            vector,
            address,
        ],
        stdin=subprocess.PIPE,
        stdout=subprocess.PIPE,
        text=True,
    ) as tx:
        try:
            assert tx.stdout.readline().strip() == "ready"
            tx.stdin.write("on\n")
            tx.stdin.flush()
            assert tx.stdout.readline().strip() == "on"
            yield
        finally:
            tx.stdin.write("exit\n")
            tx.stdin.flush()


pair = "1eff4c000719011020" + "00" * 22
mesh = "172b01" + "00" * 21
# Home opens before the first asynchronous schema creation on a fresh AVD.
def ready():
    try:
        return sql("pragma user_version") == "13"
    except subprocess.CalledProcessError:
        return False


assert ui(description="Home tab").wait(timeout=12)
wait_for(ready, 20)
assert sql("select count(*) from field_run where ended is null") == "0"
assert sql("select count(*) from receiver_run where ended is null") == "0"
tap("Live tab")
before = sql("select count(*) from observation where src='Bluetooth LE'")
with cast(BLE, pair):
    for _ in range(2):
        shell("input", "swipe", 480, 320, 480, 2060, 270)
    assert "Beats Flex candidate" in point("Bluetooth LE", BLE).get("content-desc", "")
    hit("Bluetooth LE", BLE)
    assert "Temporary" in txs() and "Raw observation" in txs()
    assert sql("select count(*) from observation where src='Bluetooth LE'") == before
    tap("Back to radar")
print("PASS temporary public fields without a saved advertisement")
tap("Home tab")
click("Bluetooth LE")
ui(description="Duration", className="android.widget.Spinner").click(timeout=5)
ui(text="30 seconds", resourceId="android:id/text1").click(timeout=6)
time.sleep(0.55)
assert ui(description="Duration").child(text="30 seconds").wait(timeout=5)
ui(textMatches="(?i)start collection").click(timeout=5)
wait_for(
    lambda: (
        sql("SELECT count(*) FROM field_run WHERE state='collecting' AND sources='Bluetooth LE'")
        == "1"
    )
)
sid = sql("SELECT id FROM field_run WHERE state='collecting' AND sources='Bluetooth LE'")
assert sql("select duration from field_run where id='" + sid + "'") == "30"
print("collecting", flush=True)
tap("Live tab")
with cast(PEER, mesh), cast(BLE, pair):
    for _ in range(3):
        shell("input", "swipe", 480, 320, 480, 2060, 270)
    print(
        "observed",
        sql("select count(*) from observation where sid='" + sid + "'"),
        flush=True,
    )

    for addr in [BLE, PEER]:
        assert ("Beats Flex candidate" if addr == BLE else "Secure Network beacon") in point(
            "Bluetooth LE", addr
        ).get("content-desc", "")
    hit("Bluetooth LE", BLE)
    assert "Beats Flex candidate" in txs()
    assert "Saved reading" in txs() or "no committed copy confirmed" in txs()
    tap("Why this label?", scroll=True)
    assert "apple.flex" in txs()
    tap("Done")
    tap("Back to radar")
with cast(BLE, "07ff4c0010020300"):
    wait_for(lambda: "Nearby Info" in point("Bluetooth LE", BLE).get("content-desc", ""))
    print("updated title without stale Flex")
    hit("Bluetooth LE", BLE)
    assert "Apple Nearby Info" in txs() and "Beats Flex candidate" not in txs()
    tap("Back to radar")
for _ in range(35):
    if sql("select count(*) from field_run where id='" + sid + "' and ended is not null") == "1":
        break
    time.sleep(1)
print(sql("select state,measured from field_run where id='" + sid + "'"))
assert sql("select state from field_run where id='" + sid + "'") == "complete"
# The two Android registrations may receive the same virtual advertisement at
# slightly different boot timestamps. Unique SQLite keys do not prove good counts.
receipt = json.loads(sql("select row from session_event where sid='" + sid
                        + "' and kind='receipt' and instr(row,'capture_summary-')>0 limit 1"))["capture"]
assert receipt["ble_overlap_version"] == 1 and receipt["filtered_callbacks"] > 0
mirrors = receipt["ble_overlap_callbacks"]
assert mirrors + receipt["duplicates"] > 0
assert receipt["callbacks"] == receipt["inserted"] + mirrors + receipt["duplicates"]
assert receipt["inserted"] == int(sql("select count(*) from observation where sid='" + sid
                                      + "' and category='advertisement'"))
assert not (receipt["failed"] or receipt["rejected"])
print("PASS callbacks, mirrored, saved", receipt["callbacks"], mirrors, receipt["inserted"])


# A second clock read can place a fast measurement just after its own callback.
# Verify all recorded rows and require the same times after reopening the export.
def timing(row, journal_time):
    assert row["callback_delay_ms"] >= 0
    assert row["at"] == journal_time == row["callback_ms"] - row["callback_delay_ms"]
    return row["key"], journal_time, row["callback_ms"], row["callback_delay_ms"]


saved_times = set()
for entry in sql("select t,row from observation where sid='" + sid
                 + "' and category='advertisement'").splitlines():
    stamp, raw = entry.split("|", 1)
    saved_times.add(timing(json.loads(raw), int(stamp)))
assert len(saved_times) == receipt["inserted"] > 0
print("PASS measurement and callback clocks", len(saved_times))
assert ui(textContains="RECORDING ENDED").wait(timeout=8)
shell("am", "force-stop", pkg)
launch()
assert ui(description="Home tab").wait(timeout=12)
tap("Home tab")
click("Saved results")
time.sleep(1)
tap("Bluetooth LE")
wait_for(lambda: "Why this label?" in txs())
assert "Secure Network beacon" in txs() or "Beats Flex candidate" in txs()
print("PASS completed and reopened Saved")


def go():
    shell("am", "force-stop", pkg)
    launch()
    assert ui(description="Home tab").wait(timeout=12)
    tap("Home tab")
    click("Export time window")
    wait_for(lambda: ui(text="Save 24 hours ZIP").exists)


def read(file, target, mode):
    b = subprocess.check_output(["adb", "-s", serial, "exec-out", "cat", file])

    m = verify(io.BytesIO(b))
    assert m["mode"] == mode
    print(
        target,
        m["records_exported"],
        m["privacy_mask"],
        m.get("interpretation"),
        flush=True,
    )
    with zipfile.ZipFile(io.BytesIO(b)) as z:
        docs = [json.loads(v) for v in z.read("records.jsonl").splitlines()]
        if m["privacy_mask"] == 0:
            assert all("interpretation" not in d for d in docs)
            for k in z.namelist():
                assert all(
                    frag not in z.read(k)
                    for frag in (
                        b"apple.flex",
                        b"Beats Flex",
                        b"mesh.secure",
                        BLE.encode(),
                        PEER.encode(),
                    )
                )
        elif mode != "incremental":
            current = [doc for doc in docs if doc.get("original_session_id") == sid]
            exported_times = {
                timing(d["measurement"]["retained_original"], d["journal_time_ms"])
                for d in current if d["kind"] == "observation" and d["source"] == "Bluetooth LE"
            }
            assert exported_times == saved_times
            for row in current:
                if "interpretation" in row:
                    assert row["interpretation"] == radio_id.classify(row)
            rules = {
                hit[0] for d in current for hit in d.get("interpretation", {}).get("facts", [])
            }
            assert rules >= {"apple.flex", "apple.nearby", "mesh.secure"}, rules


def deliver(mode, target):
    click(
        {
            "complete": "Complete · retained evidence",
            "incremental": "Incremental · since verified export",
            "period": "Time window · rolling measurements",
        }[mode]
    )
    if mode == "period":
        before = set(
            shell("sh", "-c", "ls /sdcard/Download/DDK-Surveys 2>/dev/null || true").splitlines()
        )
        click("Save 24 hours ZIP")
        time.sleep(1.2)
        wait_for(
            lambda: len(set(shell("ls", "/sdcard/Download/DDK-Surveys").splitlines()) - before) == 1
        )
        path = (
            "/sdcard/Download/DDK-Surveys/"
            + (set(shell("ls", "/sdcard/Download/DDK-Surveys").splitlines()) - before).pop()
        )
    else:
        click("Create analysis ZIP")
        assert ui(className="android.widget.EditText").wait(timeout=9)
        name = ui(className="android.widget.EditText").get_text()
        assert name.startswith("DD-Pocket-analysis-")
        ui(textMatches="(?i)save").click(timeout=6)
        path = saved_document(name if name.endswith(".zip") else name + ".zip")
        assert ui(textContains="Local export verified").wait(timeout=12) or ui(
            scrollable=True
        ).scroll.to(textContains="Local export verified")
    read(path, target, mode)


go()
deliver("period", "shared")
click("Full private fields")
if (
    ui(text="Linked Termux surveys and diagnostics").exists
    and ui(text="Linked Termux surveys and diagnostics").info["checked"]
):
    click("Linked Termux surveys and diagnostics")
deliver("period", "period")
deliver("complete", "complete")
deliver("incremental", "delta")
