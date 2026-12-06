# RC4.13 operational state and field acceptance

## RC4.12 audit before implementation

Starting product `206dd0b78ba1afb068479486f9a844e28248ad30`, handoff `6c1fc4804febdf70c266ed18d971078247d5ed25`. Their Android and backend sources match. The Acer read the installed OnePlus package as RC4.12 code 16 with its field recorder idle. The prior physical run reconciled 64,958 stored rows. That result establishes writer accounting for the tested receivers.

| Finding | Evidence at the start of this branch |
| --- | --- |
| Identity totals diverge at a fixed time | Executed the shipped radar SQL against three synthetic samples. A BLE advertisement aged 55 seconds and two frequencies for the same fresh Wi-Fi BSSID produced three eligible radar identities. Applying the overview’s protocol/address key and source freshness produced one current identity at the same timestamp. No physical data was used. |
| A high-rate source displaces others | Replayed the shipped global eviction query with one two-second-old fresh mesh packet followed by 24,000 BLE rows. The volatile window retained zero mesh rows. This reproduces loss from the projection. The original durable journal is independent. |
| Navigation owns temporary data | Source inspection: AwarenessActivity creates the in-memory database, closes it and resets the window in onStop. FieldCaptureService separately owns bounded durable recording. The existing physical recording survived navigation. |
| Baseline operations are fragmented | Source inspection: LiveDetails edits one identity through dialogs. SiteReview freezes and compares revisions. The reference and registry tables can support bulk selection, but none of these screens currently stages an interface-level change set. |
| Mesh history and topology | Source inspection: CommandActivity.lora renders at most 96 receipt packets. ReceiverService retains full per-session events and MeshArchive imports sealed journals. The native reader does not project the complete node database. A hop decrement establishes relay evidence but does not identify the last transmitter. |
| Processing latency | RC4.12 has no comparable snapshot sequence across views and no queue-to-projection timing for its shared executor. The earlier handset run measured journal delivery. Worker contention and its magnitude still require instrumentation. |

The development order is shared state and instrumentation, site membership editing, LoRa journal views, then handset acceptance on the separately owner-signed package. Keep private captures and operator registry data off Git. Hardware results will specify the installed release and the receivers actually exercised.
