# Environmental evidence

## What to trust

The OnePlus is the receiver. The Acer can reinterpret saved originals with radios idle. MeshDeck reads the resulting history. Keep the known signed handset, a debug emulator, an offline stage and a deployed web reader distinct.

* Look under **Live → Wi-Fi → details**, **Saved results → Wi-Fi → details**, and **Sweep → saved beacon → original frame**. A cached platform reading remains cached. A previous summary may be missing bytes. The private Acer replay can recover a fact only when the original survives.
* Under **Sweep → Settings**, **Record receiver movement hints** and **Request Mesh message and beacon filters** start off. Existing BLE, Classic, native and recovery settings continue to apply. The Mesh option adds two requested AD types. Android can decline filters or deliver unrelated types through either listener.
* **Receiver health → Phone** uses saved operating receipts. A gap, missing listener, late callback or failed write affects interpretation. Counts describe deliveries and commits. There is no hardware loss counter for uncaptured advertisements.
* **Live → BLE isolation and saved comparisons** separates scheduled prompts from confirmed movement. Use a fixed independent reference and review actual movements. Two quiet minutes followed by one minute away and one minute back per item are a starting protocol. Repeat plausible matches independently. Quiet acceleration cannot establish a stationary receiver. Keep verification and site membership separate.

## Save a powered repeat at a chosen time

1. In **Sweep → Settings**, enable **Repeat until stopped**, choose a recording cycle, then open **Stop and save when repeating**. **Manual stop** keeps the previous behavior. Choose a duration from 30 minutes to 12 hours, or **At a local time → Choose local stop**. This starts one survey. Review the exact day and time in the confirmation.
2. Keep external power connected. The timed repeat stops and saves at the first service check at or after the deadline, on lost power, an Android thermal warning, a battery reading of 39 °C or higher, or missing safety readings. Existing native authorization, power and recovery checks still apply. The last cycle can be short. Groups without sufficient reserve are skipped. A deadline cannot promise every channel or uninterrupted coverage.
3. During the run check both cycle time and **Auto-save**. Elapsed time includes sleep. A clock adjustment does not extend the run. Ambiguous daylight saving times are declined. If the clock or time zone changes, use the countdown. **Stop and save** still ends the survey early.
4. In **Saved**, check planned save, actual end, stop reason and **Coverage and integrity**. Wait for archive completion and verify the independent SHA-256. The Acer Sweep audit reports elapsed timing and early-stop causes under **recording.timed_stop**. Check actual fresh measurements on both sides of the cycle boundary.

Begin signed hardware validation with a supervised, powered and locked 20-minute managed control and a 30-minute stop. Check renewed BLE and Android Wi-Fi, warnings, receipt intervals and final ZIP. Test separately before adding GPS and native holds. An interrupted service or reboot can leave a partial result. Reconcile before starting again.

## Watch for declining reception within one session

A requested BLE mode does not guarantee a sustained delivery rate. In the private Sweep audit, look for **delivery_quarters** on the BLE or Android Wi-Fi child. MeshDeck shows the same counts under **Explore → Whole survey**. Each quarter uses fresh measurements while the recorder reports one closed listener interval, with at least a minute per window. Caches and measurements outside that interval are excluded. The largest gaps include the edges of each window. Empty quarters remain visible. An incomplete count, multiple intervals, interruption or inconsistent duration prevents the comparison. A difference alone cannot establish receiver throttling, interference or an environmental change. Compare the same fixed references and the operating receipts first.

## Reading a load report

IEEE 802.11 element 11 has five value bytes. Decode the little-endian station count, one utilization byte divided by 255, and the little-endian available admission capacity in units of 32 microseconds per second. The largest physically meaningful value is 31250. A zero is a value. An unavailable summary, omitted element in a complete frame, truncation, invalid length and ambiguous copies have distinct states. Android can expose a subset of information elements. A missing platform field alone does not establish a broadcast omission. Existing channel, width, family, standard, security and vendor features continue to use their prior evidence.

