# Pocket station synchronization and Field Activity

## Everyday use

While Tailscale is connected, run `pocket-field` in OnePlus Termux or open **Downloads → DD-Pocket-Sync → Open Field Activity.html → Open Field Activity**. Bookmark the resulting page or use the browser’s **Add to Home screen**. The phone and its authorized development computer can open the same private station URL. `pocket-field --url` prints it.

The station listens for requests without starting a collector. The default view shows the last 15 minutes. **Recording on the OnePlus** reports recorded journal rows during the last 60 seconds of open recordings. It queries the handset on demand around every ten seconds while the page is visible. An open run can have zero recent measurements. Cached Wi-Fi rows and phone-local events have their own labels. A mesh packet journal count includes several packet classes and does not establish fresh incoming RF. For a live per-identity phone radar, use the Pocket application's existing **Live** screen. Temporary Android observations that were never written to a recording are outside the station view.

The reception timeline and receiving-link RSSI chart use MeshDeck’s observation journal. The fixed receiver refreshes about every five seconds in recent windows. Pocket station points become available following archive completion, verified transfer and database readback. Each plotted point has its original observation time. **Earlier**, **Later**, **Back to live** and **Pause view** change what is displayed without touching recording. Tap a station observation to inspect its origin, receiving radio, three timestamps, RSSI, SNR, packet ID, available hop evidence and receiver fix accuracy. A live packet can be relayed. Received signal strength measures the receiving link. Directions, ranges, transmitter coordinates, message bodies and precise receiver coordinates are outside this view.

**Pocket history** opens all verified phone survey history. The archive breakdown counts original journal rows once per accepted session revision and includes GPS fixes, classified mesh packets, Wi-Fi scan updates, cached Wi-Fi, BLE, Classic and diagnostics as available. Select a category for count or measured RSSI range. The window selects by survey completion time for these breakdowns. The station timeline selects by observation time. Its totals include all matching station rows. The log shows the newest 60 and the RSSI chart shows up to 96 measured points per source. Session headers are counted and explicitly labeled.

`pocket-sync-status` on the OnePlus reads **Downloads/DD-Pocket-Sync/status.txt**. It carries the latest delivered check with its timestamp. If the phone is offline, ser3d retains the truthful retry status locally and delivers an updated file after reconnection.

## What the station imports

1. Use the existing pinned SSH host identity and authorized sync key. A scoped read enumerates only final ZIPs from the Pocket outbox and hashes their contents on the phone. Full-file hashing also finds same-size replacements. ZIP bytes transfer only for new content absent locally.
2. Stage content in the same filesystem, verify the source SHA-256, fsync and atomically link a hash-named immutable copy. Keep old versions, manual originals and phone originals. Reject unexpected members, traversal, oversized or malformed inputs, incomplete surveys, CRC and internal SHA256SUMS failures.
3. Select fresh incoming supported-radio packets with explicit non-MQTT provenance, a matching session receiver, measured RSSI and a usable, time-paired receiver fix. Explicit receiver conflicts block the entire archive. Keep local, cached, historical, MQTT and unpaired records in the original archive. An archive with zero eligible station rows still has an inspectable verified receipt.
4. Preserve the original session and outer sequence for packet identity. Identify a receiver fix by session and its measured millisecond. A packet links to that fix by ID. Several packets may correctly share a fix. Keep RSSI, available SNR, packet ID, reported path, hop metadata, observation time and measurement time. Original binary and JSON precision remain in the archived evidence.
5. Use the installed MeshDeck CLI with `import-observations ... --station dd-pocket`. Re-read each expected database row and station receipt, verify the typed fields and receiver links, then atomically checkpoint. A newly seen exact duplicate still gets read back. Recheck existing receipts on subsequent runs and retry missing rows. Changed versions that retract or revise verified evidence stop for review. The synchronize action records station-side verification. The Android application's separate signed acknowledgement mechanism requires a separately provisioned trust credential.
6. A directory lock prevents overlapping writers. An offline check leaves previous verified receipts intact. The persistent user timer retries at the next five-minute boundary. The viewer uses read-only SQLite and authenticated source peer identities on the Tailscale interface.

## Deployment and diagnosis

Python 3.11 or later, user systemd, SSH, an existing known host and the supported MeshDeck CLI/schema are required on the station. The optional view needs Tailscale with local `whois --json`. Android's system SQLite must support read-only access to Pocket schema 13 for the live handset panel. A schema mismatch leaves that panel unavailable while station history remains accessible.

