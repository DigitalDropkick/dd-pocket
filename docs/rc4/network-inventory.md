# RC4.3 · Expanded radar and network evidence

## Reading the radar

Open **Home → Start passive monitoring → Expand radar**, or select **Expand radar** on the Live tab or the bounded Bluetooth observation screen. The enlarged view shares the active screen’s data, source filter, density limit, pause state and five-minute freshness window. A passive session stays in memory. Expansion starts no additional collector.

- Use **+** or pinch to zoom up to 6×. Drag to pan, or tap **Pan** and choose a direction. **Fit** returns to the whole plot. **Back** returns to the same screen.
- A tap within reach of overlapping points opens **Signals at this point**. Pick an exact identity to open its evidence. **Signal list** also works without aiming at a mark and includes points outside a zoomed viewport, up to the active frame’s density limit.
- Turn on **Changes** to show the previous measured strength with a hollow mark. The solid symbol is the newer reading. The list expresses each change in dB and says *stronger* or *weaker*. A change of at least 3 dB between two fresh readings of the same exact identity is shown for up to ten seconds. The mark clears when the identity leaves the frame. Only measurements seen while the switch is on can produce a mark.
- Closer to the center means stronger received power in dBm. The angle is a stable drawing position. Phone orientation, shielding and reflections can all change the reading. There is no measured bearing or distance.
- Give Android the normal nearby-device and location permissions for the desired sources. On Android 13, passive BLE needs a scanner providing callbacks and Wi-Fi needs platform updates. A formal survey can supply observations directly. Empty sources remain visible as unavailable or waiting in the parent screen.

These screenshots use synthetic observations on an Android 13 emulator at 130% text size. [Expanded portrait](network/expanded-radar.png) · [Overlapping points](network/overlap-picker.png) · [Recent strength change](network/signal-change.png) · [Landscape](network/expanded-radar-landscape.png)

## Recording equipment and AP evidence

Go to **Home → Known equipment**. From an asset card, tap an interface to see its role, exact MAC, recorded IP, any reported hostname, scope, confirmation time and supporting note. Use **Add a network interface** for an individually confirmed client. Several interfaces can belong to one asset. A private Wi-Fi address can change, particularly across network scopes.

**Import registry JSON** accepts existing v1 radio registries, v2 registries with separate network-client roles, and external owner lists in either version. A v2 owner list adds a `network_clients` array to an entry in `devices`. Each interface carries an address, label, medium, confidence, evidence and explicit approval. `recorded_ip`, `network`, `expected_band` and `hostname` are optional. Use the exact original source and asset IDs for external updates. The emulator test includes a synthetic example of the normalized v2 registry. Imports use the existing transactional conflict checks. A conflicting claim leaves the whole registry as it was. A registry containing LAN roles exports as v2. Radio-only registries still export as v1.

**Known equipment → Network evidence → Record AP client list** accepts a local snapshot of one owned AP. Record the site, AP, optional SSID scope, timestamp with offset, and completeness. Type one client per line, in the order `MAC, state, optional band, optional IP, optional AP RSSI in dBm`. States are `associated`, `wired`, `dhcp`, `offline` and `unknown`. A wired row must come from a source that can actually distinguish a wired connection. A DHCP lease alone does not establish association. The local file picker also accepts this format.

```json
{
  "schema": "dd-pocket-ap-clients-v1",
  "source_kind": "ap_client_list",
  "site": "Bench",
  "ap": "Lab AP",
  "ssid": "Bench",
  "observed_at": "2025-04-01T09:00:00Z",
  "complete": true,
  "clients": [
    {"client_mac": "02:00:00:AB:00:01", "state": "associated", "band": "5 GHz", "ip": "192.0.2.21"}
  ]
}
```

**Who was connected? · AP reports** opens from a saved AP reading, Pocket Live or Sweep. Enter the optional `bssid` only when your controller explicitly lists the radio on which those clients were associated. Leave it blank for site-wide lists. The lookup requires the exact BSSID, consistent reported bands and a dated, checksummed local file. Choose the correct site and date. Separate snapshots can disagree. A missing list leaves membership unknown.

For a station list from one authorized radio, this example adds the optional fields to the previous format. Both byte totals are cumulative, in the AP's direction. Use a nonsecret label for the continuous counter interval, replacing it whenever counters reset or the association changes.

