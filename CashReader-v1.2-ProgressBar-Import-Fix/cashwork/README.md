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


## In-app updates
The app checks the public repository `ali71rb-star/Cash-Reader-Created-by-A-Brothers`. Keep `version.txt` in the repository root in sync with `app/build.gradle.kts` (`versionName`), and describe the release in `What's new.txt`. The Build APK workflow publishes the signed `cash-reader-latest.apk` in the repository root so the app can download it. Each new app release must increase both `versionCode` and `versionName`; keep the APK signed with the existing `signing/cashreader.jks` key.

The About screen includes a Cash Reader MP3 tutorial. It is downloaded on demand into the app-private `filesDir/tutorial` folder and played locally; it is not saved to public/shared storage.