The private station config is at `~/.config/dd-pocket-sync/config.ini`, mode 0600. Under `[sync]` set `phone` to the authorized Termux SSH user and endpoint, `port`, `key` to the existing local key path, `receiver` to the exact verified radio ID, `meshdeck` to the absolute CLI, `database` to the live history file, `staging` to the existing survey staging directory, `legacy_backup` to a verified pre-change SQLite backup and `phone_status` to the owner's delivery preference. The viewer also uses `bind` (local Tailscale IPv4), `view_port` and `allowed_ids` (comma-separated stable Tailscale node IDs). The HTTP server binds to this private interface and checks peers through local Tailscale. The WireGuard transport carries the traffic. No third-party requests or public endpoint are necessary.

From the station's reviewed source directory:

```sh
cd tools/pocket_sync
bash install.sh
~/.local/bin/pocket-sync --dry-run
systemctl --user start dd-pocket-sync.service
~/.local/bin/pocket-sync --status
systemctl --user enable --now dd-pocket-sync.timer
bash install-screen.sh
systemctl --user enable --now dd-pocket-field.service
python3 provision_phone_view.py
systemctl --user list-timers dd-pocket-sync.timer
loginctl show-user "$(id -un)" -p Linger
```

The two phone shortcuts install under the ordinary Termux user and the shared folder contains only the status and private web link. Re-provisioning compares existing contents first. For errors on ser3d use `journalctl --user -u dd-pocket-sync.service -n 50 --no-pager` and `pocket-sync --status --json`. Detailed private receipts live under `~/.local/state/dd-pocket-sync`; immutable ZIPs live under `pocket-staging/.pocket-sync/archives`. Keep those outside Git. The timer and viewer use separate user units from MeshDeck. An unattended station needs a running user manager; lingering was already enabled on the deployed host.

## Validation on December 7 UTC

| Check | Observed result |
| --- | --- |
| Source and archive integrity | 45 physical outbox ZIPs. Each matched its original manual staging copy, immutable copy and internal journal checksum. An independent transfer of a real receiver ZIP verified the SSH byte-transfer path. |
| Raw and station evidence | 99,726 journal rows across 28 Android and 17 receiver surveys. Of 200 mesh packet events, 159 were local, 20 historical, five MQTT and 16 fresh and GPS-paired. There were 16 corresponding receiver fixes, 32 station rows and 32 verified station receipts. |
| Legacy discrepancy | The working conversion example contained 26 exact rows. The three other existing packet rows lacked three association fields. Exact stable IDs, prior backup and original archives agreed. Only those missing fields changed. Original ingestion times and unrelated metadata remained intact. |
| Repeat and retry | A dry run previewed three enrichments. The live run inserted zero duplicates. An isolated connection refusal using the actual sync process retained all 45 receipt digests and 32 rows. A subsequent real connection verified all archives with zero inserts. Natural timer invocations were observed. |
| First import on a restored copy | A private copy of the earlier six-row station backup lacked 26 station rows, and one original ZIP was withheld from its local input. The deployed collector pulled that ZIP from the OnePlus. The installed production CLI inserted exactly the 26 predicted rows and verified all 32. Repeating the same workflow transferred and inserted zero. The live database retained its 32 rows throughout. |
| Live handset and historical screen | On the actual phone, the launcher, private page, two fresh API responses and all 32 historical station records were read back. Two existing recordings produced simultaneous live BLE and Android Wi-Fi rows. One measured one-minute window showed 317 BLE rows and 18 Wi-Fi update rows. Their counts change with the selected window and incoming observations. |
| Browser usability | Chrome at a 412-pixel mobile width exercised the fixed-receiver view, earlier time windows, return to live, handset activity, Pocket history, category details, packet/fix evidence, pause and resume. A desktop render was checked. Private screenshots stayed on the development machine. |
| Isolation and rollback | Both pre-existing radio daemon PIDs and startup timestamps remained intact. HEAD, working status and diff fingerprints matched across seven MeshDeck checkouts. A disposable station-table copy restored the three exact legacy rows, preserved all 32 rows and returned zero changes on a second rollback. |

Automated fixtures cover receiver identity disagreements, stale fixes, missing fields, archive integrity, privacy, revision retractions, duplicates, offline recovery, exact repairs, rollback, query bounds, cache handling and socket-peer authorization. Run:

```sh
python3 -m unittest discover -s tests/e2e -p 'test_pocket_*.py' -v
node tests/e2e/pocket_field_browser.mjs "$PRIVATE_FIELD_URL" "$PRIVATE_SCREENSHOT_DIRECTORY"
```

A new post-deployment controlled LoRa transmission and physical touch testing of this web page remain separate field checks. No new transmission, Android binary or receiver configuration was required for this deployment. See the [rollback procedure](../ROLLBACK.md).
