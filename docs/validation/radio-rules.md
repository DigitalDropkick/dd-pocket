# Broadcast rule register

The offline revision is `radio/1.1`. These are December 2026 reference checks for the 164
rule IDs in `tools/pocket_sync/radio_id.py`. There is no address-prefix lookup or downloaded
product database. A rule names a field or format in a single measurement. Even a correctly
encoded model number is a candidate. Only a separate reviewed registry record can name
verified equipment. An unconfirmed, changed or disputed claim must remain visible as such.

## Evidence and limits

A combined Android advertising and scan response record can contain several AD structures.
Read a length octet first, then the type within that length. Stop at a zero length. Reject
an overrun without scanning arbitrary later bytes for signatures. The raw input limit is
1,650 bytes and the projection is capped at 64 hits. Earlier complete fields survive a
truncated tail. Repeated manufacturer blocks remain separate. An unsupported payload can
still have a valid enclosing company field. The leading title uses a stable evidence priority.
The evidence list retains weaker or contradictory clues. A numeric value in a name, address
or opaque data field does not select a rule.

| Rule IDs | Required evidence in this revision | Maximum conclusion | Reference |
| --- | --- | --- | --- |
| `ble.flags`, `ble.power`, `ble.interval`, `ble.address` | AD 01 or 0A with one byte, 12 with four, 1B with seven | Field present | SIG |
| `ble.name`, `ble.short` | AD 09 or 08, nonempty valid UTF-8 without control characters after removing trailing NULs | Self-reported full or partial name | SIG |
| `appearance.*`, `ble.appearance` | AD 19 with two little-endian bytes | Claimed type for a listed value, otherwise unknown | SIG |
| `ble.uuid32`, `ble.uuid128`, `ble.solicit`, `ble.data`, `ble.service`, `service.*` | AD 02–07 lists have at least one complete 2, 4 or 16-byte element. AD 14, 1F and 15 are solicitations. AD 16, 20 and 21 begin with a UUID of the corresponding width. Require the Bluetooth base for expanded 16-bit UUIDs | Format, request or assigned service. A request cannot establish a server role | SIG |
| `ble.company`, `company.*`, `apple.company`, `ble.repeat`, `ble.multiple` | AD FF with a two-byte little-endian company code or a bounded Android company field. Count repeats and flag different codes | Allocation or field only, including Samsung, Google and Telink | SIG |
| `ble.other` | Unknown length-bounded AD structure | Unsupported field | SIG |
| `apple.pair`, `apple.flex` | Apple 004C, field 07 with exactly 25 data bytes. Model additionally requires prefix 01 10 20, so the little-endian value after 01 is 2010 hex | Pairing format or Beats Flex candidate | Apple observations, BT Framework and Red Balloon |
| `apple.nearby`, `apple.handoff`, `apple.beacon` | Apple fields 10 with 2, 5, 6 or 7 bytes, 0C with 14, 02 with 21 | Nearby Info, Handoff or iBeacon-compatible format | Apple observations, BlueUp |
| `apple.find-short`, `apple.find-long`, `apple.opaque`, `apple.other` | Apple 12 with 2 or 25 bytes. A separate 17-byte block beginning 01 stays opaque. Other bounded fields stay unexplained | Format only. No tag, separation, loss, tracking, identity or ownership conclusion | Apple observations |
| `ms.cdp`, `ms.variant`, `cdp.type-*` | Company 0006, scenario 01, 27 bytes after company, third byte 20 or 21 hex. Require the upper three bits of byte two to be 001 before interpreting its low five bits. Upper bits 000 remain CDP-like | Protocol or declared device class. Unconfirmed variant gets no SKU | MS-CDP |
| `mesh.network`, `mesh.unprovisioned`, `mesh.secure`, `mesh.private`, `mesh.other` | AD 2A with 14–29 bytes, or 2B with subtype 00 and 19 or 23 bytes, 01 and 22, 02 and 27, including subtype | Bluetooth Mesh bearer or beacon shape. No verification of contents | Mesh 1.1 |
| `mesh.provision`, `mesh.proxy`, `mesh.proxy-data` | Service 1827 or 1828. For 1828 data, type 00 and 9 bytes or 01–03 and 17 bytes including type | Bluetooth Mesh service or proxy data shape | Mesh 1.1 |
| `google.fast`, `google.fast-model`, `google.fast-filter` | FE2C service. Three-byte model format or version 0 with nonzero filter size in header, low nibble 0 or 2, size + 5 bytes and salt header 21 hex | Fast Pair field layout only | Fast Pair |
| `beacon.eddystone`, `beacon.uid`, `beacon.url`, `beacon.tlm`, `beacon.eid` | FEAA service. Type 00 with 18 bytes or 20 with reserved zeroes. Type 10 with 4–20 and scheme 0–3. Type 20 version 0 with 14. Type 30 with 10 | Eddystone frame shape. Never open a URL or resolve an identifier | Eddystone |
| `meshtastic.service` | Exact 128-bit Meshtastic service UUID in the parsed service field | BLE service only. A LoRa receiver must supply its own journal | Meshtastic |
| `remote.service`, `remote.envelope` | FFFA, then 0D header for an envelope. Require a 27-byte single message of type 0–5, or type 15 with 1–9 messages of 25 bytes and exact total 5 + 25 × count | Envelope only. No aircraft or operator assignment | SIG and OpenDroneID |
| `wifi.update`, `wifi.cache`, `wifi.beacon`, `wifi.dwell`, `wifi.history` | Source and class pair in `ROLES`, preserving update, cache, beacon, aggregate or import | Receiver role and freshness category | Pocket schema 13 and Android |
| `wifi.search`, `wifi.client`, `wifi.ambiguous` | Client role, optional BSSID, conflicting or unrecognized role fields | Search, client or unresolved. No AP enrollment or association inference | Pocket schema 13 |
| `wifi.hidden`, `wifi.wps`, `wifi.mismatch`, `wifi.short` | Explicit SSID state, nonempty setup product field, claimed primary channel different from a recognized 2.4 or 5 GHz measurement frequency, or a reported dwell shorter than its valid request | Field, conflict or coverage evidence | Pocket schema 13 and existing native parser |
| `classic.reply`, `classic.local`, `gps.receiver`, `usb.packet`, `lora.copy` | Source and event role, independently of names and RF strength | Inquiry response, local context, receiver fix, USB journal or normalized observation | Pocket schema 13 and Meshtastic |

