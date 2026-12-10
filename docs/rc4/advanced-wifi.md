# Advanced Wi-Fi on the OnePlus

**Home → Root Wi-Fi preflight** opens the root-assisted beacon receiver. **Live** continues to use Android's managed Wi-Fi and Bluetooth collectors. An operator can select a point and use **Add to site baseline** on Live without a Termux bridge. A frozen native survey reference still uses the Termux inventory and review tools.

## Operating without internet

**Live** can observe Bluetooth advertisements and nearby Wi-Fi access points with the phone on its own. Enable the corresponding radio and grant its scan permissions. Joining a Wi-Fi network or pairing with the observed devices is unnecessary.

### One passive beacon sweep on the phone

With RC4.28.3 and its matching Termux tools, leave **Wi-Fi enabled**. At an authorized location, choose **Home → Root Wi-Fi listening time → Start Root Wi-Fi survey → Verify and start**. Choose **2 minutes** or **3 minutes** for a twelve-channel sweep. The handset skips alternate-interface discovery and peer probes. A paired iPhone, USB tether, internet service and an associated access point are all optional. SSH and Tailscale through the phone’s Wi-Fi can disconnect during capture.

On RC4.28.4 select **Home → Root Wi-Fi listening time → Custom · set time per channel → Start Root Wi-Fi survey**. Set **Seconds for all channels** and tap **Apply to all channels**, or edit individual channel rows. Enter **0** to skip one. To listen on just one or two channels, apply **0** to all, then enter seconds beside the channels you want. **Review sweep** shows the frequencies, seconds per channel and total. **Verify and start** saves the selection for next time and starts the supervised sweep after preflight.

Each selected channel accepts 5–900 whole seconds. Planned listening is limited to 120 minutes per sweep. Across the twelve supported frequencies, 180 seconds each gives 36 minutes, 300 gives one hour, and 600 gives two hours. Allow extra time to switch channels and reconnect. During a long dwell the phone can hear beacons only on its current channel. Several shorter sweeps revisit the other channels more often.

Home shows the current MHz, elapsed time in an active dwell, completed dwells and verified beacons. The saved result records the requested time, measured listening time from capture readiness, and outcome for each attempted channel with a timing receipt. An interrupted dwell retains valid beacon observations. An unavailable timing or empty channel remains visible for review.

After an upgrade, Home can still show the previous attempt’s alternate-interface error. Tap **Start Root Wi-Fi survey → Verify and start** for a fresh handset check.

The collector records the starting state, obtains the shared radio lock and verifies a separately running local restoration process before switching modes. **Stop and restore Wi-Fi** ends the Home sweep early. The normal completion and cancellation paths attempt restoration immediately. A separate process takes over if the collector exits. For fixed Home presets the deadline is five minutes. Custom schedules use the greater of five minutes or the selected listening time plus two minutes and fifteen seconds per selected channel. The guard then allows 90 seconds for orderly exit and restoration before terminating a stuck owner. The receipt records each measured recovery stage.

| At the start | Required for verified restoration |
| --- | --- |
| Wi-Fi connected with an address | Managed driver, Wi-Fi enabled, association and a usable IP |
| Associated, with no provisioned address | Managed driver, Wi-Fi enabled and association |
| Wi-Fi enabled with no association or address | Managed driver and Wi-Fi enabled |

Android chooses the access point and address on reconnection. An unknown initial state or an unresolved older recovery blocks entry. If the receipt says **unverified**, the saved observations are available for review. On the phone, use **Home → Root Wi-Fi preflight → Emergency Wi-Fi restoration** or run `wifiup` in local Termux. Force-stopping all of Termux can also stop its watchdog.

### Tethered operation

**Advanced Wi-Fi monitor** can collect, save and export a beacon survey during a WAN outage. The capture guard requires two local conditions before changing the driver. Normal Wi-Fi must already be connected with an IP address, and an owned peer must answer through an independent Bluetooth PAN or wired interface. A local peer on that link can answer even when neither device has internet. If there is no gateway on the alternate link, enter the owned peer’s IPv4 address. Without both local conditions, the advanced survey stays blocked.

When a survey ends, times out or is stopped, the collector starts restoring normal managed mode before processing the report. Reconnection can take time. A verified recovery means the driver is back in mode 0 with a managed interface, Android Wi-Fi is enabled, and the phone has associated with an access point and obtained a usable interface address. Android chooses the access point and obtains the address; the receipt does not compare either value with its pre-survey value. If a stage fails verification, partial observations remain available and further monitor runs stay blocked for review.

## Before the first tethered pass

