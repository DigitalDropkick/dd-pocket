"""Drive a virtual owned BLE asset through the normal enrollment GUI on an isolated netsim AVD.

Set ANDROID_SERIAL to the disposable API 33 emulator and use Python with Bumble,
Pillow and uiautomator2. Radio commands address only the emulator's
local virtual HCI transport. No fixture callback is injected into the Android app.
"""
import asyncio
import json
import os
from pathlib import Path
import re
import secrets
import selectors
import subprocess
import sys
import time


async def transmitter(addresses):
    from bumble import hci
    from bumble.device import AdvertisingType, Device
    from bumble.transport import open_transport
    from contextlib import AsyncExitStack

    runtime = Path(os.environ.get("XDG_RUNTIME_DIR", "/run/user/" + str(os.getuid())))
    port = re.search(r"^hci.port=(\d+)$", (runtime / "netsim.ini").read_text(), re.M)
    assert port and re.fullmatch(r"emulator-\d+", os.environ["ANDROID_SERIAL"])
    async with AsyncExitStack() as stack:
        radios = []
        for addr in addresses:
            hci_link = await stack.enter_async_context(await open_transport("tcp-client:127.0.0.1:" + port[1]))
            device = Device.with_hci("DD Pocket bench", hci.Address(addr), hci_link.source, hci_link.sink)
            await asyncio.wait_for(device.power_on(), 8)
            radios.append(device)
        print("ready", flush=True)
        while command := (await asyncio.to_thread(sys.stdin.readline)).strip():
            if command == "exit":
                break
            for device in radios:
                if command == "on":
                    await device.start_advertising(advertising_type=AdvertisingType.UNDIRECTED,
                        advertising_data=bytes.fromhex("020106050944445034"),
                        advertising_interval_min=250, advertising_interval_max=250)
                elif command == "off":
                    await device.stop_advertising()
                else:
                    raise ValueError("Unexpected fixture command")
            print(command, flush=True)


