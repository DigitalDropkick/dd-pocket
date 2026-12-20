# DD Pocket validation

The working ledger is [FEATURES.yaml](../../FEATURES.yaml). Each entry declares what opens it, what it consumes, what it stores and what can be claimed from the available evidence. Shared subsystem defaults are inherited by name. Run `python3 tests/e2e/catalog.py` for derived counts and uncovered entry points. Keep hardware and emulator receipts separately attributable to the build tested.

For an operator workflow, record the entry control, configuration and starting state. Record live progress, navigate away and back, stop or wait for timeout and inspect the saved result. Reopen after process restart, run the export, independently check hashes, counts, stable IDs and units, then repeat. Mark a partial lifecycle with the specific missing steps. Use the [operator checklist](operator.md) for physical work and the [engineering log](../ENGINEERING_LOG.md) for run results. No operational captures belong here.

A green CI run certifies only the tests that ran. Re-run blocked physical cases on the signed candidate and record aggregate results before making field acceptance claims. Checkout the validated product lineage for future releases. Older independently maintained branches adopt these requirements through normal reviewed integration.

## Running the checks locally

From the repository root, run the following with Python 3.11 or newer and PyYAML available. The backup and disk-limit fixtures use temporary local databases.

```bash
python3 tests/e2e/catalog.py
python3 tests/e2e/backup.py
python3 -m unittest discover -s tests/e2e -p 'test_*.py' -v
```

Build Android with JDK 17, Android SDK 35, Build Tools 34.0.0 and Gradle 8.9. The [integration workflow](../../.github/workflows/integration.yml) records the exact backend and SDK checks and AVD setup. Use a disposable API 33 emulator and the separate debug application for the following. The first migration command expects the old and new debug APKs, signed by the same local debug signer, and a fresh AVD. The GUI gate seeds its own debug fixture.

```bash
gradle -p android :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease
export ANDROID_SERIAL=emulator-5554
python3 tests/e2e/migration.py /path/to/rc416/app-debug.apk android/app/build/outputs/apk/debug/app-debug.apk
python3 tests/e2e/release_gui.py android/app/build/outputs/apk/debug/app-debug.apk
```

The catalog gate checks unique workflow IDs, evidence paths, required metadata, all manifest components, native utility entry points, fallback collector files, release scripts and production Java classes. A matching source file maps a feature to its implementation. Only a separately recorded test establishes behavior. New screens, dialogs and failure paths must extend the relevant workflow and its acceptance record.

The hosted API 33 emulator uses SwiftShader at 720 × 1280 and 280 dpi. This keeps the
logical dimensions of the prior 1080 × 1920 at 420 dpi while reducing the number of
pixels drawn in software. Only on that disposable emulator, disable transition
animations and use a hardware keyboard so the soft keyboard's contacts prompt
cannot cover the GPS form. Check gestures against the viewport. Validate site selection from
the saved reference before navigating back. Snapshot eligibility uses the actual
five-minute cutoff at hold time, including when a previous fixture expires during
the test. Keep the real recording, freshness and expiry timers intact. Separately
exercise the handset layout at 1080 × 2400 and with larger text before field acceptance.

The hosted pipeline uploads an unsigned candidate only after the GUI and integration jobs pass. Signed physical acceptance remains an explicit separate release gate. Review build-specific results in the [engineering log](../ENGINEERING_LOG.md).

The GUI suite requires uiautomator2, Pillow and cryptography. Exact versions are pinned in the integration workflow. Its offline receipt check creates a temporary key in memory for a synthetic station and verifies a saved fixture ZIP through the Android file picker. The additional Bluetooth inventory test needs a disposable emulator with a reachable netsim controller, Bumble 0.0.236 and the same GUI dependencies. Point `XDG_RUNTIME_DIR` at that emulator's netsim runtime, select the AVD with `ANDROID_SERIAL`, then run `python3 tests/e2e/advertiser_inventory.py`. All generated addresses and observations stay in the debug installation. [Receipt workflow](../../tests/e2e/sync_receipt.py) · [BLE inventory workflow](../../tests/e2e/advertiser_inventory.py)

To check historical BLE imports, select a disposable Android 13 emulator with the debug APK installed and run `python3 tests/e2e/report_library.py`. It opens both supported report versions through Android Files, checks dated and undated sample totals, exports the originals and repeats the imports after restart. [Historical report workflow](../../tests/e2e/report_library.py)
