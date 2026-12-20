# Packet evidence and offline replay

## Reproduce the original mismatch

On the isolated Android 13 virtual controller, advertise the synthetic type 07 vector from
`tests/fixtures/rc3/radio-id.json` while Live has no recording. The code 55 tree displayed
“Payload unavailable”. Its saved path included the company data. The same mismatch occurred
with type 10. Temporary callbacks discarded the bytes before the detail screen inspected them.

The decoder now runs on the combined Android scan record in memory. Only bounded rule IDs,
offsets, lengths, the rule revision and availability states survive on a temporary row.
A saved copy with the same event key can replace the temporary sample in memory. A later
packet at the same address has its own facts. Earlier formats appear separately. A temporary
reading can expire. A timed recorder, its last committed reading and its current health are
independent. Use **Receiver coverage** to distinguish them. A screen-off filter can restrict
callbacks and a silent interval is inconclusive.

## Evidence contract

* A projection belongs to exactly one installation/cursor envelope. Keep the original source,
  original session, handset or external receiver and measurement time from that envelope.
  A version is a decoder version. The handset database stays at schema 13 and the station at v1.
* Each fact is `[rule ID, byte offset, length]`. Offsets are zero-based within the combined AD
  data. A negative offset means the platform supplied a parsed value. The offset for a company
  is past its two-byte little-endian ID. The offset for an Apple subfield is its type octet,
  and its length is the bounded value length. The original can contain multiple fields.
* A claim describes the broadcast. A company code alone identifies an allocated identifier.
  An address, a matching model field, matching signal movement, a bond and an operator review
  carry distinct meanings. No decoder assigns ownership, adds a baseline or links rotating
  addresses. Unknown bytes remain in the original according to existing retention policy.
* Full and incremental private originals and private rolling windows carry an optional
  `interpretation` sibling. A shareable record, including a name-only projection, cannot
  substitute for an original. Diagnostics are aggregate. No derived rule or observed value
  is printed in `summary.txt`. Operator notes require private context. Radio snapshots and
  normalized copies never add to USB packet counts.
* Local reanalysis reads each ZIP member, checks SHA-256 and streams the journal. A sparse
  period uses the manifest's half-open time interval. Elsewhere an unexplained missing cursor,
  bad order, duplicate record or conflicting original is an error. A later removal can explain
  a gap. Manual backfill never advances the live sync cursor.

## Interpreting receipt warnings

The offline report's `ble_receipts` section counts final recorder reports inside the export. A successful report can flag probable dual delivery, an earlier build with possible unaccounted overlaps, or one or no delivery path. An unverified report has incomplete or contradictory fields. Period exports may contain observations without a final receipt, or a receipt without its entire run. Neither a missing receipt nor a zero-overlap report establishes complete reception.

## Commands

Use an owner-only directory outside the checkout. The optional per-record output contains
private references. Choose a fresh filename. The default output contains counts only.

```sh
python3 tools/sync_radio_id.py --check --meshdeck "$MESHDECK"
python3 tools/pocket_sync/reanalyze.py "$ZIP" --sha256 "$SHA256" --private "$PRIVATE/first.jsonl"
python3 tools/pocket_sync/reanalyze.py "$ZIP" --previous "$PRIVATE/first.jsonl"
python3 tools/pocket_sync/history_pull.py --folder "$PRIVATE/stage" --analysis "$ZIP" --sha256 "$SHA256"
python3 tools/pocket_sync/history_pull.py --folder "$PRIVATE/stage" --reindex
python3 -m unittest discover -s tests/e2e -p 'test_radio*.py'
```

The writer adds disposable `broadcast_fact` and `broadcast_progress` tables. Each successful
refresh visits up to 8,192 existing rows, including when the cursor is unchanged. Offline
`--reindex` finishes outstanding work using short commits. An older reader ignores these tables.
A new reader encountering an older index or stale version can use the original on its current
page. Restore the previous writer or reader to roll back. Keep the immutable blocks and
installation cursor. Never copy the database without a consistent SQLite backup.

For a new rule, update the catalog and Python parser in `tools/pocket_sync/radio_id.py`,
the Android parser in `android/radio`, the common vectors and the rule source notes together.
Increment the revision and run the sync tool with `--meshdeck`. A check-only run detects drift.

## Check a saved Sweep

A Sweep ZIP can close before a final batch of native beacons reaches the journal.
Keep the original archive, including its status and limitations. Compare it to a
current v1 Pocket history copy before deciding which measurements are missing.
The command works offline in this checkout. It uses the same public-field decoder
and original reading signatures as the station.

```sh
python3 tools/pocket_sync/sweep_audit.py "$SWEEP_ZIP" --history "$PRIVATE/history.sqlite3"
python3 tools/pocket_sync/sweep_audit.py "$SWEEP_ZIP" --sha256 "$SHA256" --private "$PRIVATE/sweep-facts.jsonl"
```

* The archive is checked against its member checksums and counts. The optional
  outer digest should come from a trusted copy. Original native ZIPs are checked
  as opaque members. No capture contents are opened, extracted or counted twice.
* Default output gives totals only. Private output is a new owner-only file. Use
  its archive digest, member, one-based line, session and measurement time to find
  an original. A missing external receiver is null in both offline readers. A
  previous projection using the older handset fallback can be compared against
  the exact same original. Corrections are counted separately.
* A Sweep v1 archive carries no installation ID. A session needs matching original
  evidence in exactly one installation. Missing or ambiguous anchors stay unverified.
  Comparing a collection spanning multiple matched installations fails closed.
  Counts preserve multiplicity even if two receiver events have identical content.
* `same_rows` covers the matched journal rows only. A true result can coexist with
  limitations such as a missing channel receipt or attached native archive. Check
  `limitations`, `zip_only`, `history_only_by_source` and the last successful
  private sync. A source imbalance alone cannot establish RF loss or its cause.
  The tool never imports, repacks, acknowledges or updates either input.

## First regression

The disposable API 33 application on the new branch showed a proximity model candidate and
a Mesh Secure Network beacon during a simultaneous 30-second recording. A changed type 10
payload on the first synthetic address removed its previous model title. A cold launch showed
the saved beacon. All 186 advertisement projections matched the Python result in both full
and period exports. Of 190 journal rows, four were other events. The shareable copy contained
no interpretation, test address or model title. The next incremental export was empty. The
second station import added zero. A read-only browser and CLI check agreed on the three titles.
These counts depend on callback scheduling. Use `tests/e2e/radio_live_gui.py` with the existing
netsim environment on a disposable AVD. Radio range, physical equipment and continuous
screen-off delivery require separate hardware evidence.