def main():
    from asset_registry_emulator import node_click, wait_for
    from live_radar_emulator import adb, enable_live_ui, launch, pkg, serial, shell, sql, tap, tree

    assert shell("getprop", "ro.kernel.qemu") == "1" and shell("getprop", "ro.build.version.sdk") == "33"
    assert "Success" in adb("install", "-r", Path(sys.argv[1]).resolve())
    assert sql("SELECT count(*) FROM field_run WHERE state='collecting'") == "0"
    ui = enable_live_ui()
    for permission in ("BLUETOOTH_SCAN", "BLUETOOTH_CONNECT", "ACCESS_COARSE_LOCATION", "ACCESS_FINE_LOCATION", "POST_NOTIFICATIONS"):
        shell("pm", "grant", pkg, "android.permission." + permission)
    token = secrets.token_hex(2).upper()
    addresses = ["C2:00:5E:" + token[:2] + ":" + token[2:] + ":" + suffix for suffix in ("A1", "A2")]
    name = "BenchPair" + token
    screens = Path(sys.argv[2]) if len(sys.argv) > 2 else None
    if screens:
        screens.mkdir(parents=True, exist_ok=True)

    def shot(filename):
        if screens:
            (screens / filename).write_bytes(subprocess.check_output(["adb", "-s", serial, "exec-out", "screencap", "-p"]))

    def capture(caption):
        tap(caption, prefix=True)
        print(caption, flush=True)
        time.sleep(30.4)

    def open_from(label, expected):
        # Collector updates can reflow the dashboard between a coordinate read and a tap.
        for _ in range(5):
            visible = [value.casefold() for n in tree() if n.get("package") == pkg
                       for value in (n.get("text", ""), n.get("content-desc", "")) if value]
            if any(value.startswith(expected.casefold()) for value in visible):
                return
            if label.casefold() in visible:
                tap(label)
            time.sleep(.4)
        raise AssertionError("Did not reach " + expected + " from " + label)

    with subprocess.Popen([sys.executable, __file__, "--emulator-transmitter", *addresses],
                          stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True) as tx:
        def state(word):
            if word != "ready":
                tx.stdin.write(word + "\n")
                tx.stdin.flush()
            with selectors.DefaultSelector() as ready:
                ready.register(tx.stdout, selectors.EVENT_READ)
                assert ready.select(12), "Synthetic transmitter timed out"
            assert tx.stdout.readline().strip() == word, "Virtual transmitter failed"

        try:
            state("ready")
            state("on")
            shell("input", "keyevent", "KEYCODE_WAKEUP")
            shell("wm", "dismiss-keyguard")
            shell("am", "force-stop", pkg)
            launch()
            tap("Surveys tab")
            tap("Bluetooth LE", prefix=True)
            node_click(next(n for n in tree() if n.get("content-desc") == "Duration"
                            and n.get("class") == "android.widget.Spinner"))
            tap("5 minutes")
            tap("Start collection")
            wait_for(lambda: sql("SELECT count(*) FROM field_run WHERE state='collecting' AND sources='Bluetooth LE'") == "1")
            open_from("Home tab", "Known equipment")
            open_from("Known equipment", "Enroll a Bluetooth device")
            open_from("Enroll a Bluetooth device", "Create a new asset")
            open_from("Create a new asset", "Friendly equipment name")
            ui(description="Friendly equipment name", className="android.widget.EditText").set_text(name)
            open_from("Continue to baseline", "Capture baseline")
            assert any(name + " · Bluetooth LE" in n.get("text", "") for n in tree())
            shot("owned-device-before-baseline.png")
            capture("Capture baseline")
            state("off")
            time.sleep(1.5)
            capture("Capture powered-off window")
            state("on")
            time.sleep(1.5)
            capture("Capture powered-on window")
            assert sql("SELECT count(*) FROM asset WHERE name='" + name + "'") == "0"
            for i, address in enumerate(addresses):
                tap("Review changes")
                ns = tree()
                expected = "ble|" + address + "\nDisappeared when off · reappeared when on"
                assert any(n.get("text") == expected for n in ns), "Controlled address missing from on/off/on candidates"
                if i == 0:
                    shot("controlled-candidates.png")
                tap(expected)
                assert any("Same-radio comparison identities in all windows" in n.get("text", "") for n in tree())
                tap("Assign to owned asset")
                fields = tree()
                assert any(n.get("text") == name and n.get("enabled") == "false" for n in fields)
                ui(description="Supporting evidence, such as an owned label or inventory record",
                   className="android.widget.EditText").set_text("Exact emulator fixture label")
                tap("Identification confidence")
                tap("verified")
                tap("Save assignment")
                wait_for(lambda: sql("SELECT count(*) FROM asset_identity WHERE protocol='ble' AND addr='" + address + "' AND confidence='verified'") == "1")
            assigned = sql("SELECT i.evidence FROM asset_identity i JOIN asset a ON a.id=i.asset_id WHERE a.name='" + name + "' ORDER BY addr")
            rows = [json.loads(x)["comparison"] for x in assigned.splitlines()]
            assert len(rows) == 2
            for proof in rows:
                assert proof["same_protocol_controls"] >= 1 and not proof["coverage_limited"]
                w = proof["windows"]
                assert w[0]["identity"]["samples"] >= 2 and w[1]["identity"] is None and w[2]["identity"]["samples"] >= 2
            print("PASS two virtual identities returned after controlled power changes, separate manual verified assignments to one asset; on/off/on target counts",
                  [[w["identity"]["samples"] if w["identity"] else 0 for w in proof["windows"]] for proof in rows],
                  "same-radio controls", [proof["same_protocol_controls"] for proof in rows], flush=True)
            tap("Stop monitoring")
            shell("input", "keyevent", "KEYCODE_BACK")
            tap("Surveys tab")
            tap("Bluetooth LE", prefix=True)
            if any(n.get("text", "").casefold() == "stop and save" for n in tree()):
                tap("Stop and save")
        finally:
            if tx.poll() is None:
                tx.stdin.write("exit\n")
                tx.stdin.flush()
                try:
                    tx.wait(timeout=6)
                except subprocess.TimeoutExpired:
                    tx.terminate()


if __name__ == "__main__":
    if sys.argv[1:2] == ["--emulator-transmitter"]:
        asyncio.run(transmitter(sys.argv[2:]))
    else:
        main()
