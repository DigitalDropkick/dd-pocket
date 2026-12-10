# DD Pocket engineering standard

DD Pocket is Digital Dropkick's private, offline-first instrument for authorized environmental observation. Read GOALS.md, PLANS.md, STATUS.md, DEVICE.md, FEATURES.yaml and the latest engineering log before working. The newest product may be on a feature branch. Preserve the installed application identity, owner-controlled signer and historical data. MeshDeck has its own repository, radio ownership and release cycle.

## Start with the operator's workflow

Inspect Git refs, local changes, target package, schema, receiver readiness and the available recovery path. Preserve a content-addressed checkpoint before a release or migration. Use a dedicated branch. Operate the original screen and inspect its resulting durable records before fixing a defect. Explain failure, recovery and next action in the screen where the operator needs them. Make starting a recording, checking freshness, stopping and reopening the saved result reachable from the same workspace wherever possible.

Record a feature ID, permissions, dependencies, inputs, outputs, persistence, failure behavior, recovery, tests and evidence for every changed capability. Update the inventory and run `python3 tests/e2e/catalog.py`. Exercise the complete relevant lifecycle, including interruption, restart, export readback and a repeat. For every defect record expected and actual behavior, reproduction, the correction, regression and remaining physical work. Keep independent fixes in separate commits.

## Measurement and validation

Preserve the original source, receiver, session, identity, units, measurement time, ingestion order and raw reference when available. Record unsupported or missing fields. Keep derived state, historical imports, demo data and live reception distinct. An observed address is an advertising identity. Receiver coordinates and receiving-link strength describe the receiver. Keep equipment verification, familiarity and site expectations independent and reversible.

Use synthetic fixtures and disposable emulators for failure injection, disk-full tests and migrations. Confine fixtures to the debug package and positively identify the emulator before any destructive test setup. Inspect the app's own receipts, saved rows, exports, manifests and checksums. Source review and compilation do not establish a working workflow. Record each evidence boundary and tested commit. Publish only synthetic data and aggregate field results. Never commit private inventories, GPS, messages, captures, credentials or signing material.

## Physical acceptance and release

Use the OnePlus within the authorized operation and verify its current state first. Preserve current use, battery and observations. Request owner intervention together for radio attachment, USB permission, movement, antenna changes and a transmission from a second owned radio. Native Wi-Fi changes require the existing shared radio lock, a bounded survey, verified independent management/recovery and owner authorization. Inspect wifiup, monbt, monlab, monobserve and the common recovery code before any change. Keep ordinary Android scanning independent. No packet injection, decryption, device probing or privacy bypass.

A candidate needs a cleanly reproducible unsigned APK, matching backend, migration/rollback rehearsal, automated gates and a release report distinguishing emulator, previous hardware and current hardware evidence. Record outstanding physical cases as blocked or partial. The owner signs privately. Keep a known compatible higher-code rollback path and the prior APK. See [validation](docs/validation/README.md), [engineering log](docs/ENGINEERING_LOG.md), [known issues](docs/KNOWN_ISSUES.md) and [rollback](docs/ROLLBACK.md).

The operator may start one bounded passive beacon sweep on the handset with local restoration as its independent recovery path. Verify the detached watchdog and saved starting Wi-Fi state before radio changes. Remote-led captures, channel holds and unattended cycles retain their independent connection check. Never interrupt a remote engineering session to test the handset-only path. [Operating procedure](docs/rc4/advanced-wifi.md)