```json
{
  "schema": "dd-pocket-ap-clients-v1",
  "source_kind": "ap_client_list",
  "site": "Bench",
  "ap": "Lab AP",
  "bssid": "02:00:5E:00:53:01",
  "ssid": "Bench",
  "observed_at": "2026-01-01T10:00:08Z",
  "complete": true,
  "clients": [
    {"client_mac":"02:00:5E:00:53:02","state":"associated","band":"5 GHz",
     "rssi_dbm":-53,"counter_epoch":"bench-a","ap_tx_bytes":1000100,"ap_rx_bytes":500}
  ]
}
```

Only associated clients can have AP RSSI or byte counters. Two dated complete imports in the same scope with a matching counter interval can show a difference and an average over elapsed time. The file picker accepts these optional counter fields. The manual form supports AP RSSI. Counter decreases, new associations and incomplete lists withhold the rate. Counters do not identify services, application content, or actual Internet throughput. Channel utilization measures busy airtime, including other devices. Do not add together repeating BSS load reports. An explicit Wi-Fi Alliance MBO restriction describes a broadcast at the measurement time. Otherwise the ability to join remains unknown.

An associated or wired client lacking an exact verified, approved interface receives a review flag. Offline records and unknown connection states stay separately labeled. A dated partial list can identify clients it contains. Absence from that list carries no departure claim. The comparison uses the latest earlier complete snapshot with the same site, AP and SSID scope. Two different snapshots at that same earlier instant make the comparison ambiguous. Ownership comes from the current local registry, while association evidence comes from the dated snapshot. Access to any system would require separate evidence.

**Import local AP list or Wi-Fi review** also opens the private Acer signal review (`private-home-review-v1`). It displays verified frequencies, missing reference coverage, source survey, sample counts, and local average and peak dBm. The summary counts BSSIDs meeting a same-band home average, additional peak-only BSSIDs, and identities meeting a comparator in more than one survey. The app validates the totals and comparison flags against the supplied measurements. This milestone uses operator-supplied AP lists and a computed Wi-Fi review. Live comparison against a frozen home policy remains a separate milestone. Review clues carry no automatic ownership, network-access or threat decision.

The interface and report examples use documentation-range addresses and synthetic measurements. [Network interface](network/network-interface.png) · [AP list comparison](network/ap-comparison.png) · [Survey coverage](network/wifi-coverage.png)

## Physical acceptance and recovery

1. Save any active survey. Keep the current signed APK, a registry export and local survey exports. Install the owner-signed code 7 APK over the existing package with Android’s normal in-place update.
2. Open passive monitoring. Expand, rotate once, try **+**, **Pan** and **Fit**, and select a crowded group. Walk a few steps with an owned advertiser nearby. Confirm the text, touch targets and change marks work for you on the OnePlus. Open its locator and check that the measured power and timestamps continue to advance.
3. Import the private LAN registry using **Known equipment → Import registry JSON**. Reopen one multi-interface asset and compare each interface to the owner record. Import a dated snapshot from each owned AP separately and verify its scope. Keep one later collection for a held-out comparison before approving any new reference.
4. If a check fails, stop the affected view and save any active surveys. Android code 6 and code 7 both use SQLite schema 5. After installation the data-preserving software rollback is an owner-signed forward repair with a higher version code and support for v2 client records. Keep the older signed kit as a reference. Uninstalling or clearing app storage removes protected history.

To reproduce the UI acceptance test on a disposable Android 13 emulator, install the Python test helpers used by the existing radar suite. Build the debug APK with `:app:assembleDebug` and select only the disposable serial.

```bash
ANDROID_SERIAL=emulator-5554 python3 tests/expanded_radar_emulator.py \
    android/app/build/outputs/apk/debug/app-debug.apk --screens /tmp/dd-pocket-synthetic-screens
```

The controlled collision uses injected synthetic journal rows. The passive test separately requests a platform scan on the emulator, opens the live point and checks protected journal counts. Physical RF reception, screen legibility and navigation while walking require OnePlus acceptance.

The signing command, exact product commit, digest and acceptance record are in [STATUS.md](../../STATUS.md).