1. With normal Wi-Fi connected, open **Check backend and root**. The app sends the installed Termux helper a read-only request, checks the fingerprint of its executable set and requests current readiness. The screen shows the release name and code from the running APK. The install receipt is also available under **Bridge setup and report folder**.
2. If the direct check is rejected, review Android's **Run commands in Termux** permission and the owner's decision on Termux external-app access. This broader permission is optional. The app explains the setting and leaves it under owner control. [Termux execution policy](https://github.com/termux/termux-app/wiki/RUN_COMMAND-Intent)
3. **USB tether to the Acer.** Leave normal Wi-Fi on. Connect the OnePlus to the Acer with a data cable. On RC4.28.2 tap **Open USB tethering settings** and enable **USB tethering**. On code 38 search for **USB tethering** in Android Settings. Return to Pocket and tap **Check backend and root → Choose and verify owned peer**. Select the USB interface. Confirm the Acer's IPv4 address on that cable and tap **Verify and save**. The new screen can suggest addresses already visible on the wired link. If necessary, `ip -br -4 address` on the Acer shows the tether address. Leave the cable connected through recovery.
4. **Bluetooth tether for portable use.** An already paired phone with a working Bluetooth tether is an alternative. Enable Personal Hotspot on the iPhone and Internet access for that pairing on Android. From Pocket's connection setup choose **Request paired iPhone network**, then **Check backend and root**. Select the PAN interface and verify the iPhone's address on that link. The default route and upstream internet can be unavailable. [iPhone hotspot setup](https://support.apple.com/en-us/111785)
5. **Subsequent sessions.** Pocket remembers one interface and peer. **Root Wi-Fi preflight → Check backend and root → Start beacon survey**, single-channel holds and recurring root slots use that peer. On RC4.28.2 the Home root shortcut also requires it. If the tether address changes, use **Choose and verify owned peer** to update it.

The Bluetooth request lasts up to 16 minutes. If Android cannot supply the transport within 45 seconds, the service releases its request. At least 11 minutes must remain on an app-held PAN request before a survey can start. While idle, use **Release Bluetooth recovery link** to end it early or request it again. After a survey returns verified managed recovery, the app releases its request automatically. An unverified recovery retains the remaining time for local troubleshooting. An independently working wired or PAN path also works without requesting the Bluetooth service.

## Collect and recover

1. Choose the planned listening time. The original options cover two, four, eight or twelve selected channels at five seconds each. RC4.28.2 adds **2 minutes** and **3 minutes** across the same twelve channels, at ten and fifteen seconds per channel. Setup, tuning, peer checks and restoration add to the elapsed time. For one network, open **Live → Around me → Wi-Fi networks and clients → Advertising Wi-Fi**, tap its row, and choose **Listen on this channel**. Single-channel listening offers 15 or 30 seconds, or 1, 2, 3 or 4 minutes. The hold report records actual listening time.
2. Tap **Start beacon survey**, review the managed Wi-Fi interruption and choose **Start authorized survey** only at a site you may survey. The backend rechecks prerequisites and arms the existing independent restoration guard. It verifies the alternate peer again after managed Wi-Fi turns off and before each dwell.
3. Read the current session, listening frequency, completed dwells and available beacon counts. RSSI is reported in dBm when measured. An attempted dwell with no verified beacon is a coverage limitation. **Stop and restore** requests cancellation and keeps partial observations. The 300-second session deadline also requests a stop. The detached guard monitors the original radio owner separately.
4. Keep the alternate link up until the recovery receipt shows **driver**, **Android Wi-Fi**, **association** and **IP** verified. On return to a closed screen, run **Check backend and root** and refresh the session. An unresolved guard or failed stage requires local review before another pass. **Emergency Wi-Fi restoration** invokes the independent `wifiup` path under the shared radio lock. If the GUI or bridge is unavailable, open local Termux and run `wifiup`. A reboot, whole-Termux force-stop, hardware failure or loss of all connectivity can require operator intervention.
5. **Export survey report** creates a local JSON copy in **Termux → DD-Pocket-Reports**. With that folder linked read-only, choose an additional copy in the Android local document picker. The original observations and staged recovery receipt stay in the private Termux survey directory. Registry enrollment, site expectations and frozen reference approvals remain explicit operator actions.

## Compatibility and acceptance

The fixed backend entry point is `dd-pocket-backend monitor` with the expected installed fingerprint. The dashboard uses a separate result callback for inspect, configuration, collection, stop, restore and export. Survey/session state lives in Termux and survives closing the dashboard. The GUI uses the existing `monscan`, `monreport`, shared radio guard and `wifiup`. The separate `monbt` laboratory command checks public HTTPS reachability as part of its connectivity test. Use the graphical beacon survey when operating without internet. The lab BSSIDs are separate from the owned recovery-peer configuration.

The physical acceptance record is in [DEVICE.md](../../DEVICE.md). The product, hashes and test results are in [STATUS.md](../../STATUS.md). Run `python3 tests/advanced_wifi.py` and `bash tests/native-recovery.sh` for the handset and peer paths. On a disposable API 33 emulator run `ANDROID_SERIAL=emulator-PORT python3 tests/advanced_wifi_emulator.py path/to/app-debug.apk` for the Android setup screens. Perform the first handset-only radio test with the operator present and the phone physically accessible. Remote-led or recurring monitoring uses a verified independent link.
