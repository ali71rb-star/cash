# Cash Reader Universal-only build

This source package contains only the `universal` recognition flavor. The Google Play Services flavor and its manifest declaration were removed. The Universal build uses the bundled ML Kit Latin text-recognition dependency and does not require Google Play Services to deliver its OCR model.

## Reverse-side speech reliability changes

- Recorded amount voices now report asynchronous MediaPlayer errors separately from normal completion.
- If a recorded voice cannot start, errors during playback, or does not finish within the watchdog window, the app falls back to Android TextToSpeech in the selected language.
- TextToSpeech announcements are queued while the engine initializes and have a timeout so the scanner cannot remain permanently busy.
- Voice playback start/completion/fallback events are written to the optional error log.
- The scan beep begins immediately when a banknote is confirmed in view and stops when the note is removed; it no longer waits for the camera-start timer.
- Camera focus/exposure are re-metered at the preview centre when the banknote is first confirmed.

The banknote recognition vote rule remains shared by front and reverse sides. Gesture handling and gesture algorithms were not changed.

APK building and physical-device playback tests still need to be run in an Android/Gradle build environment.
