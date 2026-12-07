"""A warm Home projection must not invalidate a subsequently attached Wi-Fi scan callback."""
from pathlib import Path
import re
import sys
import time

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from live_radar_emulator import enable_live_ui, launch, pkg, shell, sql, tap


def run():
    ui = enable_live_ui()
    assert shell("getprop", "ro.build.version.sdk") == "33" and pkg.endswith(".debug")
    assert sql("SELECT count(*) FROM field_run WHERE ended IS NULL") == "0"
    for name in ("ACCESS_COARSE_LOCATION", "ACCESS_FINE_LOCATION"):
        shell("pm", "grant", pkg, "android.permission." + name)
    shell("am", "force-stop", pkg)
    shell("input", "keyevent", "KEYCODE_WAKEUP")
    shell("wm", "dismiss-keyguard")
    launch()
    assert ui(textMatches="(?is).*sequence [1-9][0-9]*.*").wait(timeout=20), "Warm Home projection missing"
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
        # Trigger real framework broadcasts exclusively on the explicitly identified AVD.
        shell("cmd", "wifi", "start-scan")
        # Check the actual rendered and tappable signal, including its dated source evidence.
        # The diagnostic counter can be below the radar and outside the accessibility viewport.
        point = ui(descriptionStartsWith="Radar point · Android Wi-Fi · ")
        reading = ui(textMatches="(?s).*-?[0-9]+ dBm · Fresh · last seen [0-9]+ s ago.*")
        deadline = time.monotonic() + 35
        observed = None
        while time.monotonic() < deadline:
            if not point.wait(timeout=1):
                scroll.scroll.to(descriptionStartsWith="Radar point · Android Wi-Fi · ")
                continue
            point[0].click(timeout=4)
            if reading.wait(timeout=4):
                text = reading.get_text()
                age = re.search(r"last seen ([0-9]+) s ago", text)
                stamp = text.splitlines()[-1]
                if age and int(age[1]) <= 15 and stamp != last_reading:
                    observed = stamp
            ui(resourceId="android:id/button2", textMatches="(?i)^Back to radar$").click(timeout=6)
            if observed is not None:
                break
            time.sleep(.5)
        assert observed is not None, "A newly dated framework Wi-Fi reading did not reach a tappable radar point"
        last_reading = observed
        tap("Home tab")
        assert ui(textMatches="(?is).*sequence [1-9][0-9]*.*").wait(timeout=10)
    assert sql("SELECT count(*) FROM observation") == count, "Temporary monitoring wrote durable records"
    print("Two warm Home → Live visits rendered framework Wi-Fi measurements; the durable journal stayed unchanged.")


if __name__ == "__main__":
    run()
