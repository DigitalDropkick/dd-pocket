# Collection cycles and operator context

## Run a cycle

Open **Home → Start collection cycle**. Choose a 10- or 15-minute cycle. Set the total to one cycle, 30 minutes, one hour or **Until I stop**. Use **Select all interfaces** to select the available receiver configuration, adjust any selections, then tap **Start cycle**. A guarded root run asks for one additional authorization. Open the same control as **Manage collection cycle → Stop and save**. It is also available under **Operator context** and **Live → Coverage cycle**. Opening settings from Home or a saved context does not start Live Awareness.

| Receiver | What actually runs |
| --- | --- |
| Bluetooth LE | Listens during the BLE portion of each cycle. |
| Android Wi-Fi | Requests managed scans when available. Android controls scan delivery and can return cached results. |
| Bluetooth Classic | Gets a 30-second inquiry slot at the end if it can run safely. An active PAN or busy Bluetooth can skip inquiry. |
| Native Wi-Fi | Reuses the authorized, bounded two-frequency beacon survey. Requires a selected receiver footprint, an acceptable recent receiver GPS fix, the matched backend, verified independent peer, locks and the restoration path. |
| USB LoRa | A single attached supported radio is selected by the all-interface preset. With several attached, choose one or explicitly select Off. The next run remembers whether USB was requested. Attach the receiver before opening settings. Android USB permission can require a second tap on Start. |
| Receiver GPS | Records fixes when the provider supplies them. An indoor session can produce no eligible fixes. |

Open **Manage collection cycle → Cycle evidence → Current or last cycle** for measured rows or fixes by source, their timestamps and the native slot receipt. **Operator context** on that receipt scopes annotations to its collection interval. After stopping, **Home → Start collection cycle → Review last cycle** opens the most recent receipt. When all interfaces were requested with no attached radio, the report records that USB limitation. A selected receiver is a request for coverage. A returned sample is evidence of coverage.

## Record circumstances and candidate identities

Open **Home → Operator context → Add annotation**. Choose the state, enter an equipment name or select an existing registry asset, then choose an event, time interval or calendar date. Set the site and supporting detail if known. A date-only entry uses the local calendar day for retrieval and is displayed with “exact times unknown.” A recorded session also has **Operator context for this recording**. It opens entries overlapping that session's original timestamps and pre-fills those bounds for a new annotation. **Saved results** and **Device ID** also open the local context history.

The private file `files/operator-context-v1.json` stores immutable entry IDs under a single-process lock and uses atomic replacement. The app process owns this file. Each entry keeps its kind, subject, optional existing asset ID, source, site, session, time bounds, precision, timezone and creation time. Owner statements capture what the operator knew. A candidate also includes a radio role, exact address, review confidence and explanation. Saved entries never write to asset identity, site expectations or RF journals. Selecting an entry shows the current name of its exact registry reference where available. **Remove entry** requires confirmation and only removes the selected context record.

**Import context** opens Android's document picker at Downloads/DD-Pocket-Context when that folder exists. Inspect the preview before choosing **Import reviewed entries**. Reimporting identical IDs is idempotent. Conflicting content for the same ID rejects the entire import. The per-installation limit is 3,000 entries and 8 MiB. Keep a private export before removing context.

**Analysis export → Private registry, baseline and operator context** includes a separately checksummed `context/operator-context.json` in a private analysis ZIP. Enable the three required private field controls for this option. Period mode includes overlapping entries. Complete and incremental modes include the current context snapshot, independently of RF ingestion cursors. Diagnostic and default redacted ZIPs omit the entries. Extract that member locally and preview it in **Import context** to restore notes. Dates, notes and references can identify people or places.

## Acceptance

Use `tests/e2e/operator_context.py` on a disposable Android 13 emulator for Home setup, all-interface selection, saving an operator event, Android document preview, cancel, repeated import, conflict rejection, cold readback and cycle stop/save. `tests/e2e/root_cycle_retry.py` exercises the guarded slot with a missing location prerequisite. `tests/e2e/analysis_emulator.py` independently opens ZIPs and verifies private context inclusion and redaction. Run these with the debug package only. RF hardware performance requires the signed OnePlus test.

The signed code 34 OnePlus passed the Home shortcut, all-interface configuration and cancellation. Its Android picker opened the reviewed context file. Pocket showed ten new entries, saved them, displayed five candidates and reopened all ten after a cold start. Independent private readback matched every entry. [Handset receipt](../../DEVICE.md)

For the remaining hardware run, attach the owned LoRa receiver, verify the saved peer and the site GPS footprint, then authorize one bounded cycle. Add an operator note during collection. Open the cycle evidence, check the actual measured sources, save the run and verify managed Wi-Fi restoration. Include the note in a private analysis export and verify its checksum and saved fields.