A synthetic value of 02 00 80 00 00 means two associated stations, 50.20% advertised utilization and zero available admission capacity. Several consecutive beacons may repeat the same reporting window. The report covers the advertising BSS. It cannot tell us who is present, traffic throughput, current idle time at the receiver or conditions between holds. An advertised neighbor in another band provides no proof of direct reception.

## Reproduce privately on the Acer

Use a new owner-private directory outside every repository. Obtain each digest independently. A period export and a complete Sweep ZIP have different contracts.

~~~sh
umask 077
python3 -B -m unittest discover -s tests/e2e -p 'test_environment_replay.py'
python3 -B -m unittest discover -s tests/e2e -p 'test_sweep_*.py'
python3 -B tools/pocket_sync/reanalyze.py "$PERIOD_ZIP"
python3 -B tools/pocket_sync/environment_replay.py "$PERIOD_ZIP" --sha256 "$PERIOD_SHA256" --stage "$STAGE"
python3 -B tools/pocket_sync/history_pull.py --folder "$STAGE" --reindex --reindex-source 'Bluetooth LE' --max-rows 512
python3 -B tools/pocket_sync/history_pull.py --folder "$STAGE" --reindex
python3 -B tools/pocket_sync/survey_compare.py "$STAGE" "$PRIVATE_NEW_HTML"
python3 -B tools/pocket_sync/sweep_audit.py "$CONTROL_ZIP" --sha256 "$CONTROL_SHA256" --require-repeat 20
python3 -B tools/pocket_sync/sweep_audit.py "$MIXED_ZIP" --sha256 "$MIXED_SHA256" --require-repeat 20 --require-native
~~~

Run the replay twice. The second pass should add zero links. On a staging copy of a fuller history the same projection can join exact original signatures. Keep the HTML private even though it uses per-report aliases and excludes names, addresses, coordinates and raw payloads. Look up the selected record ID using the **same** index. Comparison filters use Eastern time and recorded source links. Device identity, motion, comparable site, channel and screen state cannot be assumed when missing. Gaps include both window edges. RSSI and seconds occupied come from fresh measurements. Retained platform caches and native measurements outside the sealed interval stay out of those statistics.

The period importer only accepts matching closed headers. Header start and end do not prove a whole survey. A clipped or headerless session stays marked until authoritative sync. Each verified PCAP interpretation has the original signature, artifact digest, offset and revision. Retain the ZIP. The index is a lookup aid. Previous broadcast interpretations survive in broadcast_change with the change type and digest of the new value. Increment the decoder revision when changing a rule. Complete the global pass before presenting a new revision as fully indexed. Projection progress never advances the handset cursor.

## Validation boundary

Private period replay matched every eligible archived beacon. Copies of previously synced history retained matching readings, cursor, site assignments and identity digests. A source-scoped job followed by a paused and resumed global pass preserved historical titles and left no duplicate additions. The recovered period included clipped headers, missing headers and files without measured dwell. Original PCAP spans give only a lower bound.

API 33 debug tests used a disposable 1080 by 2400 display at normal and 135% text. They covered clock projection, the paired Mesh filter request, edited movement prompts, sealed beacon inspection, recovery checks and a schema 13 update and in-place return. Virtual advertisers reached both filter configurations. This says nothing about physical filter selectivity or incremental heat.

For a powered physical comparison, begin cool and supervised on independent USB data. Start a 20-minute repeating BLE and managed Wi-Fi baseline, with Classic, GPS, USB radio, native, motion, extra filters and balanced request off. Turn the screen off and save near minute 25. Require both fresh sources on both sides, stable guards, complete receipts and an independently verified archive. Repeat with balanced as the only change. Compare occupied seconds and worst gaps for the same stationary reference. Only then try a small native plan using the existing recovery path. Stop on any intervention and preserve the partial result. A previous BLE-only rollover alongside failed Wi-Fi restoration is insufficient for the mixed profile. No overnight test follows automatically.
