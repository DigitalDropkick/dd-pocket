# Internal candidate field workflow

## Start with the four saved imports

Addam confirmed four imports from the six-pass `home-quiet` schedule on December 2. Their reported totals are 6,195 valid beacons and 226 cumulative AP/frequency rows. Each verified 10 of 12 selected frequencies. Eleven frequencies produced verified beacons in two or more of the four. A repeated AP contributes to multiple survey totals. Survey five finished listening, failed recovery verification twice and retained its partial directory. The loop stopped there. Survey six has no confirmed result.

The first acceptance exercise can use existing inventory without any radio operation. In the candidate choose **Review site or compare a holdout**, enter `home-quiet` and leave the reference blank. Run the reviewed command in Termux. Link **Termux → DD-Pocket-Reports** once and refresh the saved results. The latest 50 imports show local acquisition time, survey ID, frequency denominator and verified beacons. New installations start with no linked folder. Dates on receipts distinguish the last recorded measurement from current instrument state.

Select three reviewed, successful imports with distinct, earlier capture times for training. Reserve the fourth chronological success for comparison. Review the actual IDs from history. In **Review and freeze selected training surveys**, enter a new name, the fourth ID and the first three IDs. Termux displays the exact membership and coverage. Only typing `YES` saves the frozen reference. Compare the fourth ID in the review form. The eleven-frequency aggregate across all four must be recomputed using only the training three and the held-out pass. Existing references stay available under their original names.

Equivalent independent Termux commands, with the actual numeric IDs supplied locally:

```bash
moninventory history home-quiet
monbaseline create home-quiet quiet-v1 --holdout-id "$fourth" --count 3 \
  --training-ids "$first" "$second" "$third" --confirm
monreview home-quiet quiet-v1 --survey-id "$fourth"
monbaseline check home-quiet quiet-v1 --survey-id "$fourth"
```

The dashboard shows newly observed AP/frequency pairs with at least five samples on a frequency verified in at least two training surveys. It lists labeled missing APs only on covered frequencies, labeled signal shifts outside the historical range by more than 10 dB, and coverage gaps separately. Only trained frequencies verified in the comparison qualify for priority review. A new radio observation can prompt a recheck. Network membership and system access require their own time-aligned infrastructure or system evidence.

## Configurable sessions

Use **Configure Wi-Fi session** from the dashboard or FieldKit option 17. The dashboard requests verified imports. FieldKit's interactive series leaves imports for manual review. The independent CLI supports both modes.

```bash
moncollect home-quiet --rounds 4 --interval-min 30 --window-min 105 --import-verified
moncollect --status
```

A session allows 4–11 passes, 3–120 minutes between actual starts and a maximum observation window of 12–360 minutes. At least two minutes must remain to start a pass. Each pass requires fresh `SCAN` input at the handset. `STOP` at the prompt or Ctrl+C during a pass or wait cancels. The final planned pass is reserved for comparison. Missed time does not produce catch-up scans. The scheduler holds a session lock and the native utility acquires the existing radio lock for each pass. Cleanly recovered, completed passes can be imported as observations. An incomplete series can still contain useful completed passes. Always select the training and held-out IDs explicitly.

The private session directory under `~/.local/share/dd-pocket/collection-sessions/` retains an atomic progress record and the individual pass logs. `rf-surveys/` retains channel records, reports and the recovery receipt. A terminated process can leave a last-known pending state. Review the timestamp and receipt locally before another attempt. The collection deadline stops acquisition. The already-running recovery and private report write are allowed to finish afterward.

## Recovery after the fifth pass

In the earlier code, `monscan` explicitly called recovery. Failure also reached the shared exit trap, which could repeat the whole attempt. The last known mode and interface type could be correct while association or IP provisioning remained unconfirmed. The old failure path exited before producing the derived inventory. The reported 0.00 dBm is a driver reading. The available evidence does not establish the cause of lost association.

The candidate uses the existing shared lock and mode transition. Before native survey entry it verifies the current managed connection using read-only queries under the lock. A failed preflight returns before any radio change. After listening, one bounded recovery runs, including on cancellation. Its receipt records the final stages and a bounded sequence of redacted polls:

| Stage | Acceptance evidence |
| --- | --- |
| Driver restoration | Known mode 4 can transition to 0. Read back mode 0 and `iw dev wlan0 info` reporting managed. An unexpected mode stops recovery. |
| Android Wi-Fi | Make one enable request, then read enabled status from Android's Wi-Fi service. |
| Association | `iw dev wlan0 link` reports a connected link. The receipt stores only the result. |
| IP provisioning | The interface reports a global-scope IPv4 or IPv6 address; tentative and failed duplicate-address checks are excluded. |
| Internet | Recorded as `not_tested`. Recovery sends no traffic to an external destination. |

The observation loop admits at most 15 polls, two seconds apart, and starts no new poll after a 50-second elapsed budget. Each recovery command has a three-second timeout and a one-second termination grace. An already-started poll can finish past the budget. The final receipt records reported transmit power when available. Zero power by itself neither proves failure nor clears a failed stage. Unknown or failed required stages stop the series. Partial logs and processed coverage survive. Fresh imports refuse an explicitly unverified recovery receipt. Legacy reports without receipts remain readable and importable with historical recovery unknown.

### Physical acceptance

1. First inspect the operator-reported fifth directory and logs locally if desired. Preserve originals, record only stage outcomes, counts and times in the handoff. The new receipt format cannot retrospectively measure missing stages.
2. On an independently approved side-by-side install, open a **synthetic** recovery JSON, compare against the terminal view, check return navigation, permissions, the report folder and a higher-version same-signer APK update with synthetic data. The OS grants read access to the selected dedicated directory. The app opens only three named summary files. The optional direct Termux grant has broader OS capability. Copy mode works independently.
3. Only after separate approval, try **one** local native pass with the operator present, starting with a verified managed connection and a separate recovery path. Confirm driver, Android enablement, association and usable IP. If any stage fails, stop, retain the directory and check Android's Wi-Fi settings locally. A manually authorized recovery is a separate action. Repeat scheduling only after that single-pass test.
4. Return to the prior preview to roll back the GUI. If a later backend installation was separately approved, restore its exact installer backups, including removal only of newly introduced tools when appropriate. Preserve surveys, archives, SQLite inventories, frozen references and evidence directories.
