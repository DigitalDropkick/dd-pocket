"""App-requested framework scans and setup UI on an explicit disposable API 33 emulator."""
import re

from live_radar_emulator import enable_live_ui, launch, meters, pkg, shell, tap, values

enable_live_ui()
assert shell("getprop", "ro.build.version.sdk") == "33"
assert not shell("pm", "list", "packages", "com.termux"), "This case requires a framework-only emulator"
shell("pm", "grant", pkg, "android.permission.ACCESS_COARSE_LOCATION")
shell("pm", "grant", pkg, "android.permission.ACCESS_FINE_LOCATION")
shell("input", "keyevent", "KEYCODE_WAKEUP")
shell("wm", "dismiss-keyguard")
launch()
tap("Live tab")
tap("Scan nearby Wi-Fi")
rx, eligible, rendered, filtered = meters()
assert rx >= eligible >= rendered > 0
tap("Scan nearby Wi-Fi")
seen = " ".join(values())
if "Last successful scan" not in seen:
    shell("input", "swipe", 550, 1730, 550, 800, 260)
    seen = " ".join(values())
assert re.search(r"Last successful scan \d\d:\d\d:\d\d", seen), "No framework completion receipt"
assert "cooldown" in seen.lower() and re.search(r"[1-9][0-9]* fresh measurements", seen)
tap("Stop monitoring", scroll=True)
# The advanced setup screen must work in the complete absence of Termux.
shell("am", "start", "-n", pkg+"/com.digitaldropkick.pocket.DashboardActivity",
      "--es", "page", "Wi-Fi")
tap("Backend setup", scroll=True)
seen = " ".join(values())
assert "Termux application · Missing" in seen and "Scan nearby Wi-Fi" in seen
print(f"PASS framework-only GUI scan: received {rx}, eligible {eligible}, rendered {rendered}, filtered {filtered}; cooldown and missing-backend setup")
