# Two managed receivers

Pocket RC4.44 (69) and Sweep 0.4.3 (12) keep database schema 13 and the RC4.43 backend.
The signed RC4.43 (70) and Sweep 0.4.2 (13) return pair is for recovery only.

## Setup

1. Bring up Tailscale on each enrolled handset. Keep the receiver placement fixed and
   label the ends A and B. In Sweep open **Station setup** or **Settings → Station**.
2. Choose **Load station profile**. Select the local public profile for that installation.
   Verify the station certificate fingerprint with the private engineering copy and
   tap **Link station**. This authorizes delivery only for new station recordings.
   **Use local archives only** saves without transfer. The normal Sweep controls
   retain their own settings.
3. **Start station** runs BLE and managed Wi-Fi in separate 15-minute archives until
   stopped. Screen-off advertising type filters are the default. A phone that suspends
   them can try **Station → Try compatibility filters**. This keeps the general
   subscription and changes the second to explicit public company and service filters.
   The selection favors some formats. It cannot establish absence or equal sensitivity.
4. **Stop and save** closes the last interval. Check the archive receipt and latest
   measurement times for both receivers. A queued upload retains its files and retries.
   **Pause delivery** affects future transfers. Changing profiles holds older tickets.
   Android idle scheduling and connectivity can delay delivery. After a reboot, thermal
   stop, storage hold or forced stop, check conditions and start again manually.

A station saves public advertising data including identifiers, names, signal levels
and original scan bytes. Android callbacks may describe pairing of the observed
advertiser. Station mode omits separate phone bond inventory, GPS, USB, Classic, root
monitoring, motion context and automatic site enrollment. Only Sweep receives network
permission. Pocket hands the signed companion two read-only descriptors. The destination
is a private Tailscale address with an enrolled certificate. The companion checks the
certificate, installation and response, and follows no redirects.

On the station the dedicated intake requires the configured tailnet peer, matching
installation and exact model. Keep its private key on the station. Intake validates
both ZIP digests, members, source sessions and the independently reconstructed journal
before confirming the stored row count. Look under the separate receiver histories.
The primary sync may contain the same OnePlus recordings. Never add the two totals.
Neither a missed interval nor an old archive proves that the environment was quiet.

## Operational limits

External power is recommended. At 5% battery, 39°C, Android thermal warning, unknown
health inputs or less than 1 GiB available the recorder stops. Delivery can wait for
safe conditions. Large archives above 64 MiB per file stay local for manual review.
Preserve originals when freeing space. No history is automatically pruned.
Keep the station service separate from the read-only dashboard and radio daemon.
The desktop and station rollback copies should be verified before updates. Pause
delivery and stop the station via Sweep before using a higher-code signed return pair.
Do not clear storage or change sync checkpoints. Already delivered archives stay in
the station store.
