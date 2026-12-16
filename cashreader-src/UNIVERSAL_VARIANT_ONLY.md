# Cash Reader Universal-only build

This source package contains only the `universal` recognition flavor. The Google Play Services flavor and its manifest declaration were removed. The Universal build uses the bundled ML Kit Latin text-recognition dependency and does not require Google Play Services to deliver its OCR model.

## Reverse-side continuity and announcements

- Reverse-side continuity now uses the last announced denomination plus a fresh matching reverse-template and compatible banknote colour, rather than depending only on the last successful OCR text frame.
- A brief OCR/template dropout no longer pauses reverse scanning after only three seconds. Reverse scanning is retained for a longer no-evidence interval and resumes immediately when the same reverse visual match returns.
- When OCR misses a frame, a previously confirmed reverse-side amount may receive a visual continuity vote only when the same reverse template and compatible note colour agree. This does not create a new denomination without the existing strict evidence path.
- If OCR fails, the app can use repeated strong, colour-compatible visual matches as a fallback. New reverse-side switching requires three consecutive strong template matches and a colour match; a close-scoring opposite-side template is not allowed to take over.
- The five-second beep timer now waits briefly while speech is playing instead of silently skipping a beep cycle.

## Cross-device camera adaptation

- Device performance classification now considers known low-performance chipset/platform identifiers as well as CPU count and RAM. This avoids treating every eight-core phone as a high-performance device.
- Camera analysis sizes are selected from the rear camera's advertised YUV stream sizes.
- If the first camera preview + analysis combination cannot be bound, the app retries with smaller camera-supported stream sizes and records each failed attempt in the optional Error Log.
- The initial OCR gate is slightly more tolerant on identified low-performance platforms, while final denomination announcements continue to use the existing confirmation/voting rules.
- Identified low-performance platforms perform a low-frequency OCR discovery probe while idle, so a note is not permanently excluded when its colour/template score misses the quick gate.
- OCR start success and the first OCR error are logged so that devices with no previous diagnostic log can report where scanning failed.

## Voice playback reliability

- Recorded amount voices remain primary and report asynchronous MediaPlayer errors separately from normal completion.
- If a recorded voice cannot start, errors during playback, or does not finish within the watchdog window, the app falls back to Android TextToSpeech in the selected language.
- TextToSpeech announcements are queued while the engine initializes and have a timeout so the scanner cannot remain permanently busy.
- Voice playback start/completion/fallback events are written to the optional error log.
- Camera focus/exposure are re-metered at the preview centre when a banknote is first confirmed.

The gesture handling and gesture algorithms were not changed. The source package has not been built into an APK or tested on physical Xiaomi/Redmi or ZTE phones in this environment; device-side validation is still required.
