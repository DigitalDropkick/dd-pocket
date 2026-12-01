# DD Pocket 0.1.1 development validation

The 0.1.0 repository-managed monlab baseline passed on OnePlus 9 LE2115 on December 1, 2026: 66 / 70 / 65 scoped beacon frames (201 total), three readable radiotap PCAP files, no tcpdump kernel drops, and mode 0 / managed interface after recovery. Immediate reassociation was not shown.

## Changes

- Shared advisory flock lock for monitor utilities, wifiup and installer apply. This protects cooperating DD Pocket processes, not arbitrary root commands.
- Recovery checks driver mode, Android Wi-Fi enable status, managed interface, SSID and global interface IP. Internet reachability is not tested; Bluetooth may be a separate default route.
- monlab checks capture status and a decoded sample against its configured target and frequency. monbt checks capture result and concurrent HTTPS probe errors.
- DD branding in the menu; existing data directories and private lab configuration are retained.

## Deployment and validation

From normal Termux, while Wi-Fi is connected and no capture is active:

    command -v flock || pkg install util-linux
    git pull --ff-only
    bash tests/radio-common.sh
    bash install.sh --check
    bash install.sh --apply

The mock suite runs without root or physical radio changes. It passed in a Linux test environment against the same helper and test file bytes. Hardware integration has not yet been validated.

Then run wifiup, and confirm the recovery verification message. With the authorized test router available, run monlab and confirm all three captures, their expected frequency and target, and recovery verification. Test monbt separately when Bluetooth PAN is connected.

If a radio operation is active, stop it first; wifiup refuses to race an active cooperating session. A bounded background capture may still hold the lock until it exits. If restoration does not work, reboot normally. Forced termination or kernel failure may prevent cleanup.

The installer backs up previous binaries. No private configuration, captures or operational logs should be committed. Keep main unchanged until hardware validation is complete.
