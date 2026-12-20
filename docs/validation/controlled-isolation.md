# Controlled BLE isolation

This extends [field.ble-isolation](ble-isolation.md). The previous workflow needed a tap at each move. A receiver annotation restarted its countdown and split a movement interval. A saved run could offer a baseline it could no longer record. The new workflow keeps receiver annotations separate, checks the active recorder and offers hands-free prompts.

## Field procedure

1. Keep the OnePlus stationary with Bluetooth on. Use an independent 15-minute saved BLE recording and leave Classic inquiry off. Start only when the recorder has just saved a reading. The experiment uses that recorder and never starts or stops a scan.
2. Open **Live → BLE isolation and saved comparisons** and choose the collecting run. A completed run allows raw pair comparison. Choose a saved test to review its markers.
3. Edit the item order, initially headphones, iPad and iPhone. In **Select test addresses**, optionally choose one exact address for each of your items. An advertised name is a clue. Keep the address visible and choose only known fixed references. A target cannot double as a reference. Renaming an item requires reselecting its target.
4. Leave hands-free off for manual taps. For hands-free, check notification volume and keep the panel in front. Choose **Start baseline**. After two minutes move only the indicated item away. Bring it back after one minute. Leave it in place for another minute. Repeat for each item. The three-item plan takes eight minutes.
5. One tone requests away and two request return. Text and accessibility cues accompany the timer. Android may suppress tones. Keep the display visible. Mark **Receiver moved** if the phone shifts. **End test now** ends only the experiment.
6. Open **Review or correct steps**. Confirm each movement you actually made. Enter zero to confirm the original time, or a signed offset in seconds from that original time. Mark a missed step if you skipped it. Leave uncertain times unconfirmed. **Undo review** restores the original mark and preserves the review history.
7. Reopen the saved test after the recorder has flushed its last readings. Repeat a promising test with the same selected item and exact address in a separate recording. Follow the three highest-priority checks at the top of the report.

## Timing and support

Hands-free prompts require a focused panel. Closing it stops cues. **Resume** checks the same recording, boot count and elapsed clock. Overdue boundaries can be recorded as plans while that recording is active. Cues more than three seconds late are skipped. A wall-clock change greater than two seconds relative to elapsed time, reboot or recording closure halts advancement. End and review that interruption. A clock reversal uses a flagged end one millisecond after the last mark when a chronological end cannot otherwise be shown.

The raw table uses half-open measurement-time windows. It shows count, raw median dBm, min–max spread, change from the opening baseline, occupied ten-second bins, last-sample lag and largest gap including edges. Missing bins stay empty. The reference warning compares each fresh reference with its original baseline. Two or more shifts of at least 6 dB trigger the simultaneous warning. Sparse readings can trigger a warning and remain unsuitable for a controlled comparison.

Overlays compare each selected target and fixed reference in the immediately preceding phase, away phase and return phase. For the second and later items, the preceding phase is the previous item's return. Missing windows break the line. The numerical legend remains available alongside the plot.

A trial needs operator-confirmed movement boundaries, at least one fixed reference, a stationary receiver and no interruption. All three windows must each span at least 30 seconds with at least three occupied epoch-aligned ten-second bins and no gap over 30 seconds including edges. A fixed reference shift of 6 dB or more in either comparison blocks support. A candidate response needs a fall and recovery of at least 6 dB and a return less than 6 dB from the initial level. These screening thresholds are review aids. They imply no range, bearing or identity.

Agreement requires the same selected item label and exact address in different, non-overlapping recordings. A contradictory supported trial blocks agreement. The check queue puts disagreements and incomplete trials first. Pair verification and exclusion are reversible, local operator notes for that pair and session. No test modifies equipment assignments, original observations, Home membership or other baselines.

## Receipts, export and recovery

The existing private `isolation/v1/<id>` receipt retains `session`, `started`, `items`, `references` and ordered `marks`. New tests also freeze `timed`, `targets` keyed by zero-based item index, `boot` and `started_elapsed`. Each new mark records `kind`, `basis`, `at` and `recorded_at`. The optional `planned_at` and `cue_at` distinguish scheduled time and a requested cue. A requested cue gives no assurance it was heard. A planned timestamp never proves movement.

Completed tests seal their source marks and `ended`. Operator corrections append to `edits`, with raw mark `index`, `action`, review time `at` and operator `basis`. Only `correct` supplies `actual_at`. The latest action per mark determines the derived view. Crossing time boundaries is rejected. The older manual format remains readable. Use a complete private export with originals and context enabled. An overlapping period export may include only part of the measured evidence. Treat missing data as unknown.

No schema upgrade is required. Before a rollback, finish the experiment and retain the private export and verified database backup. Older apps can read source marks but may ignore corrections and interpret planned marks as manual. Use a compatible reader for timed evidence. Never overwrite the journal to undo a review.

## Reviewing a saved phase on the station

In a compatible MeshDeck history view, open the same survey and expand a phase. Tap the plot or move the elapsed-second slider. Hide a reference temporarily to reveal an overlapping trace. The readout shows one-second means and sample counts. The full phase summary uses the median of raw readings. With a private history folder selected, `python -m meshdeck.pocket_history --session SESSION --phase-traces` prints the same seconds. A phase can have usable recent samples and still have limited support. Review gaps before drawing any conclusion.

## Verification

From the Android project directory with the repository's configured Gradle environment, reproduce the unit checks with

```sh
gradle --offline :app:testDebugUnitTest \
  --tests com.digitaldropkick.pocket.IsolationTest \
  --tests com.digitaldropkick.pocket.ControlledIsolationTest
```

Synthetic fixtures exercise overdue cues, edits, undo, receiver markers, legacy receipts, clock discontinuities, missing and stale data, internal gaps, mixed references, multi-item ordering and contradictory repeats. Physical cue delivery, real movements and field performance require separate validation.
