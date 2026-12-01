# OnePlus 9 device record

The dedicated OnePlus is the physical validation target. The Acer is the development host. This record distinguishes the documented configuration from a fresh inspection. No connection to the phone was made during the 2026-12-01 repository discovery.

## Target and historical evidence

| Item | Documented configuration | Current evidence |
| --- | --- | --- |
| Hardware and OS | OnePlus 9 LE2115, ARM64, Qualcomm wireless, PixelExperience Android 13. The Acer project instructions specify kernel `5.4.243-qgki-X`, Magisk root and enforcing SELinux. | Project description and Acer instructions. Current build, kernel, root grant and SELinux state await a device check. [Repository README](README.md) |
| Termux and radio | Native Termux utilities use `wlan0`. On the documented driver, global `con_mode` 0 is managed operation and 4 is monitor reception. Bluetooth PAN through an external phone was used for independent connectivity. | Installed backend revision, current association and an independent recovery path are unknown. |
| Android apps | The builds use `com.digitaldropkick.pocket` (0.4.0), `com.digitaldropkick.pocket.preview` (0.4.1), and `com.digitaldropkick.pocket.dashboard` (0.5.0 preview). | Current installed versions and signer compatibility need operator confirmation. The dashboard and backend ship separately. [Android notes](https://github.com/DigitalDropkick/dd-pocket/blob/5c255b4f9ebc5873705b4155f2d9870c777520e5/android/README.md) |
| Remote access | Tailscale may be available. | Phone reachability, Termux SSH service, account, port and trusted host key are unverified. No remote session has been authorized by this discovery. |

The backend source places the SQLite inventory, frozen references and native survey reports under `~/.local/share/dd-pocket/`, lab beacon captures under `~/fieldcaptures/` and private lab configuration at `~/.config/dd-pocket/lab.conf`. Preserve these across upgrades. These paths come from source, independent of what is on the device.

**Earlier OnePlus results reported in the repository**

- The 0.1.0 lab path produced three readable captures with 201 scoped beacons. The later 0.1.1 primary path recorded 202 beacons, the expected frequencies and zero reported kernel drops, then verified managed association and an IP address. The recovery check did not test internet reachability. [0.1.0 record](docs/reliability-0.1.1.md) · [0.1.1 record](docs/native-survey-0.2.md)
- The first documented native survey saw 66 AP/frequency pairs and verified beacons on 11 of 12 selected frequencies. Normal association and an IP were reported afterward. A later 55-observation import was compared with that first survey. The combined menu and automatic import workflow still needs its own physical run. [Inventory and site history](docs/inventory-0.3.md)
- The Android notes record one complete 0.4.0 BLE export from the OnePlus. The 0.4.1 and 0.5 CI builds have separate evidence. Their BLE behavior, dashboard return flow, report destination and update compatibility on this phone are open. [Collector history](https://github.com/DigitalDropkick/dd-pocket/blob/5c255b4f9ebc5873705b4155f2d9870c777520e5/android/README.md) · [Build evidence](STATUS.md)

## Proposed first device check

Addam can run this in an ordinary local Termux session if he wants to verify the target. The block reads five system properties or values and checks for named executables. It does not run a DD Pocket command. Record only target match, OS/kernel versions, SELinux status and present/missing tool names. An unavailable value is a valid result.

```sh
getprop ro.product.model
getprop ro.build.version.release
getprop ro.product.cpu.abi
uname -r
getenforce
for tool in monpcap monobserve monbaseline moninventory monreport monscan fieldkit wifiup python jq iw tcpdump timeout flock
do
    if command -v "$tool" >/dev/null 2>&1
    then
        printf '%s present\n' "$tool"
    else
        printf '%s missing\n' "$tool"
    fi
done
```

Use Android Settings → Apps to read the version of a named DD Pocket package if needed. Command presence alone leaves the installed backend revision unknown. A later approved comparison can check hashes of these specific utility files against the reviewed commit and report match, different or missing.

**Remote alternative.** Use the same block in one unprivileged Termux session only if Addam authorizes the endpoint, user, port and command scope for that session, and an existing SSH service and trusted host key are confirmed. Use `StrictHostKeyChecking=yes`, `BatchMode=yes`, `ConnectTimeout=5` and agent forwarding disabled. If that path is unavailable, use the local check. This scope excludes peer discovery, SSH setup, root, radio commands, lab configuration, captures, inventories and app installation.

## Later physical acceptance

1. **Offline parser first.** Start with a synthetic fixture in Termux. If Addam later selects an owned lab capture, compare locally with an independent decoder. Keep identifiers and source bytes on the phone. Report the commit, format, aggregate agreement and any mismatch.
2. **Live observation and recovery.** Arrange an operator at the phone, start on the expected managed network and verify a recovery path independent of the Wi-Fi being tested. Under separate approval, use the existing shared lock and bounded observation of the configured owned AP. Confirm the requested frequency had matching frames and the aggregate report completed. After exit verify lock release, mode 0, Wi-Fi enabled, managed association to the expected network and a usable IP. Report each check as pass, fail or unknown.
3. **Know what recovery proves.** The helper actively enables Wi-Fi and accepts any associated SSID with a global interface address. The operator must check the expected network locally. If recovery fails, stop the exercise and use the existing local recovery procedure with Addam present. Physical lock contention, Bluetooth PAN continuity and internet reachability each need their own observation. [Recovery implementation](scripts/dd-pocket-radio-common) · [Recovery procedure](docs/reliability-0.1.1.md)
4. **Dashboard and upgrades.** Verify the copy path, safe report destination and return from the collector with an approved build and synthetic data. Rehearse a same-signer upgrade in a disposable installation before touching a working preview. [Acceptance criteria](PLANS.md)
