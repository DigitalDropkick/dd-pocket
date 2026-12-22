"""A warm Home projection must not invalidate a subsequently attached Wi-Fi scan callback."""
from collections import Counter
import json
from pathlib import Path
import re
import sys
import time

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from live_radar_emulator import enable_live_ui, launch, pkg, shell, sql, tap


def run():
    ui = enable_live_ui()  # Refuses a physical device before touching settings.
    assert shell("getprop", "ro.build.version.sdk") == "33" and pkg.endswith(".debug")
    # A freshly provisioned AVD can have Location or Wi-Fi disabled. A granted
    # location permission alone cannot make platform scan results available.
    shell("cmd", "location", "set-location-enabled", "true", "--user", "0")
    shell("cmd", "wifi", "set-wifi-enabled", "enabled")
    assert shell("cmd", "location", "is-location-enabled", "--user", "0") == "true"
    ready_by = time.monotonic() + 15
    while "Wifi is enabled" not in shell("cmd", "wifi", "status"):
        if time.monotonic() >= ready_by:
            raise AssertionError("AVD Wi-Fi unavailable")
        time.sleep(.25)
    assert sql("SELECT count(*) FROM field_run WHERE ended IS NULL") == "0"
    for name in ("ACCESS_COARSE_LOCATION", "ACCESS_FINE_LOCATION"):
        shell("pm", "grant", pkg, "android.permission." + name)
    shell("am", "force-stop", pkg)
    shell("input", "keyevent", "KEYCODE_WAKEUP")
    shell("wm", "dismiss-keyguard")
    launch()
    def verify_home_summary():
        assert ui(description="Home tab").wait(timeout=15), "Launcher did not reach Pocket Home"
        overview = {"textMatches": "(?is)^Environmental overview$"}
        scroll = ui(scrollable=True, className="android.widget.ScrollView")
        if not ui(**overview).exists:
            assert scroll.scroll.to(**overview, max_swipes=8), "Home overview could not be reached"
        summary = {"textMatches": "(?is).*sequence [1-9][0-9]*.*"}
        # If the initial scroll finishes before the projection, the new row
        # can be above the viewport. Waiting on that screen alone cannot see it.
        until = time.monotonic() + 22
        while not ui(**summary).wait(timeout=2):
            if time.monotonic() >= until:
                raise AssertionError("Warm Home projection missing after scrolling")
            scroll.scroll.to(**summary, max_swipes=8)

    verify_home_summary()
    count = sql("SELECT count(*) FROM observation")
    last_reading = 0
    for visit in range(2):
        visit_start = int(shell("date", "+%s%3N"))
        tap("Live tab")
        # The Overview/Radar navigation row may be outside the viewport while the radar is open.
        radar = ui(textMatches="(?i)^Expand radar$")
        scroll = ui(scrollable=True, className="android.widget.ScrollView")
        if not radar.wait(timeout=2):
            scroll.scroll.to(textMatches="(?i)^Expand radar$")
        assert radar.wait(timeout=8), "Home did not open the Live radar workspace"
        # The radar stays in the same activity. Expanding it keeps the target
        # stationary in the viewport while Android delivers asynchronous scans.
        radar.click()
        back = ui(textMatches="(?i)^Back$")
        assert back.wait(timeout=8), "Expanded radar did not open"
        point = ui(descriptionStartsWith="Radar point · Android Wi-Fi · ")
        reading = ui(textContains=" dBm · Fresh · last seen ")
        raw = ui(textMatches="(?i)^Raw observation$")
        original = ui(resourceId="android:id/button3", textMatches="(?i)^Original JSON$")
        close = ui(resourceId="android:id/button2", textMatches="(?i)^Back to radar$")
        deadline = time.monotonic() + 105
        rejected = Counter()
        next_request = 0
        requests = 0
        opened = 0
        observed = None
        while time.monotonic() < deadline:
            if time.monotonic() >= next_request:
                shell("cmd", "wifi", "start-scan")
                requests += 1
                next_request = time.monotonic() + 12
            if not point.wait(timeout=1):
                continue
            chosen = point[0]
            address = chosen.info["contentDescription"].split(" · ", 3)[2]
            chosen.click(timeout=4)
            # A prior Sweep can leave a BLE point under the framework AP.
            # Follow the normal chooser without accepting an adjacent reading.
            if not close.wait(timeout=1) and ui(text="Signals at this point").wait(timeout=2):
                item = ui(resourceId="android:id/text1",
                          textMatches="(?s)^" + re.escape(address) + " · .*Android Wi-Fi · .*")
                assert item.wait(timeout=4), "Selected Wi-Fi point missing from overlap chooser"
                item.click(timeout=4)
                print("Selected matching Wi-Fi point from overlapping signals.", flush=True)
            if not close.wait(timeout=3):
                continue
            opened += 1
            # On a loaded AVD a single accessibility wait can outlast the
            # original 15 s threshold. Check latency at Android delivery, then
            # verify the actual temporary frame behind this visible detail.
            if reading.wait(timeout=5):
                header = reading.get_text()
                display = re.match(r"(-?[0-9]+) dBm · Fresh · last seen ([0-9]+) s ago", header)
                assert display and int(display[2]) <= 90, "Invalid managed Wi-Fi freshness label"
                raw.click(timeout=8)
                original.click(timeout=8)
                value = json.loads(ui(textStartsWith="{").get_text(timeout=8))
                ui(resourceId="android:id/button1", textMatches="(?i)^Done$").click(timeout=8)
                assert value["src"] == "Android Wi-Fi" and value["saved_frame"] is False
                assert value["addr"] == address, "Radar opened a different address"
                assert int(display[1]) == value["rssi"], "Selected radar measurement changed"
                session = re.fullmatch(r"awareness-([0-9]+)", value["session"])
                stamp = value["at"]
                if value["class"] != "platform_update":
                    rejected["cached"] += 1
                elif not session or not visit_start <= int(session[1]) <= stamp or stamp <= last_reading:
                    rejected["previous visit"] += 1
                elif not (0 <= value["read_ms"] - stamp <= 15_000 and value["callback_ms"] > 0):
                    rejected["late callback"] += 1
                else:
                    observed = stamp
                    print(f"Visit {visit + 1} · framework read lag {value['read_ms'] - stamp} ms, "
                          f"detail age {display[2]} s", flush=True)
            else:
                rejected["no fresh label"] += 1
            close.click(timeout=6)
            if observed is not None:
                break
            time.sleep(.5)
        if observed is None:
            scans = shell("cmd", "wifi", "list-scan-results")
            aps = len(re.findall(r"(?im)^\s*(?:[0-9a-f]{2}:){5}[0-9a-f]{2}\s", scans))
            raise AssertionError(
                f"Live visit {visit + 1}: no new measured radar point "
                f"({requests} framework scan requests, {aps} framework APs, "
                f"{opened} detail panels, reasons {dict(rejected)}, location enabled on the AVD)"
            )
        back.click(timeout=6)
        last_reading = observed
        tap("Home tab")
        verify_home_summary()
    assert sql("SELECT count(*) FROM observation") == count, "Temporary monitoring wrote durable records"
    print("Two warm Home → Live visits rendered framework Wi-Fi measurements; the durable journal stayed unchanged.")


if __name__ == "__main__":
    run()
