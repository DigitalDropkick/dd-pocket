"""Required operator workflows. Refuse to install, clear or seed on physical devices."""
import os
from pathlib import Path
import re
import subprocess
import sys

ROOT=Path(__file__).resolve().parents[2]
serial=os.environ.get("ANDROID_SERIAL","")
if not re.fullmatch(r"emulator-[0-9]+",serial):
    raise SystemExit("Set ANDROID_SERIAL to a disposable Android 13 emulator.")
def adb(*args):
    return subprocess.check_output(["adb","-s",serial,*args],text=True,timeout=45).strip()
if adb("shell","getprop","ro.kernel.qemu")!="1" or adb("shell","getprop","ro.build.version.sdk")!="33":
    raise SystemExit("This suite seeds only a disposable API 33 AVD.")
apk=Path(sys.argv[1]).resolve()
pkg="com.digitaldropkick.pocket.internal.debug"
# The tested APK must also have the debug application identity before any install.
sdk=Path(os.environ["ANDROID_HOME"])/"build-tools"/"34.0.0"/"aapt"
badging=subprocess.check_output([str(sdk),"dump","badging",str(apk)],text=True)
assert badging.splitlines()[0].startswith("package: name='"+pkg+"' ")
assert "Success" in adb("install","-r",str(apk))
for path,args in [
    ("tests/e2e/analysis_emulator.py",[apk]),
    ("tests/e2e/operator_context.py",[apk]),
    ("tests/e2e/receiver_outcome.py",[]),
    ("tests/e2e/live_wifi_reentry.py",[]),
    ("tests/mesh_camera_inventory_emulator.py",[apk]),
    ("tests/field_usability_emulator.py",[apk]),
    ("tests/collector_fault_emulator.py",[]),
    ("tests/e2e/pinned_environment.py",[]),
    ("tests/e2e/sync_receipt.py",[]),
    ("tests/e2e/site_profile.py",[]),
    ("tests/e2e/period_export.py",[apk]),
    ("tests/e2e/new_identities.py",[apk]),
    ("tests/e2e/asset_discovery_gui.py",[apk]),
    ("tests/e2e/nearby_locations.py",[apk]),
    ("tests/e2e/location_restart.py",[]),
    ("tests/e2e/location_volume_emulator.py",[apk]),
    ("tests/e2e/gps_location.py",[apk]),
    ("tests/e2e/site_consolidation.py",[apk]),
    ("tests/e2e/signal_waterfall.py",[apk]),
    ("tests/e2e/device_finder.py",[apk]),
    ("tests/e2e/root_cycle_retry.py",[apk]),
    ("tests/e2e/guided_home.py",[apk]),
    ("tests/e2e/guided_home_comparison.py",[apk]),
    ("tests/wifi_roles_emulator.py",[apk,"--stations-only"]),
    ("tests/e2e/beacon_details_emulator.py",[apk]),
]:
    print("RUN",path,flush=True)
    subprocess.run([sys.executable,str(ROOT/path),*map(str,args)],cwd=ROOT,check=True,timeout=720 if path.endswith("field_usability_emulator.py") else 430)
    print("PASS",path,flush=True)
