# Saved results and root Wi-Fi surveys

## Open existing measurements

Open **Surveys → Saved results → Choose view**. This is the shortest route when several older exports fill the Evidence screen. Tap a result for its observations, collection time, source and available coverage. **Evidence** also has the direct shortcuts below. [Four screens on Android 13 using synthetic records](saved-results-preview.png)

| Shortcut | What opens |
| --- | --- |
| **PCAP analysis** | Saved FieldKit captures under `~/fieldcaptures` and reports produced by `monobserve`. Tap a capture to run the existing offline radiotap decoder or tap a report to open its recorded statistics. |
| **Site history** | Surveys imported under the selected site, with beacon totals and verified versus attempted frequencies. **Site · home** selects other recorded labels. Open a row for its per-frequency and AP measurements. |
| **Frozen baselines** | The exact `home / normal` comparison opens when present. Use the site selector for other references. **Choose comparison survey** selects an import from the same site. A training survey or an earlier survey cannot establish new changes. |
| **Root Wi-Fi surveys** | Native beacon surveys, session series, partial runs and imports whose original folders have moved. A failed recovery remains visible even when measurements survived. |
| **Saved results** | Additionally includes archived BLE reports, Android survey sessions, USB/GPS sessions and legacy FieldKit Wi-Fi inventories. Android session rows open their recorded measurements. |

Site labels are exact. To review a collection filed under `home-quiet`, use **Site history → Site · home → home-quiet** when that label is listed. The two labels `home` and `home-quiet` have their own history and frozen references.

The scoped Termux connection requires the version-matched backend, Android command permission and a read grant for **Termux → DD-Pocket-Reports**. Use **Connect saved Termux results** if prompted. DD Pocket verifies newly generated reports against a SHA-256 receipt before display. Previously opened copies stay available in the app cache while retained. App-private archives and session history work independently. Switch from training to field mode to review operator records.

PCAP detail shows record and exclusion counts, frame types, AP/frequency measurements, observed span, RSSI, reported noise and rates, beacon properties, retry flags and ten-second activity bins where available. The decoder supports the four timestamps/byte-order variants of classic radiotap PCAP v2.4. Unsupported formats and truncated files show an error. An empty valid file opens with insufficient observations. A beacon survey saves decoded beacon text and coverage. Look in **Root Wi-Fi surveys** for those runs. **FieldKit → 13** on the independent CLI also accepts a numbered saved PCAP or an absolute path.

## Collect and file a root survey

1. Open **Surveys → Root Wi-Fi survey → Check backend and root**. Keep managed Wi-Fi connected for preflight. Expand **Show connection and recovery setup** to configure the alternate transport and owned recovery peer when needed. The ordinary Live Wi-Fi view can stay in managed mode.
2. Choose a frequency profile. For the shortest run, **Quick** observes 2412 and 5200 MHz for five seconds each. Enter the intended existing site label, or leave it blank to keep an unassigned run. The confirmation repeats your choice.
3. Tap **Start beacon survey** and explicitly authorize the interruption. The existing bounded collector, independent guard and staged restoration handle completion and cancellation. **Stop and restore** and **Emergency Wi-Fi restoration** remain on the collection screen. An owned reachable peer on an independent local link is sufficient for preflight. Public internet access is optional.
4. After verified recovery, the foreground workflow opens that run's measurements. When recovery is unverified, review the stages on the collection screen. **Open this survey’s measurements** also opens partial results. For an earlier unassigned run, **Add recovered survey to site history** requires an explicit site choice, finalized inventory and a verified recovery receipt. Selecting a label never approves equipment or edits a frozen reference. Repeat imports use the existing inventory identity and digest.

## Save a local copy

- **Export complete result** includes the selected source's retained files and a readable view. For a native survey this includes retained per-frequency beacon logs, tuning outcomes, coverage, inventory and recovery. For a selected comparison the export preserves the selected survey alongside the frozen reference. **Save readable JSON** saves the displayed report.
- **Evidence → Saved results → Export all saved results** first asks which stores to include. **Phone records** includes app-private retained observations, Android and receiver survey records, snapshots and the archived reports. **Phone + Termux** adds the cataloged Termux results and available linked LoRa journals. Retained GPS can be included.
- **Metadata only** leaves original packet bytes out of the ZIP. **Include originals** explicitly adds the existing, cataloged PCAP files. Pick Downloads or another local device-storage folder. DD Pocket rereads the saved copy to verify SHA-256. The archives contain manifests and per-entry checksums. An unavailable analysis or partial result is identified in the Termux manifest.
- Full export covers retained measurement stores. Ephemeral Live readings that were never saved, shell-only diagnostics outside the indexed stores and absent original packets cannot be reconstructed. The app displays reports up to 16 MiB and streams files for export. Store the archive in a location appropriate for your private survey data.

## Physical acceptance

The owner-signed RC4.9 on the OnePlus opened a real saved capture into frame statistics, a site-history row into coverage, and a retained root survey into measurements. The frozen-baseline view explained that the exact `home / normal` reference is absent. The handset session used read-only review with managed Wi-Fi on. An independent Android 13 emulator test opened a synthetic frozen reference with its later held-out survey and verified a local phone-results ZIP through Android's storage picker. [Handset record](../../DEVICE.md#december-5--rc49-saved-results-on-the-oneplus)

For the remaining handset checks, use an existing reference with a later comparison survey and export a combined ZIP to an owner-selected local folder. For a new root survey, verify the independent recovery path and obtain separate supervised authorization. Check managed recovery and the automatic return to that survey's measurements.

For rollback, keep the installed app data and original evidence. Build the reviewed earlier source with a higher version code under the same owner certificate and use the matching backend. The Termux installer's per-install backup preserves replaced utilities. See the [owner signing and installation instructions](../internal-signing.md).
