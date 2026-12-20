# Optional near-live station preview

The existing Pocket history installation includes an operator-only preview helper. The installer does not schedule it. Run the helper on the station as the owner of the existing private sync configuration and Pocket history folder. No new listener, pairing step, key copy or phone-side installation is required.

```sh
python3 -B -Es "$HOME/.local/share/dd-pocket-history-releases/current/preview.py"
```

The default reads once. Append `--watch` for up to eight read-only samples spaced 15 seconds apart. Sampling stops on failure, clock disagreement or a missed sampling window. Ctrl+C stops further reads. The helper has no option for a different target, SQL query, command or output path. It reuses the configured SSH host key checks and the existing field viewer's fixed, query-only, schema 13 SQLite aggregate. Each command has a seven-second timeout.

Only the latest sample is published atomically as `preview-v1.json` in the owner's history directory. It contains fixed category labels, counts, source timestamps, latency, open field and receiver run counts and selected signal minima and maxima. It omits addresses, names, labels supplied by devices or operators, payloads, coordinates, session identifiers and exception details. It does not open the history database or advance a cursor. The web process only reads this aggregate. It cannot initiate a sample.

The 60-second window counts recent observations in active Android field sessions, recent independent native beacon journal rows, and journal events from open receiver sessions. Cached scan rows, receiver fix counts, packet journal counts and status rows are context. The sampler cannot prove listening time, an eligible RF path or a scanner's current state. A gap can reflect a scheduled pause, delayed persistence or an unreachable handset.

MeshDeck hides the groups on failure or clock uncertainty. Measurements expire after at most 30 seconds and within the requested two-minute watch. Status disappears after two minutes from the last query. The latest private aggregate remains on disk until replaced. For rollback, stop the helper and allow the sample to expire. The previous reader ignores this file and the existing sync timer is unchanged.

## Synthetic checks

```sh
python3 -B -m unittest discover -s tests/e2e -p test_history_preview.py
python3 -B -m unittest discover -s tests/e2e -p test_pocket_field.py
bash -n tools/pocket_sync/install-history.sh
```

The tests use an in-memory phone database, simulated time and temporary directories. They cover one-shot and bounded polling, resume after suspended time, independent native beacons, stale runs, cache isolation, redaction, failed reads, clock disagreement and unsafe output paths. These tests do not establish live SSH availability or production deployment.

## Existing Acer relay installations

Where only the relay has an authorized connection to the handset, run the matching
MeshDeck field relay as its existing owner. From the installed relay folder, use
`python3 -B -Es sync.py --preview` once or `python3 -B -Es sync.py --preview-watch`
for the bounded comparison. This requires the corresponding Pocket writer modules,
MeshDeck evidence module and a compatible private station receiver. Verify these in
staging before rollout. Keep the normal sync timer unchanged. This path has a separate
lock. Only the aggregate travels over the existing pinned SSH connection. No keys move
to the station. An old receiver cannot display the sample. A failed connection can leave
the previous sample visible until it expires. Ordinary journal refreshes remain independent.
