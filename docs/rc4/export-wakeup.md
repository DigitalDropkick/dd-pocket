# Local export queue follow-up

The OnePlus acceptance build is product `948154a5e42417c84c134b38f21ff8d1712d7ee3`. This separate source branch prepares an export scheduling correction for a future owner-signed update. During RC4 acceptance on Android 13, closely spaced completions left one of three new sessions pending beyond 75 seconds. The immediate job had ended and the periodic job remained scheduled. **Evidence → Retry pending** exported the retained session.

Two implementation details allowed that delay. RC4 scheduled work inside the transaction that sealed and queued a survey. A worker using another SQLite connection could read before commit. RC4 also skipped scheduling while an existing job owned the same ID, then read a single set of up to 32 rows. Work arriving after that read could miss the immediate run.

The follow-up commits the queue row atomically with the completed survey and submits the immediate signal after commit. Each signal is a JobScheduler work item on a serialized worker. Further signals can join the running job, and Android closes the queue when the last item has been acknowledged and another dequeue finds it empty. A pass advances through pending row IDs, records individual failures and continues. App startup recovers pending work. A persisted periodic job and SQLite retain responsibility across process death and reboot. On Android 13 the immediate work item is transient. The export format and hash checks continue to use the RC4 code. [Android JobScheduler](https://developer.android.com/reference/android/app/job/JobScheduler#enqueue(android.app.job.JobInfo,%20android.app.job.JobWorkItem)) · [Android job completion](https://developer.android.com/reference/android/app/job/JobParameters#dequeueWork())

## Reproduction and verification

Select a disposable API 33 emulator with SQLite and the Android test beacons enabled. With the RC4 release-source debug APK, the regression seeded 65 synthetic completed sessions, tapped **Retry pending** once, and found 33 of 65 still pending after 20 seconds. With the follow-up debug APK, one tap exported all 65. The test independently verified every ZIP and its inner JSONL checksum, all 65 original session records and a lost-receipt retry with no duplicate. The follow-up also recovered the previous run's pending records.

```bash
gradle -p android --offline --no-daemon --max-workers=2 :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
ANDROID_SERIAL=emulator-5582 python3 tests/export_wakeup_emulator.py android/app/build/outputs/apk/debug/app-debug.apk
```

The regression rejects physical devices. The build and this backlog test passed on the Acer. The next release integration needs a version code above 4, a newly pinned unsigned artifact and owner signing before physical deployment. The installed RC4 kit retains its original checksum.
