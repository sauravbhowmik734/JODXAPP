# JODX build versions

Every update moves one step forward: 1.9 -> 1.10 -> 1.11 -> 1.12 ...
Run `./gradlew bumpVersion -Pnote="note"` for every update. It edits
`versionCode` and `versionName` in `app/build.gradle.kts` and adds a row
below. Never edit the numbers by hand and never skip a step.

| Version | versionCode | Date | What changed |
|---|---|---|---|
| 1.78 | 78 | 2026-12-15 | Crash-safe downloads: queue saved to disk and restored, partial files moved from cache to app storage, sticky download service with restart alarm; unfinished files marked and swept on start (never adopted as corrupt), finished transfer saved at once so Finishing up resumes, atomic downloads index, waiting for internet no longer burns retries; smooth playback during download (front-first chunk scheduling, background-priority finishing, 20 ms partial-file polling), CPU and Wi-Fi wake locks, WorkManager watchdog and a one-time battery-exemption prompt keep downloads alive; playhead-aware chunk loading: the part being watched loads first, and when the buffered bytes ahead run low connections working far from it (behind it first) drop their chunk and load single pieces right after the playhead in parallel, then go back to their own work, so buffering almost disappears; only Cancel / Stop all / Delete remove a download |
| 1.76 | 76 | 2026-12-14 | 8D and 360° music: pick Normal, 8D or 360° in the song options menu; live sliders for each mode; Use on all music switch (off = only that song, pick again on the next); headphone note |
| 1.75 | 75 | 2026-12-13 | Downloaded videos get the full action dock (like, dislike, save, ambient, music, share, download), channel row and a More content toggle, with a small offline note when there is no connection; Ambient light now works on downloaded and local videos |
| 1.74 | 74 | 2026-12-13 | Running downloads play from the partial file; failed downloads resume |
