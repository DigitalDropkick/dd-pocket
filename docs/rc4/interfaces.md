# Optional interfaces and local export lifecycle

DD Pocket owns its Android package, receiver implementation and private data. MeshDeck owns its radio, station management and analytics. Each application can be installed, developed, upgraded and operated on its own. DD Pocket opens DDM1 only after an operator starts a bounded local survey. It verifies the supported VID/PID, claims CDC interfaces without forcing another driver off them, and checks the configuration nonce and node identity. Simultaneous USB ownership is unsupported. Close any other client before handing the physical radio over. DD Pocket never contacts the Dell or QNAP. A second radio on the Dell is independent of DDM1.

## Local bundle

Evidence → Local export queue sets the destination. Android's local Downloads provider supplies `Downloads/DDK-Surveys` by default. The folder picker supports an alternate local document tree, including available removable storage. Cloud document providers are excluded. Each Android collector and each receiver survey has its own session ID and deadline. A BLE/Wi-Fi/GPS outing therefore has separate, independently complete, timestamped bundles. Historical native monitor-mode captures and frozen baselines remain in their existing Termux stores.

Each ZIP contains `survey.jsonl` and its `SHA256SUMS`. The JSONL starts with a session header followed by that session's complete recorded observations and receipts. Native USB bundles include metadata from packets, receiver fixes and transport events. Android bundles include scan records, local Bluetooth events when observed, and start/stop/failure evidence. Recorded identifiers, advertisement bytes and explicitly selected GPS are private environmental evidence. The operator chooses which local folder may expose those to their own synchronization software.

Manual export is available from a completed survey in Evidence. Automatic export is off until enabled. The app freezes a private copy, computes its SHA-256 and writes the local destination. It verifies the finalized file by reading it back. A retry finds the same session/digest and checks the existing copy. A mismatch leaves the job pending for investigation. App-private originals survive export, retries and remote acknowledgements. The first 16 hex digits of the complete ZIP digest appear in the filename. The full digest is in the local receipt. The job scheduler retries pending exports without an internet connection.

| Status | Required evidence |
| --- | --- |
| Pending | A session has been queued. It can remain pending when the selected storage is unavailable, a grant has expired, or integrity verification failed. |
| Exported | The local provider returned the exact SHA-256 of the sealed ZIP. Remote delivery is unconfirmed. |
| Synchronized | A locally imported, independently signed receiver receipt matches that exact exported session and complete ZIP digest. |

## Receiver acknowledgement v1

A future private station adapter can receive a ZIP from the operator’s existing sync tool over Tailscale, verify the full ZIP and its inner manifest, then produce this small JSON receipt. This milestone provides the verifier in DD Pocket. No daemon or deployment has been installed on either destination.

The UTF-8 JSON object carries `schema` equal to `dd-pocket-sync-receipt-v1`, the exact exported `session`, lowercase 64-digit `sha256`, a short ASCII `station` label, integer Unix `verified_at` seconds and Base64 `signature`. Sign the following ASCII bytes using ECDSA P-256 with SHA-256. Encode the DER signature in standard Base64. Include the final LF.

```text
dd-pocket-sync-receipt-v1
<session>
<sha256>
<station>
<verified_at>
```

In **Evidence → Remote synchronization receipts → Trust public key**, select the receiver’s public SubjectPublicKeyInfo PEM file from local storage. Compare its SHA-256 fingerprint against an independently obtained value. Use **Import receipt** on a locally delivered acknowledgement. An exact matching ID, ZIP hash, valid signature, and plausible timestamp are required. Reimporting the same receipt is idempotent. Receipt keys are independent of Android application signing.

## MeshDeck station file

The optional **MeshDeck export** writes station observation JSONL. Only fresh incoming RF with the supported radio transport and evidence of RSSI is eligible. The operator can separately include co-located receiver positions. Full private bundles, application preferences and legacy archives use different formats. An operator can independently deliver the station JSONL to their existing MeshDeck importer. [Reviewed import contract](https://github.com/DigitalDropkick/LoRa/blob/cb42d3bf6f091b5d78b962c5c973227c6c551990/src/meshdeck/observations.py)
