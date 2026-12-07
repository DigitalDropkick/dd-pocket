# Owner equipment and place history

RC4.21 introduced authenticated host interface records in the equipment registry. The OnePlus now runs owner-signed RC4.21.1, code 26, using `com.digitaldropkick.pocket.internal` and schema 13. The retained code 25 APK and its verified registry export are the preceding handset checkpoint.

## Daily workflow

1. Open **Home → Asset coverage**. The **Known equipment → Asset coverage and site sightings** route also works. **Review inventory file** opens the local Android document picker. Select the private `registry-preview.json`, tick the individual interfaces you recognize, review the count, and choose **Save reviewed**. Leaving every box clear saves only the evidence summary. Later imports preserve previous evidence for existing assignments.
2. For your own Apple or Roku equipment use **Add Apple or Roku**. Record each address under the label shown on the device. Use the per-network address with its SSID for client comparisons. An Apple hardware Bluetooth address and an existing Bluetooth pairing are stored under their own roles. No radar label is created from an untyped pairing or a controller record. Apple describes per-network address behavior and the fixed and rotating options in its support guide. [Apple private Wi-Fi addresses](https://support.apple.com/en-us/102509)
3. At a location, open **Live** with the desired passive receivers. Enable persistent recording if you need collection through navigation. Go to **Asset coverage and site sightings → Choose site**. Create a profile through **Baseline Manager** if needed. **Compare current signals with this place** lists identities new to saved visits first. **Save current visit** remembers the fresh measured identities under that profile. Imports with an identical site label can show earlier owner-attributed surveys. Saved-visit timestamps stay with the original site reference ID through a rename.
4. **Site sightings** shows recurrence and last measurement. Repeated taps cannot create a second visit from the same measurement. A gap of at least 30 minutes between recorded sightings of an identity starts another visit window. This grouping measures repeated observations. It does not establish that anyone left a location. **Baseline Manager** separately controls approved expectations and revisions. The existing **Live → identity filter → verified / familiar / unclassified** controls remain available.
5. For an accessory, use **Home → Known equipment → Identify an Easy-Switch slot**. Choose or name the asset, choose the slot and collect selected-slot, alternate-slot and return windows. Each lasts 30 seconds. Keep the OnePlus stationary and use existing pairings. **Select signal to graph** follows one exact advertising address during a window. **Review changes → Repeat cycle** retains the exact candidate tally for this enrollment. A verified assignment still requires an independent evidence note. A keyboard may send no observable advertising packets while connected.
6. **Evidence and conflicts** lists dated sources and unresolved claims. A disputed, existing client-only equipment assignment to an observed AP BSSID can be retired explicitly. **Undo last import** reverses the latest batch or retirement after checking that the affected rows still match the recorded state. Later edits stop the entire undo. Unaffected records and original measurements remain available.

## Collect again from the Acer

Use an owner-only directory outside the checkout. The configuration contains only explicitly authorized hosts. Each remote entry binds a Tailscale stable peer ID to an existing SSH destination and expected hostnames. The launcher validates the effective SSH hostname against the current peer information and uses strict SSH host verification. The local collector uses the operating system Python interpreter so distribution-provided D-Bus bindings are available. A blocked host records the last successful source time and its current error. A dry run lists the approved targets without opening SSH sessions.

```bash
cd /home/astro/Projects/dd-pocket-asset-discovery
inventory_root="$HOME/.local/share/dd-pocket-analysis/rc421-inventory"
python3 tools/asset_inventory/inventory.py --config "$inventory_root/config.json" --output "$inventory_root" --dry-run
python3 tools/asset_inventory/inventory.py --config "$inventory_root/config.json" --output "$inventory_root" --all
python3 tools/asset_inventory/inventory.py --config "$inventory_root/config.json" --output "$inventory_root" --host acer
python3 tools/asset_inventory/inventory.py --config "$inventory_root/config.json" --output "$inventory_root" --all --incremental-hours 6
run=$(cat "$inventory_root/latest")
(cd "$inventory_root/runs/$run" && sha256sum --quiet -c SHA256SUMS)
```

A configuration for a local-only trial can be as small as the following. Use the actual hostname of your own development machine.

```json
{"hosts":{"bench":{"platform":"local","label":"Bench","hostnames":["bench"]}}}
```

Supported platforms are `local`, `linux`, `windows`, `appliance` and `android`. For remote platforms supply `destination`, `hostnames` and `peer_id`. Optional `port`, `known_hosts` and `identity_file` refer to existing approved SSH configuration. `asset_id` binds an existing physical asset by registry ID. `scope_asset_ids` limits existing equipment imported for review. Supply source paths with `pocket_source`, `owner_registry`, `site_surveys`, `site_wifi_summaries` and `infrastructure`. Infrastructure rows use a source and observation time. FortiGate input uses the internal-interface DHCP lease and ARP tables. For an authorized AP station-list JSON use format `stations` and rows with `address` (client), `bssid` (AP), optional `ip` and `hostname`. Read-only station snapshots must come from the AP. DHCP and ARP establish different facts.

The Windows fallback runs in the signed-in owner's desktop session. Transfer only the reviewed source script, run the following in Windows PowerShell and copy the output privately to the Acer. Supply its path to the configured host import. Windows endpoint records may survive disconnection. The paired-device selector and local PnP metadata preserve their separate origins. [Microsoft paired BLE selector](https://learn.microsoft.com/en-us/uwp/api/windows.devices.bluetooth.bluetoothledevice.getdeviceselectorfrompairingstate)

```powershell
& .\windows.ps1 | Out-File -Encoding utf8 "$env:USERPROFILE\dd-pocket-host.json"
```

```bash
python3 tools/asset_inventory/inventory.py --config "$inventory_root/config.json" --output "$inventory_root" --host maindell --import-host "maindell=$inventory_root/sources/windows-owner.json"
```

Linux reads kernel interface facts, cached neighbors, associated BSSID, BlueZ controller properties and existing paired, bonded or connected device records. A remote device address with unknown transport remains a host pairing. Service UUIDs and names are clues. No key store access, Bluetooth discovery, service discovery, pairing or radio operation is required. The portable QNAP and Android paths report narrower coverage. Android may mask its own interface address. [BlueZ Device1 properties](https://github.com/bluez/bluez/blob/master/doc/org.bluez.Device.rst)

For owner-operated FortiGate collection use `execute dhcp lease-list` and `get system arp` in an existing admin session. Store the local interface rows privately. A lease can outlast association. [Fortinet DHCP monitor](https://docs.fortinet.com/document/fortigate/8.0.0/administration-guide/038214/dhcp-monitor)

## Evidence, storage and release

The export indexer reads selected local ZIP members in place, verifies their SHA-256 against the embedded manifest and emits selected fields. It rejects mismatched checksums and duplicate member names. It preserves original timestamps and measurement categories. It can join separately checksummed Android session archives by original source and record key. RF observations, allocated client addresses, Ethernet, access-point BSSIDs, local controllers and peer pairings remain distinct. A site receives observations only from an explicitly attributed survey or operator-saved fresh view. A vehicle survey has no implicit home attribution.

```bash
(umask 077; python3 tools/asset_inventory/pocket_source.py /path/to/owner-export.zip --session-dir /path/to/local-surveys > "$inventory_root/sources/new-index.tmp" && mv "$inventory_root/sources/new-index.tmp" "$inventory_root/sources/pocket.json")
```

Each successful refresh publishes an immutable run directory and replaces the local `latest` pointer. Inspect `collection-report.md`, `hosts.json`, `identity-candidates.json`, `conflicts.json`, `changes.json` and `site-visits.json` before transferring the private preview to the handset. Direct host reads and operator imports carry their own timestamps. Raw acquisition remains separate from assignment. The launcher never installs an APK, changes configuration, or writes a registry on the phone.

The signed checkpoint reads existing v1 and v2 registry files. RC4.21 also reads and writes registry v3 when a host-only Bluetooth role is present. Legacy-only exports retain their original format. No database migration is required. Private inventory receipts are excluded from ordinary health snapshots. Analysis exports require the explicit private registry/context selection to include those receipts. See the rollback record for in-place recovery.

Remaining physical tests use the owner-signed handset, one keyboard, one mouse and an independently verifiable slot choice. Verify the exact file via SAF, select two known interfaces, compare two distinctly named sites, cold-reopen, export and undo. Record whether each peripheral actually advertises on each slot. Current receiver evidence does not establish a count of all physical devices at a location.

## RC4.21.1 identification and private handoff

An owner-signed RC4.21 handset review found a filename discrepancy. The previously copied JSON had a descriptive, hash-suffixed name. The canonical file was absent. Both copies were retained after the exact source was verified. A second, evidence-only file preserves the corrected site history. All original proposals were already assigned to the corresponding assets with the same roles. Physical preview, cancellation, dual-source radar, the current local radio bond, manual enrollment forms and registry export after cold restart were exercised. No new physical owner assignment or undo was needed. Accessory slot numbers and supervised native capture recovery remain open.

On code 26, open **Home → Asset coverage → Review inventory file**. Search by asset, interface role or address. The review shows new, previously saved and conflicting assignments. Explicit selections survive search changes. Open an asset for the dated verification and typed historical matches, grouped by receiver and category. The overview shows when a claim needs conflict review. **Live → Signal radar → Registry · all identities → Hide verified equipment** keeps probable, familiar, disputed and unclassified signals visible. **New to review** uses the saved measurement history. Saving the evidence-only inventory updates the last review receipt. Selecting an imported site label is an explicit per-reference choice that can be changed via **Choose imported survey history for this site**. An observed address is shown as new to saved visits only if that profile has comparison evidence for its radio role. A missing comparable role has its own count. A comparable role establishes that sampling took place and can still miss a particular signal. Enrollment and approval of expectations remain independent operator actions.

The local transfer tool checks the physical model, verifies the final bytes and preserves any different file already at its destination. Select the OnePlus explicitly, especially when an emulator is also attached.

```bash
python3 tools/asset_inventory/stage_preview.py --serial "$phone_serial" "$offered/registry-preview.json"
python3 tools/asset_inventory/stage_preview.py --serial "$phone_serial" --evidence-only "$current/registry-preview.json"
```

The private packaging tool reads checksum-verified run files. Its designated current run must already be scoped to the authorized personal assets and peripheral sources. Review the run and the four owner-private report files beforehand. It omits raw neighbor tables, virtual interface inventories, location traces and original captures. Exact site addresses and equipment labels are private. The owner can review the HTML offline. The two source previews in the ZIP keep their distinct run IDs and hashes. The output path must be unused.

```bash
python3 tools/asset_inventory/analysis_package.py --run "$current" --offered-run "$offered" --reports "$private_reports" --output "$new_private_zip"
```

Code 26 has the same application ID, signing certificate requirement, database schema 13 and backend as code 25. It adds a compact local dispute index for role-and-asset-specific reported conflicts, including those reviewed before the update. Retiring an assignment or explicitly changing ownership updates the displayed relationship through the original registry controls. The index is private context and is excluded from ordinary diagnostics.

## Fixed receivers under evaluation

A fixed receiver would publish observation batches through a tailnet-only, optional API. Station ID, adapter, boot ID, sequence, acquisition time, clock quality, source category and receiving-link RSSI belong on each record. Store locally until the central journal acknowledges a contiguous committed sequence. Backpressure or a full spool must create a visible gap. Count observations from two stations independently. Keep the portable application's offline and local operation independent of a server. A deployment requires separate authorization.

The private per-host assessment identifies two Linux candidates with Bluetooth, one Windows candidate with WinRT LE support, two computers without an exposed RF adapter and one inaccessible host. The measured facts cover enumeration and clock synchronization status. A pilot still needs to demonstrate truly passive receipt, peripheral and network coexistence, clock error, disconnect recovery and queue replay. Generic Linux discovery can initiate inquiry and name resolution. Windows offers an explicit passive advertisement scanning mode. [BlueZ adapter discovery](https://bluez.readthedocs.io/en/latest/adapter-api/) · [Windows advertisement scanning](https://learn.microsoft.com/en-us/uwp/api/windows.devices.bluetooth.advertisement.bluetoothlescanningmode)

### Candidate acceptance gate

The two independent unsigned code 26 builds at product `9a8e3c3` matched SHA-256 `2514488b3cbba248a138d411d4a81682f637220115b2b9c187fbda8721b20be2`. The owner signed that build. Verification checked the public certificate pin, every reviewed APK entry and the SHA-256 of the copy in handset Downloads. The repository-matched Termux installer updated code 25 in place and Android reported code 26. Independent readback of the installed package matched the signed APK. The identity retirement, post-edit export and cold readback still require a physical GUI check.
