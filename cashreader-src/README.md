# Cash Reader Created by A Brothers

Android app (Kotlin, Android 8.0 and newer) that reads Pakistani currency notes (Rs 10, 20, 50, 100, 500, 1000, 5000) through the camera, announces the amount in a recorded voice (or TTS) and shows it on screen with a picture of the note.

## Build the APK on GitHub
1. Upload ALL files of this folder to a new GitHub repository (branch `main`), including the hidden `.github` folder and the `signing` folder.
2. Open the **Actions** tab -> **Build APK** (it also starts by itself on every push; or press *Run workflow*).
3. When it turns green, open the run and download the artifact **Cash-Reader-APK**. Unzip it and install the single `app-release.apk`: it works on both 64-bit and 32-bit phones.

The APK is signed with `signing/cashreader.jks`, so every new build installs over the previous one (no uninstall needed).

## Voices
Recorded voices live in `app/src/main/assets/voices/<language>/<VoiceName>/<amount>.mp3 (language folders: en, ur)` (10, 20, 50, 100, 500, 1000, 5000).
Add another folder (e.g. `Male`) with the same seven file names and it appears automatically under Settings > Select Voices (included voices: English "Fatima" and "Ahmad", Urdu "Zainab" and "Azlan").
The beep is `app/src/main/assets/beep.mp3`; replace it with your own file of the same name.

## TTS and language
Settings > Select TTS / Language: pick any TTS engine installed on the phone, then Urdu or English (announcements are spoken in that language when "TTS is Default" is ticked).

## Error log
About > tick "Error Log" to record errors and scan events. Copy / Share / Clear appear only while it is ticked.

## Updates (Startup Auto Update)
The app checks https://github.com/ali71rb-star/Cash-Reader-Created-by-A-Brothers for a new version when it starts (Settings > Startup Auto Update).
To publish an update: put the new signed APK anywhere in the repository, change `version.txt` to the new version and write the changes in `whatsnew.txt`.

## Protection
- Voices and beep are AES-256 encrypted; the key is derived from the app's signing certificate, so a re-signed copy cannot play them.
- The app refuses to run if its name, package name or signing certificate was changed.
- Code is obfuscated by R8.


## Banknote recognition samples (template-only update)
This update adds additional single-note photographs supplied for recognition:
- Rs 10: additional reverse sample
- Rs 20: additional front sample
- Rs 50: additional reverse sample
- Rs 100: additional front and reverse samples
- Rs 500: additional front and reverse samples
- Rs 1,000: additional front sample
- Rs 5,000: additional front and reverse samples

The supplied image set does not contain a clear single-note photograph for:
- Rs 10 front
- Rs 20 reverse
- Rs 50 front

Those three sides are not fabricated or replaced with unrelated images. Existing OCR recognition remains available for them. No gesture algorithm, UI, settings, audio, camera profile, or other application code was changed in this template-only package.

## Scanner-side diagnostics and reverse templates
- Automatic side switching checks both front and reverse template sets about every 180 ms. It changes the active side after two separate high-score observations of the same opposite side arrive within 500 ms, with banknote OCR context or a valid denomination present in at least one observation. The frame that confirms the change is discarded and the next camera frame is scanned again in the new mode.
- Side switching uses temporal confirmation because the template winner margin can be tiny even when the candidate score is high. The stricter confidence-and-margin test remains in place for visual-template denomination votes, so a side flip alone does not announce an amount.
- Reverse templates are now loaded for every denomination for which a reverse sample exists, including Rs 10 and Rs 50. Rs 20 currently has no reverse reference image in the supplied assets, so its reverse side relies on OCR/colour evidence and cannot be guaranteed by visual side matching until a genuine Rs 20 reverse sample is added.
- Error Log camera startup records camera facing, active scanner side, and per-denomination front/reverse template counts. Scan entries record the active side, candidate side/amount, confidence, margin, whether the candidate was strong enough, camera metadata, OCR text and diagnosis. OCR failures include the active scanner side and frame rotation.
- Low-light/focus warnings are retained in the diagnosis even when OCR happens to read a denomination, so successful reads under poor capture conditions remain visible in the log.

## Cash Reader 1.3
- Restored the Copy button in About > Error Log; Copy, Share and Clear are available when Error Log is enabled. Contact Us remains hidden while Error Log is enabled.
- Added two-observation automatic front/reverse switching within a 500 ms confirmation window, followed by a fresh scan on the next camera frame.
- Converted each camera image to a bitmap once for front-and-reverse matching to avoid duplicate camera-frame conversion.

## Reverse scan continuity and open dataset research
- Reverse-side scanning now tolerates a short OCR/colour dropout when the current reverse visual candidate still matches the last announced denomination. A brief missing-evidence period no longer clears the active note immediately.
- See `OPEN_SOURCE_DATASET_STATUS.md` for the two public Pakistani currency datasets reviewed, their reported sizes/classes/licensing, and the exact assets still required before a trained offline model can be integrated. The datasets and model weights themselves are not included in this package.


## Camera scanning variants

This project builds two OCR variants: `universal` (bundled ML Kit Latin OCR, for broad Android compatibility including phones without Google Play Services) and `googlePlayServices` (Google Play Services-managed ML Kit Latin OCR, requiring Google Play Services and a first model download). The Play Services variant is not a separate Pakistani currency model; both variants use the same denomination parsing, SBP reference cues, and local template fallback. See `MODEL_RESEARCH_AND_INTEGRATION.md` for the model research and limitations.

## Banknote presence and cross-device camera handling

Before OCR starts on an empty preview, Cash Reader performs a light colour/texture and template check. The scan tone and scan-error records are suppressed while no banknote is established. Reverse-side OCR can use a complete printed signature or a partial heading corroborated by the reverse template, compatible colour, and amount. Camera analysis resolution is selected from each phone's advertised 4:3 YUV sizes, with a lower stream budget on less capable devices. See `MODEL_RESEARCH_AND_INTEGRATION.md` for the online model review and the reasons unsupported or non-denomination models were not inserted.
