# Native survey v0.2.0-dev

## Deployment

From the OnePlus Termux clone on dev, while no radio session is active:

    git pull --ff-only
    bash tests/radio-common.sh
    bash tests/monreport.sh
    bash install.sh --check
    bash install.sh --apply

The parser fixture test is offline and exercises synthetic observations only. Hardware validation of this version is pending.

## Operation

Use FieldKit option 8, confirm authorization, or run:

    monscan --authorized

Normal Wi-Fi is interrupted temporarily. The survey uses the existing advisory radio lock and checked restoration. Stop the session with Ctrl+C before using wifiup; reboot normally if recovery fails. Bluetooth internet is optional and not verified by this operation.

The survey listens for broadcast AP beacons only, for five seconds each on 12 selected non-DFS frequencies, with two seconds of settling per frequency. It does not transmit test frames or collect application traffic. It is not exhaustive channel coverage.

Reports and raw beacon text stay in ~/.local/share/dd-pocket/rf-surveys/ in a unique private directory. Option 9 or monreport regenerates the latest report without changing the radio. JSON includes observations and channel coverage; CSV contains per-BSSID/frequency RSSI summaries. Existing v0.1 data and PCAP directories remain unchanged.

Tune/capture errors are explicitly marked. A channel without valid decoded beacons is not proof that it is empty or that tuning succeeded. Empty SSID observations are not necessarily hidden physical devices. A BSSID can represent a virtual AP, not a unique piece of hardware. RSSI is not distance or proof of physical location. No device is classified as a threat.

## Validation record

v0.1.1 primary hardware path passed December 1, 2026: 67/70/65 beacons (202 total), correct frequencies in decoded PCAPs, zero reported tcpdump kernel drops, and verified managed-mode association with an IP address after restoration. Internet reachability was not tested by recovery. v0.1.1 Bluetooth path and contention behavior on physical hardware remain to be checked separately.

v0.2.0-dev adds the survey engine, report parser, fixture test and menu integration. Source was reviewed and committed; the new fixture test and hardware survey have not yet been executed. Do not promote to main until tested.
