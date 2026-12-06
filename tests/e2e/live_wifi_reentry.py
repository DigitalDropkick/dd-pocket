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
    for visit in range(2):
        tap("Live tab")
        assert ui(text="Signal radar").wait(timeout=10)
        # Trigger real framework broadcasts exclusively on the explicitly identified AVD.
        shell("cmd", "wifi", "start-scan")
        meter = ui(textMatches="(?s).*Received [0-9]+.*Eligible [0-9]+.*Rendered [0-9]+.*")
        if not meter.wait(timeout=1):
            ui(scrollable=True).scroll.to(textContains="Received ")
        deadline = time.monotonic() + 22
        while time.monotonic() < deadline:
            if meter.exists:
                text = meter.get_text()
                totals = re.search(r"Received (\d+).*?Eligible (\d+).*?Rendered (\d+)", text, re.S)
                wifi = re.search(r"Android Wi-Fi (\d+)", text)
                if wifi and int(wifi[1]) and totals and int(totals[3]):
                    break
            time.sleep(.3)
        else:
            raise AssertionError("A fresh Android AP did not reach the visible radar after warm Home → Live")
        tap("Home tab")
        assert ui(textMatches="(?is).*sequence [1-9][0-9]*.*").wait(timeout=10)
    assert sql("SELECT count(*) FROM observation") == count, "Temporary monitoring wrote durable records"
    print("Two warm Home → Live visits rendered framework Wi-Fi measurements; the durable journal stayed unchanged.")


if __name__ == "__main__":
    run()