## Reference material and reuse

These rules are locally written descriptions and synthetic tests. Numeric assignments and
field sizes are factual references. No full registry, external decoder code, protocol
document, model artwork or service lookup result is redistributed. The original documents
retain their publishers' terms. Update factual assignments separately from private replay.
Review the corresponding publication and its terms again before adding any bulk data.

* SIG covers [Assigned Numbers](https://www.bluetooth.com/wp-content/uploads/Files/Specification/HTML/Assigned_Numbers/out/en/index-en.html)
  and the [Core Specification Supplement 12 data types](https://www.bluetooth.com/wp-content/uploads/Files/Specification/HTML/CSS_v12/out/en/supplement-to-the-bluetooth-core-specification/data-types-specification.html).
  Bluetooth SIG publishes [Mesh Protocol 1.1](https://www.bluetooth.com/wp-content/uploads/Files/Specification/HTML/MshPRT_v1.1/out/en/index-en.html).
  These are specification references. [IEEE Registration Authority](https://standards.ieee.org/faqs/regauth/)
  allocation rules do not establish an individual equipment model or the owner of a randomized address.
* Apple observations draw on [public protocol research](https://petsymposium.org/popets/2019/popets-2019-0036.pdf)
  and [Continuity research notes](https://github.com/furiousMAC/continuity).
  [BT Framework 7.19.36](https://docs.btframework.com/bluetooth/.net/html/F_wclBluetooth_wclBluetoothLeAppleProximityPairingFrameData_DeviceModel.htm)
  lists numeric 2010 hex. [Red Balloon](https://redballoonsecurity.com/baets/) lists bytes 10 20.
  [BlueUp](https://docs.blueupbeacons.com/Devices/BLE/BlueBeacon_Advertising_Packets_Format/)
  documents the beacon layout. These are independent descriptive references. They do not
  authenticate an Apple product. No proprietary SDK is included.
* [Microsoft Open Specifications, MS-CDP](https://learn.microsoft.com/en-us/openspecs/windows_protocols/ms-cdp/77b446d0-8cea-4821-ad21-fabdf4d9a569)
  gives an AD length of 1E hex. Removing one AD type and two company bytes leaves 27.
  Its other length descriptions are inconsistent. Require the listed version fields.
* Google publishes [Fast Pair provider data](https://developers.google.com/nearby/fast-pair/specifications/service/provider)
  and the [Eddystone format](https://github.com/google/eddystone/blob/master/protocol-specification.md).
  Only wire layout facts are used here. The [Meshtastic BLE client](https://github.com/meshtastic/python/blob/master/meshtastic/ble_interface.py)
  and [OpenDroneID reference implementation](https://github.com/opendroneid/transmitter-linux/blob/main/bluetooth.c)
  are cross-checks of constants. No third-party library source is copied.
* Android's [ScanResult](https://developer.android.com/reference/android/bluetooth/le/ScanResult)
  and [managed Wi-Fi scan documentation](https://developer.android.com/develop/connectivity/wifi/wifi-scan)
  describe platform evidence. Pocket and Sweep compile against SDK 35 and exercise these paths on API 33.

## Test and update

Every ID has a positive vector. Search the `rules` array of
`tests/fixtures/rc3/radio-id.json` for the exact ID. Each case supplies the synthetic bytes or
source row and the expected ordered IDs and completeness state. The shared fixture also
includes misleading bytes, malformed lengths, unsupported versions and repeated structures.
Run `python3 tools/sync_radio_id.py --check --meshdeck "$MESHDECK"`, the Android
`BroadcastFactsTest`, Pocket's `test_radio_id.py` and MeshDeck's `test_radio_id.py`.
The Python tests assert the union of expected IDs equals the complete catalog. A future
semantic change requires a new revision and a reindex. Priority is for display only.
