# Device ID and Find

## Using the instrument

Open **Device ID** in the bottom bar. The three counters count verified physical assets, familiar radio identities, and identities needing review. A verified asset with two active interfaces appears as one card. **My devices only** requires explicit ownership in addition to a verified registry association. A sparkline shows the most recent 30 seconds of measured signal on the named source. Other interfaces and receiver measurements are individually selectable. Fresh measurements without RSSI still appear in the list.

1. Tap **To review → Compare record** on an identity. Read its full identifier from your equipment, its management app, or an existing pairing for that same radio role. A Wi-Fi observation needs the AP's BSSID for that band.
2. Tap **Check match**, select existing equipment or create an asset, and optionally check **This is my device**. **Save verified match** commits the exact assignment and its proof. Other interfaces require their own evidence.
3. Tap **Evidence** for source, historical sessions, saved measurement count, elapsed-time evidence, comparison fields and ledger evidence. **Device details** opens the existing classification, baseline, and removal controls. Registry and site membership are independent.
4. Without an independent identifier, use **Guided BLE comparison**. Select the owned equipment, run baseline/on, off and restored/on windows, then **Review changes → Repeat cycle**. The comparison reports coverage and independent same-radio controls. A single sparse sighting or a change to a different address stays unresolved.

**Shared advertisement formats** reports current BLE identities with the same public company IDs and advertising field types. A probable host-record candidate requires an exact address in an authorized controller or pairing record. The role is displayed for review. An exact verified interface can show a changed advertised name, company ID or AP SSID. The registry retains its assignment while the Device ID review queue displays the discrepancy. Hidden names and absent optional fields supply no contradictory evidence. The comparison profile comes from measured fields present when the operator verifies an exact record. Existing older assignments may lack a saved profile.

**Radar** shows what the receivers currently hear. **Waterfall** shows how those readings change over time. **Find** follows one selected interface on one receiver. Choose **Device ID → Find enrolled equipment** to start while the device is quiet, or tap **Find** on a verified card. **Open Find** also appears in Signal Locator.

## Signed OnePlus field check

The stationary OnePlus on owner-signed code 33 displayed 28 current radio identities on Device ID. **Find enrolled equipment** opened two existing verified assets. A quiet BLE interface showed **Insufficient evidence** and zero samples. A currently visible access point in the verified group showed one measured Android Wi-Fi RSSI sample. The operator can open either asset without changing its registry entry. These checks exercised the live and no-measurement states. A single scan provides insufficient evidence of a signal trend. The controlled walk and power trials remain pending.

## Reading Find

The number in the gauge is smoothed received power in dBm. The screen labels the latest raw value, baseline and strongest sustained measurement. The pale arc shows a variability band that widens as observations become sparse or age. The figures describe the handset or receiving radio. The displayed quality describes measurement consistency. A verified equipment record supplies identity confidence separately.

Walk a few steps, pause to gather several transmissions, then **Sample this spot**. Name the room or spot and select where the receiver was held. **Rooms & floor plan** supports named plans, manually drawn rectangular room outlines, manually placed points, relative signal bars and measured-point heat colors. Unmeasured areas of the plan are blank. Room bars use the median of saved stops. **Best measured spot** retains the strongest explicitly saved stop for the selected plan, receiver, source and identity across restarts. A single phone does not supply an azimuth or exact range. Receptions routed through an unresolved or relayed LoRa path stay out of the originating-node Finder.

**Pause display** holds the live view while collection continues. **Set signal baseline** uses a fresh sustained reading. Vibration and sound are optional, driven only by new reliable measurements and rate-limited by received strength. **Home → Replay a session → select a trace → Recorded observation → Find replay** uses the same gauge and signal analysis with the session clock. Play, pause, speed, and timeline controls apply to replay. It writes no live observation, room sample or registry entry.

## Engineering evidence

The processing path uses source and receiver-specific time bins with a median per bin, a variability-sensitive short filter, a slower reference, a multi-interval direction vote and hysteresis. Duplicate timer ticks and multiple observations in one bin cannot establish a sustained trend. Lost or sparse signal withholds feedback. A receiver gap resets the trend. The live window is bounded per source and the reader reports when its 4,096-record inspection limit is reached. Replay derives baseline and best from the displayed historical window. Live Find retains the search baseline and best until the search closes. Saved room stops are private application preferences and survive an in-place update. The existing full SQLite evidence export excludes these preferences. Back up application preferences together with the database when protecting floor plans and measured stops.

The owner-supplied archived BLE data contained 168,135 advertisements, 1,577 exact addresses, and 575 singletons. The owner's verified stationary radio contributed 5,413 readings across 24 recording series. Of 3,245 consecutive pairs up to a second apart, 876 changed by at least 6 dB. For 3,205 pairs with sufficient evidence on both sides, the short filter changed by 6 dB or more once. Of 5,330 usable sample updates, 5,281 reported stable, 21 stronger and 28 weaker. The archive has no annotated path or true transmitter positions. These counts quantify suppression of short fluctuations. Physical search accuracy and walking response time require a controlled trial.

The local reproduction uses the owner's existing export, an exact verified BLE registry record and the built Java classes. It emits aggregate counts. Keep the ZIP and all identifiers in private storage.

```sh
python3 tests/finder_archive.py /path/to/private-export.zip --asset 'equipment name' --jdk "$JAVA_HOME" --json-jar /path/to/json-20250517.jar
```

## OnePlus acceptance

1. From the new owner-signed release, choose a stationary owned beacon under **Device ID → Find**. Keep the same interface, receiver orientation and power setting. Hold still for 60 seconds. Record stronger/weaker indications while stationary.
2. Have a helper place the device at one of two named spots. Walk a repeatable route, pause at each spot, save it, and compare. Time three searches from opening Find to physically locating the asset. Count sustained wrong-way indications separately during the approach and retreat legs.
3. With an owned accessory that is safe to switch off, check signal loss and silence of haptics/audio. Restore it and time first reception and first reliable trend separately. Leave production radios and input peripherals in service.
4. Rotate the handset, return from the background and reopen the app. Verify that room points and identity assignments persist. Record any interrupted unsaved search. Compare battery consumption over the same duration and screen brightness with feedback off and on.
5. Have a second authorized receiver observe the same device only in a later controlled trial. The data model separates receiver-specific measurements. Room probabilities and multi-station calibration have no physical acceptance yet.
