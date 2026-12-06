# Analysis Export

Open **Home → Analysis export**, select a mode, review private fields, then choose **Create analysis ZIP** and a local destination in Android Files. The same action is in **Saved results**. The operator can still use **Export all** for the earlier private archive format.

| Mode | Contents and cursor behavior |
| --- | --- |
| Complete | All retained phone measurements and receiver events through a fixed ingestion cursor, selected session and baseline context, and an optional linked native evidence bundle. Successful destination readback confirms the cursor for this precise privacy selection. |
| Time window | All retained phone journal rows dated in the last 6, 12 or 24 hours, 3 days or 7 days. The starting millisecond is included and the end is excluded. Overlapping exports reuse the same record and identity references. The verified incremental cursor is preserved. |
| Incremental | Events after that selection's last verified cursor. Equal radio timestamps and late arrivals retain distinct ordinals. Mutable context is a current replacement snapshot, repeated on each export. |
| Diagnostic | Aggregate table counts, pseudonymous session/write health and available receiver health. Diagnostic export preserves all stream cursors. |

Privacy defaults omit identifiable radio addresses, SSIDs, owner labels and receiver coordinates. Exact equipment notes, site context, archived source reports or native bundles can contain several of these in a single original. Those controls unlock only with explicit selection of the three private field groups. Original packet captures require a second explicit choice in addition to the linked native bundle. Stored original reports can contain private metadata. DD Pocket's receiver omits message contents when decoding the wire protocol. An original PCAP may contain private traffic. For an offline phone-only export, leave linked Termux data unchecked. No remote destination or transport is configured by this screen.

The local ZIP contains `manifest.json`, `SHA256SUMS`, `records.jsonl` for evidence-bearing modes, and selected `context/` tables. A stable, random installation ID scopes record IDs across incremental bundles. It is a persistent pseudonym. The manifest records build identity, database schema, time units, source totals and declared scope. Fields absent from older measurements remain absent. **Lost timestamps, dropped source packets and private information omitted by the selected profile cannot be reconstructed by the exporter.** Optional Termux bundles retain their own manifests and limitations.

Read `records.jsonl` in cursor order and deduplicate on `record_id`. A removal entry references the earlier exported record ID. Reuse of a source SQLite row number does not reuse an export ID. Replace each context table included in the current export. A table's absence reflects a privacy or scope choice. Source journals and attachments remain local originals. Mutable status tables and files may be sampled later than the append-only cursor when collection runs during export. For a single sealed-session reconciliation, stop and save it first.

### Export a day for review

Open **Home → Export time window → Save 24 hours ZIP**. Select the duration above the save button for another interval. The result shows the verified filename. The default folder is **Downloads/DDK-Surveys**. The app honors the local survey folder selected in its export settings.

The default file is ready for manual sharing at the owner's discretion. For a day you intend to review, start and save a recording from Home. Temporary monitoring supplies the live display and can expire before export. Start an analysis with `manifest.json`, then `identities.jsonl`. The index shows each exact protocol/address under an installation-local keyed alias, the current registry confidence and selected-site expectation, earlier saved evidence, measurement count and reception times. Public Bluetooth company codes and recognized service UUIDs are clues. An equipment alias can link multiple independently enrolled interfaces. A change of advertising address gets a separate identity. Shareable exports omit private labels, exact radio addresses, raw payloads and receiver coordinates. Private files remain local until the operator chooses where to send them.

`records.jsonl` is the dated journal. `reports-index.jsonl` includes overlapping archived BLE report summaries, including undated per-address aggregates with their enclosing survey times. These may summarize measurements already represented in the journal. Count journal rows separately from captured advertisements and report totals. `attachment_coverage` records excluded, undated, limited and boundary-crossing sources. Journal receipts without a usable measurement time, solely temporary Live readings, unlinked private Termux files and omitted originals cannot be reconstructed from this ZIP.

For a private archive, select **Full private fields** before saving. If the Termux reports folder is linked and its execution permission granted, the app requests a bundle through the existing version-matched helper and selects the overlapping native surveys and capture reports. Check **Original PCAP files** to include those files too. Whole surveys, captures, frozen references and full-session summaries can span the requested boundaries. Native files without usable dates are counted separately. **Export all** remains available for those undated originals. Registry and baseline context, when selected, describe current owner records. The app verifies the local file after writing. The export operation leaves the incremental watermark and source records intact.

On **Live**, **Review new identities** opens fresh, unclassified observations that lack an earlier exact saved match and a selected-site expectation. An amber **+** identifies these on the radar. Open the entry to review its clues. Choose **Add to existing device** for an exact interface you have independently matched to enrolled equipment. Choose **Classify device** to record a relationship such as **My device**, **Family device** or **Device I manage**, with an optional private label. **Add to site baseline** separately records that you expect that identity at this location. A past saved BLE aggregate can establish previous observation. A Wi-Fi client MAC, cached Android scan or similar manufacturer code cannot establish an earlier measured BSSID. Temporary-only sightings may appear for review again on a later visit.

An example request for a shareable ZIP is “List verified equipment first. List newly measured exact identities separately from returning unclassified identities. Explain the evidence behind each label and give the collection gaps. Use public manufacturer and service clues as clues, and leave ownership open unless I have confirmed the association.” Repeated aliases support comparison across exports from this installation. If sightings come only from an old BLE report, consult its summaries in `reports-index.jsonl`.

Independent offline readback from the repository

```sh
python3 tests/e2e/verify_analysis.py /path/to/local-analysis.zip
```

Android independently reads the destination and compares the complete file digest to its staged archive before updating the privacy-specific cursor. Cancelling the picker, a write failure, a mismatched checksum or a failed commit leaves retry available. If two exports overlap, the larger verified cursor wins. An export receipt confirms the local copy only.
