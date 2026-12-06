# Follow a signal from Live

The signal meter was introduced in **DD Pocket Internal 0.6.0-rc4.6**, Android version code 10. It follows one exact identity from either the compact or expanded radar. RC4.10 adds **Classify device** and **Site baseline** inside the same meter. [Current controls and examples](capture-controls.md)

1. Open **DD Pocket Internal → Live**. Give the selected source its normal Android permissions. A triangle represents a Bluetooth advertisement and a square represents an Android Wi-Fi BSSID. If several symbols overlap, choose the row for the intended identity.
2. Tap the symbol, then **Open signal locator**. The header identifies the source and address. The large number and meter show the median of up to five fresh RSSI measurements in dBm. The fill scale runs from −120 to −40 dBm and clips at either end. The number retains the underlying measurement. For example, −55 dBm is stronger than −75 dBm. Each radio can report at a different rate.
3. For tactile feedback, select **Vibrate when the signal strengthens**. The locator takes an initial reading quietly. A new timestamp and a rise of at least 4 dB from the recent low or previous pulse can trigger a short tap. Pulses are spaced at least 2.5 seconds apart. Android’s touch-feedback settings apply. A new session starts with vibration off.
4. Walk a few steps while following an owned device and pause for new readings. The measurement timestamp and trend help you see whether reception changed. Reflections, walls, receiver orientation and the transmitter’s own power can also change RSSI. The phone measures neither bearing nor distance.
5. When the newest measurement is older than 30 seconds the fill clears, **No fresh reading** appears and feedback becomes unavailable. The history can still show samples from the preceding five minutes. Android Wi-Fi discovery may have quiet intervals longer than 30 seconds. Close with **Done** to return to the radar.

A nearby advertising identity, a known equipment assignment, an expected site observation and a connection to the network are distinct records. Use **Add to site baseline** for an expected identity and **Add to existing device** or **Register as new device** when there is supporting equipment evidence. A quiet session covers the selected sources and the time the phone could receive them. [Unified radar, enrollment and site baselines](unified-live.md)

## Reproducible checks

The selected-signal regression runs on a disposable API 33 emulator with Android platform tools, a running local netsim HCI transport and the existing Bumble and uiautomator2 fixture environment. Supply a debug APK built from this branch and choose the emulator explicitly.

```bash
ANDROID_SERIAL=emulator-5594 python tests/signal_meter_emulator.py \
  android/app/build/outputs/apk/debug/app-debug.apk
```

The test taps a virtual AP symbol and verifies a fresh dBm measurement. It then opens the meter for a virtual BLE advertiser, enables haptics, stops advertising and checks that both the fill and haptic control become unavailable when the sample expires. JVM tests exercise fill limits, new timestamps, strengthening, cooldown, long gaps and re-enabling. A physical walk and a felt pulse require an operator with the installed phone. [Synthetic Wi-Fi meter screenshot](screens/unified-live/05-signal-meter.png)

## Owner update and rollback

The version 10 APK uses the existing package, signing certificate and database schema 6. After signing on the Acer, install the verified APK in place while collectors are idle. The RC4.5 owner kit remains the rollback checkpoint. To restore that interface while retaining current app data, rebuild its reviewed code with schema 6 and a higher version code, sign with the same key and update in place. [Owner signing instructions](../internal-signing.md)

## OnePlus acceptance

Choose an owned AP or an independently identified BLE advertiser on Live. Confirm that the locator shows its saved name, exact identity, a newly measured dBm value and advancing timestamps. The operator can enable vibration and vary reception to check a felt pulse. Record the screen result and the tactile result independently. Keep field screenshots and operational addresses in the private Acer evidence folder.
