"""Exercise reviewed station snapshots and optional native reports on disposable API 33."""
import argparse
import json
from pathlib import Path
import re
import subprocess
import tempfile
import time

from asset_registry_emulator import choose_file, conflict_fixture, wait_for
from live_radar_emulator import adb, enable_live_ui, launch, pkg, serial, shell, sql


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("apk", type=Path)
    parser.add_argument("--stations-only", action="store_true",
                        help="Exercise the station import and Around me without a Termux provider")
    args = parser.parse_args()
    assert shell("getprop","ro.kernel.qemu")=="1" and shell("getprop","ro.build.version.sdk")=="33"
    assert pkg.endswith(".debug")
    if not args.stations_only:
        assert "DD-Pocket-Reports" in shell("dumpsys","activity","permissions")
    assert "Success" in adb("install","-r",args.apk.resolve())
    ui=enable_live_ui()
    # The provider fixture deliberately leaves the broad Termux bridge disabled.
    deny=ui(resourceId="com.android.permissioncontroller:id/permission_deny_button")
    if deny.exists:deny.click()
    for perm in ("ACCESS_COARSE_LOCATION","ACCESS_FINE_LOCATION","BLUETOOTH_SCAN","BLUETOOTH_CONNECT"):
        shell("pm","grant",pkg,"android.permission."+perm)
    def click(text):
        s={"textMatches":"(?i)"+re.escape(text)}
        if not ui(**s).wait(timeout=2) and ui(scrollable=True).exists:ui(scrollable=True).scroll.to(**s)
        ui(**s).click(timeout=9)
    def go_home():
        shell("input","keyevent","KEYCODE_HOME");shell("am","force-stop",pkg);launch()
        for _ in range(3):
            if ui(description="Home tab").wait(timeout=3):break
            if deny.exists:deny.click()
        assert ui(description="Home tab").wait(timeout=10)
    ap,client="02:00:5e:00:53:01","02:00:5e:00:53:02"
    when="2026-01-01T18:14:00Z"
    inv=dict(schema="dd-pocket-asset-inventory-v1",assets=[],sources=[],conflicts=[],
             station_snapshots=[dict(address=client,bssid=ap,source="Synthetic owned AP",observed=when)])
    def review_inventory(document):
        name = "channel-stations-" + str(time.time_ns()) + ".json"
        conflict_fixture(name, document)
        go_home()
        ui(description="Home tab").click()
        click("Asset coverage")
        click("Review inventory file")
        choose_file(name)
        click("Review selection")
        click("Save reviewed")

    review_inventory(inv)
    wait_for(lambda: when in sql("SELECT row FROM receipt WHERE name='inventory-station-snapshot'"))
    # Older previews have no station field. Their explicit review must retain the last snapshot.
    marker = "Earlier preview " + str(time.time_ns())
    older = dict(schema=inv["schema"], assets=[], sources=[], conflicts=[], run_id=marker)
    review_inventory(older)
    wait_for(lambda: marker in sql("SELECT row FROM receipt WHERE name='inventory-last-review'"))
    go_home()
    if args.stations_only:
        ui(description="Live tab").click()
        click("Wi-Fi networks and clients")
        click("Connected to my AP")
        ui(textContains="AP "+ap.upper()+" · "+when).click(timeout=8)
        assert ui(textContains="Source Synthetic owned AP").wait(timeout=4)
        print("PASS API 33: station-only review, earlier-format re-import, cold start and timestamped Around me evidence.")
        return
    now=int(time.time()*1000)
    sample=dict(first_heard_ms=now-2000,last_heard_ms=now,median_rssi_dbm=-52,samples=6,rssi_samples=6)
    report=dict(schema="dd-pocket-wifi-hold-v1",state="complete",requested_seconds=15,listening_ms=15040,
                listening_frequency_mhz=5765,last_observation_ms=now,observations=[
        dict(**sample,role="advertising_wifi",transmitter=ap,bssid=ap,frame_categories={"beacon":6},
             advertisement={"ssid":"Synthetic setup AP","advertised_primary_channel":149,"security":"RSN element","clues":["WPS vendor element"]}),
        dict(**sample,role="client_heard",transmitter=client,bssid=ap,frame_categories={"data_to_ap":6})])
    path="files/home/DD-Pocket-Reports/wifi-hold-latest.json"
    subprocess.run(["adb","-s",serial,"shell","run-as","com.termux","sh","-c","'cat > "+path+"'"],
                   input=json.dumps(report).encode(),check=True)
    ui(description="Live tab").click();click("Wi-Fi networks and clients")
    ad=ui(textContains="Synthetic setup AP")
    assert ad.wait(timeout=12);ad.click()
    assert ui(textContains="Advertised primary channel · 149").wait(timeout=4)
    assert ui(textContains="WPS vendor element").wait(timeout=4)
    click("Listen on this channel")
    assert ui(text="Start channel hold").wait(timeout=10)
    assert ui(textContains="channel 153").wait(timeout=4)
    ui(description="Listening time").click()
    click("4 minutes")
    assert ui(text="4 minutes").exists
    shell("input","keyevent","KEYCODE_BACK");click("Wi-Fi networks and clients")
    click("Client heard");ui(textStartsWith=client+"\n").click(timeout=12)
    assert ui(textContains="Transmitter median RSSI -52.0 dBm").wait(timeout=4)
    assert ui(textContains="AP station snapshot · "+when).wait(timeout=4)
    click("Back");click("Connected to my AP")
    ui(textContains="AP "+ap.upper()+" · "+when).click(timeout=8)
    assert ui(textContains="Source Synthetic owned AP").wait(timeout=4)
    print("PASS API 33: reviewed station-only import; cold restart; Around me transmitter rows; actual vs advertised channel, security, setup clues; row-to-hold navigation; timestamped AP corroboration. Synthetic RF.")

if __name__=="__main__":
    main()
