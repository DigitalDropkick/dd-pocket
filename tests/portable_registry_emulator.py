"""Import a synthetic owner file into a disposable API 33 emulator and read its live radar."""
import io
import json
from pathlib import Path
import re
import subprocess
import sys
import time

from PIL import Image, ImageOps

from asset_registry_emulator import choose_file, conflict_fixture, wait_for
from live_radar_emulator import adb, during_scan, launch, meters, pkg, serial, shell, sql, tap, tree

FIXTURE = Path(__file__).parent / "fixtures/rc42/external-registry.json"


def verify_caption(screens):
    # Read pixels only from the Android Canvas, excluding the adjacent accessible identity list.
    node = next(n for n in tree() if n.get("content-desc", "").startswith("Relative RSSI scope"))
    bounds = tuple(map(int, re.findall(r"\d+", node.get("bounds"))))
    png = subprocess.check_output(["adb", "-s", serial, "exec-out", "screencap", "-p"])
    chart = Image.open(io.BytesIO(png)).crop(bounds)
    assert min(chart.size) > 70, "Scope must be visible"
    if screens:
        screens.mkdir(parents=True, exist_ok=True)
        (screens / "registered-signal.png").write_bytes(png)
    # Upscale the text so the graph's grid and circles do not interfere with label OCR.
    mono = ImageOps.invert(chart.convert("L")).point(lambda n: 255 if n > 67 else 0)
    out = io.BytesIO()
    mono.resize((2 * mono.width, 2 * mono.height)).save(out, format="PNG")
    words = subprocess.run(["tesseract", "stdin", "stdout", "--psm", "11"],
                           input=out.getvalue(), capture_output=True, check=True).stdout.decode()
    assert re.search(r"Bench\s+Beacon", words, re.I), "Missing friendly label on Canvas"


def main():
    assert shell("getprop", "ro.kernel.qemu") == "1" and shell("getprop", "ro.build.version.sdk") == "33"
    assert "Success" in adb("install", "-r", Path(sys.argv[1]).resolve())
    screens = Path(sys.argv[2]) if len(sys.argv) > 2 else None
    for permission in ("BLUETOOTH_SCAN", "BLUETOOTH_CONNECT", "ACCESS_COARSE_LOCATION", "ACCESS_FINE_LOCATION"):
        shell("pm", "grant", pkg, "android.permission." + permission)
    shell("am", "force-stop", pkg)
    shell("input", "keyevent", "KEYCODE_WAKEUP")
    shell("wm", "dismiss-keyguard")
    launch()
    tap("Home tab")
    tap("Known equipment")
    document = json.loads(FIXTURE.read_text())
    filename = "ddp-portable-" + str(time.time_ns()) + ".json"
    conflict_fixture(filename, document)
    tap("Import registry JSON", scroll=True)
    choose_file(filename)
    assert any("3 exact identities" in n.get("text", "") and "2 marked verified" in n.get("text", "")
               and "Bench Beacon" in n.get("text", "") for n in tree())
    tap("Import")
    query = ("SELECT count(*) FROM asset_identity i JOIN asset a ON a.id=i.asset_id"
             " WHERE a.name='Bench Beacon' AND i.addr IN "
             "('01:EF:BE:01:AC:BE','02:00:00:00:00:A8','02:15:B2:00:00:01')")
    wait_for(lambda: sql(query) == "3")
    # Reopen from the launcher after import so a repeated import also proves persistence.
    wait_for(lambda: any(n.get("text") == "Known equipment" for n in tree()))
    shell("am", "force-stop", pkg)
    launch()
    tap("Home tab")
    tap("Start passive monitoring", scroll=True)
    before = sql("SELECT count(*) FROM observation")
    shell("cmd", "wifi", "start-scan")  # The virtual platform publishes a synthetic observation.
    assert meters()[2] > 0
    assert sql("SELECT count(*) FROM observation") == before
    tap("Registry · all identities", scroll=True)
    tap("verified")
    assert meters()[2] > 0
    tap("Select a radar point")
    wifi = next(n.get("text") for n in tree() if "02:15:B2:00:00:01" in n.get("text", "").upper())
    assert "Bench Beacon" in wifi
    tap(wifi)
    assert any("Bench Beacon" in n.get("text", "") for n in tree())
    tap("Done")
    tap("Stop monitoring")
    tap("Live tab")
    tap("Collection controls", scroll=True)
    tap("BLE survey and imports", prefix=True, scroll=True)
    tap("Start observation")
    a, b = during_scan()
    verify_caption(screens)
    tap("Select a radar point", scroll=True)
    ble = next(n.get("text") for n in tree() if "01:EF:BE:01:AC:BE" in n.get("text", "").upper())
    assert "Bench Beacon" in ble and "Verified" in ble
    tap(ble)
    assert any(n.get("text", "").startswith("Bench Beacon · Bluetooth LE") for n in tree())
    assert any(n.get("text") == "RSSI history" for n in tree())
    tap("Done")
    print("PASS local external import, three exact identities, verified Wi-Fi filter, volatile store,"
          " friendly BLE Canvas caption and selected locator; increasing pre-completion frames", a, b)


if __name__ == "__main__":
    main()
