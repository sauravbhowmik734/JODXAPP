# JODX build versions

Every update moves one step forward: 1.9 -> 1.10 -> 1.11 -> 1.12 ...
Run `./gradlew bumpVersion -Pnote="note"` for every update. It edits
`versionCode` and `versionName` in `app/build.gradle.kts` and adds a row
below. Never edit the numbers by hand and never skip a step.

| Version | versionCode | Date | What changed |
|---|---|---|---|
| 1.78 | 78 | 2026-12-15 | Crash-safe downloads: queue saved to disk and restored, partial files moved from cache to app storage, sticky download service with restart alarm; unfinished files marked and swept on start (never adopted as corrupt), finished transfer saved at once so Finishing up resumes, atomic downloads index, waiting for internet no longer burns retries; smooth playback during download (front-first chunk scheduling, background-priority finishing, 20 ms partial-file polling), CPU and Wi-Fi wake locks, WorkManager watchdog and a one-time battery-exemption prompt keep downloads alive; only Cancel / Stop all / Delete remove a download |
| 1.76 | 76 | 2026-12-14 | 8D and 360° music: pick Normal, 8D or 360° in the song options menu; live sliders for each mode; Use on all music switch (off = only that song, pick again on the next); headphone note |
| 1.75 | 75 | 2026-12-13 | Downloaded videos get the full action dock (like, dislike, save, ambient, music, share, download), channel row and a More content toggle, with a small offline note when there is no connection; Ambient light now works on downloaded and local videos |
| 1.74 | 74 | 2026-12-13 | Running downloads play from the partial file; failed downloads resume |
| 1.68 | 68 | 2026-12-12 | Debug build now behaves exactly like release: same R8 shrinking and optimising, resource shrinking, non-debuggable runtime with the baseline profile, same DEX packaging and, when the signing credentials are present, the same release key |
| 1.67 | 67 | 2026-12-12 | Smoother scrolling: baseline profile (screens, lists, cards, glass and data code are precompiled at install), glass finish cached per card instead of rebuilt on every draw, bigger image memory cache plus a 256 MB image disk cache that reuses thumbnails |
| 1.66 | 66 | 2026-12-12 | Build fix for the passkey code (duplicate helpers and a wrong return label removed); no behaviour change |
| 1.65 | 65 | 2026-12-12 | Passkey survives deleting and reinstalling the app: the Sign in with passkey button always shows on Discord, Last.fm, Spotify, Google and in Settings; after a reinstall it asks once for All files access, then restores every login; a passkey is only removed by Remove passkey |
| 1.64 | 64 | 2026-12-12 | Passkey now survives Clear data: the secret is saved in Google Password Manager and the sealed logins are mirrored outside app data; a small Sign in with passkey button sits under the Discord, Last.fm, Spotify and Google sign-ins |
| 1.63 | 63 | 2026-12-12 | JODX passkey: create it once in Settings, Account; then one fingerprint, face or screen-lock check restores your YouTube accounts, Spotify and Discord logins together, also from the YouTube and Spotify sign-in screens |
| 1.62 | 62 | 2026-12-12 | Customization: new Refresh rate buttons (Auto, Standard 60, Smooth 90, Fast 120, Max 144) that use only rates your screen really supports and say so underneath; Force switch holds the rate on low-end phones |
| 1.55 | 55 | 2026-12-10 | Full release build fixed: ABI splits are now switched off for App Bundle builds (bundleRelease), so the build no longer fails with "Multiple shrunk-resources files found"; APK builds still produce the arm64-v8a, armeabi-v7a and universal APKs |
| 1.54 | 54 | 2026-12-08 | Release signing switched to the app's own proper release key instead of a debug key, fixing security scanners that flagged the app as signed with a debug/test key |
| 1.53 | 53 | 2026-12-02 | Gyro 3D reworked: works again (no longer switched off by battery saver), stronger and smoother (the tilt glides toward the sensor once per display frame), and still costs nothing while the phone is still |
| 1.52 | 52 | 2026-12-02 | Swipe sideways on a video to scrub it, with the target time and the jump shown in the middle; Next in a Watch-video queue now lands on each song's real video, not its banner; Gyro 3D stops repainting the glass while the phone is still and sits out on battery saver |
| 1.51 | 51 | 2026-12-02 | Gyro 3D: a switch under the glass settings; tilt the phone a little and every glass surface moves in 3D |
| 1.50 | 50 | 2026-12-02 | Cancel, pause and Stop all ask Are you sure (Yes / No); Finishing up shows real percent, MB, speed and time left; tapping a video that is finishing plays what is already downloaded while the final file is still being built |
| 1.49 | 49 | 2026-12-01 | Watch video and the Video Canvas share one real-music-video lookup; Download Control (turbo multi-connection downloads, 0 to 5 concurrent downloads, 2 to 32 connections); download cards with banner animation, percent, MB, speed and ETA; video and audio download together and Finishing up muxes on local disk |
| 1.48 | 48 | 2026-11-29 | Watch video opens the song's real music video instantly and from the same moment; moving between the music and video pages no longer pauses what is playing; switching a song to video and back keeps it playing |
