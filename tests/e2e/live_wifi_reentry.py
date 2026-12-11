"""A warm Home projection must not invalidate a subsequently attached Wi-Fi scan callback."""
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
        if not ui(**summary).wait(timeout=2):
            scroll.scroll.to(**summary, max_swipes=8)
        assert ui(**summary).wait(timeout=20), "Warm Home projection missing"

    verify_home_summary()
    count = sql("SELECT count(*) FROM observation")
    last_reading = None
    for visit in range(2):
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
        reading = ui(textMatches="(?s).*-?[0-9]+ dBm · Fresh · last seen [0-9]+ s ago.*")
        close = ui(resourceId="android:id/button2", textMatches="(?i)^Back to radar$")
        deadline = time.monotonic() + 45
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
            point[0].click(timeout=4)
            if not close.wait(timeout=3):
                continue
            opened += 1
            if reading.wait(timeout=2):
                text = reading.get_text()
                age = re.search(r"last seen ([0-9]+) s ago", text)
                stamp = text.splitlines()[-1]
                if age and int(age[1]) <= 15 and stamp != last_reading:
                    observed = stamp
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
                f"{opened} detail panels, location enabled on the AVD)"
            )
        back.click(timeout=6)
        last_reading = observed
        tap("Home tab")
        verify_home_summary()
    assert sql("SELECT count(*) FROM observation") == count, "Temporary monitoring wrote durable records"
    print("Two warm Home → Live visits rendered framework Wi-Fi measurements; the durable journal stayed unchanged.")


if __name__ == "__main__":
    run()
