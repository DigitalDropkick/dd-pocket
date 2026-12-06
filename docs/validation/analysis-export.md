# Analysis Export

Open **Home → Analysis export**, select a mode, review private fields, then choose **Create analysis ZIP** and a local destination in Android Files. The same action is in **Saved results**. The operator can still use **Export all** for the earlier private archive format.

| Mode | Contents and cursor behavior |
| --- | --- |
| Complete | All retained phone measurements and receiver events through a fixed ingestion cursor, selected session and baseline context, and an optional linked native evidence bundle. Successful destination readback confirms the cursor for this precise privacy selection. |
| Incremental | Events after that selection's last verified cursor. Equal radio timestamps and late arrivals retain distinct ordinals. Mutable context is a current replacement snapshot, repeated on each export. |
| Diagnostic | Aggregate table counts, pseudonymous session/write health and available receiver health. Diagnostic export preserves all stream cursors. |

Privacy defaults omit identifiable radio addresses, SSIDs, owner labels and receiver coordinates. Exact equipment notes, site context, archived source reports or native bundles can contain several of these in a single original. Those controls unlock only with explicit selection of the three private field groups. Original packet captures require a second explicit choice in addition to the linked native bundle. Stored original reports can contain private metadata. DD Pocket's receiver omits message contents when decoding the wire protocol. An original PCAP may contain private traffic. For an offline phone-only export, leave linked Termux data unchecked. No remote destination or transport is configured by this screen.

The local ZIP contains `manifest.json`, `SHA256SUMS`, `records.jsonl` for evidence-bearing modes, and selected `context/` tables. A stable, random installation ID scopes record IDs across incremental bundles. It is a persistent pseudonym. The manifest records build identity, database schema, time units, source totals and declared scope. Fields absent from older measurements remain absent. **Lost timestamps, dropped source packets and private information omitted by the selected profile cannot be reconstructed by the exporter.** Optional Termux bundles retain their own manifests and limitations.

Read `records.jsonl` in cursor order and deduplicate on `record_id`. A removal entry references the earlier exported record ID. Reuse of a source SQLite row number does not reuse an export ID. Replace each context table included in the current export. A table's absence reflects a privacy or scope choice. Source journals and attachments remain local originals. Mutable status tables and files may be sampled later than the append-only cursor when collection runs during export. For a single sealed-session reconciliation, stop and save it first.

Independent offline readback from the repository:

```sh
python3 tests/e2e/verify_analysis.py /path/to/local-analysis.zip
```

Android independently reads the destination and compares the complete file digest to its staged archive before updating the privacy-specific cursor. Cancelling the picker, a write failure, a mismatched checksum or a failed commit leaves retry available. If two exports overlap, the larger verified cursor wins. An export receipt confirms the local copy only.
