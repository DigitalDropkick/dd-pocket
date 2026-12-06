"""App-requested framework scans and setup UI on an explicit disposable API 33 emulator."""
import re
import time

from live_radar_emulator import enable_live_ui, launch, meters, pkg, shell, sql, tap, values

device = enable_live_ui()
assert shell("getprop", "ro.build.version.sdk") == "33"
assert not shell("pm", "list", "packages", "com.termux"), "This case requires a framework-only emulator"
shell("pm", "grant", pkg, "android.permission.ACCESS_COARSE_LOCATION")
shell("pm", "grant", pkg, "android.permission.ACCESS_FINE_LOCATION")
shell("input", "keyevent", "KEYCODE_WAKEUP")
shell("wm", "dismiss-keyguard")
shell("am", "force-stop", pkg)
launch()
assert device(description="Live tab").wait(timeout=12), "Launcher did not reach Home"
tap("Live tab")
assert device(text="Signal radar").wait(timeout=8), "Live tab did not open the radar"
# Entering Live requests both sources. Wait for its first framework callback before
# using the manual button, whose screen position can move with the first frame.
if not device(textContains="Received ").wait(timeout=2):
    device(scrollable=True).scroll.to(textContains="Received ")
rx, eligible, rendered, filtered = meters()
assert rx >= eligible >= rendered > 0
scan_button = device(text="Scan nearby Wi-Fi")
if not scan_button.exists: device(scrollable=True).scroll.to(text="Scan nearby Wi-Fi")
scan_button.click(timeout=4)
deadline = time.monotonic()+8
while time.monotonic()<deadline:
    seen = " ".join(values())
    if "Last successful scan" not in seen:
        shell("input", "swipe", 550, 1730, 550, 800, 260)
        continue
    if "cooldown" in seen.lower() and re.search(r"[1-9][0-9]* fresh measurements",seen):
        break
    time.sleep(.25)
else:
    raise AssertionError("Managed scan cooldown and fresh-delivery receipt did not appear together")
assert re.search(r"Last successful scan \d\d:\d\d:\d\d", seen), "No framework completion receipt"
tap("Stop monitoring", scroll=True)
# The advanced setup screen must work in the complete absence of Termux.
shell("am", "start", "-n", pkg+"/com.digitaldropkick.pocket.DashboardActivity",
      "--es", "page", "Wi-Fi")
tap("Backend setup", scroll=True)
seen = " ".join(values())
assert "Termux application · Missing" in seen and "Scan nearby Wi-Fi" in seen
print(f"PASS framework-only GUI scan: received {rx}, eligible {eligible}, rendered {rendered}, filtered {filtered}; cooldown and missing-backend setup")

# Force-stop only the disposable test APK between cases, releasing its temporary cooldown.
shell("am", "force-stop", pkg)
launch()
tap("Surveys tab")
tap("Managed Wi-Fi", prefix=True, scroll=True)
device(className="android.widget.Spinner", description="Duration").click(timeout=4)
device(text="30 seconds", className="android.widget.CheckedTextView").click(timeout=4)
tap("Start collection")
end = time.monotonic() + 43
streamed = 0
latest = "SELECT id FROM field_run WHERE sources='Android Wi-Fi' ORDER BY started DESC LIMIT 1"
while time.monotonic() < end:
    state = sql("SELECT state||'|'||measured FROM field_run WHERE id=(" + latest + ")")
    if state.startswith("collecting|"):
        streamed = max(streamed, int(sql("SELECT count(*) FROM observation WHERE category='platform_update' AND sid=(" + latest + ")")))
    if state.startswith("complete|") and int(state.split("|")[1]) > 0 and streamed:
        break
    time.sleep(.5)
else:
    raise AssertionError("The bounded Wi-Fi survey did not stream and complete with measured rows")
print("PASS bounded GUI Wi-Fi survey delivered framework measurements before completion")

def open_scope():
    shell("am", "start", "-n", pkg+"/com.digitaldropkick.pocket.DashboardActivity", "--es", "page", "Wi-Fi")
    tap("Scan nearby Wi-Fi",scroll=True)
    time.sleep(.8)

def health_contains(message):
    for _ in range(8):
        if any(message in s for s in values()):
            return True
        shell("input","swipe",520,1710,520,700,240)
        time.sleep(.2)
    return False

shell("am", "force-stop", pkg)
shell("pm", "revoke", pkg, "android.permission.ACCESS_FINE_LOCATION")
shell("pm", "set-permission-flags", pkg, "android.permission.ACCESS_FINE_LOCATION", "user-fixed")
try:
    open_scope()
    assert health_contains("Precise Location permission required")
finally:
    shell("am", "force-stop", pkg)
    shell("pm", "clear-permission-flags", pkg, "android.permission.ACCESS_FINE_LOCATION", "user-fixed")
    shell("pm", "grant", pkg, "android.permission.ACCESS_FINE_LOCATION")

shell("cmd", "location", "set-location-enabled", "false")
try:
    open_scope()
    assert health_contains("Turn on Android Location")
finally:
    shell("cmd", "location", "set-location-enabled", "true")
    shell("am", "force-stop", pkg)
print("PASS missing precise permission and disabled system Location")
