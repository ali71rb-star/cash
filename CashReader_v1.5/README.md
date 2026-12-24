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
None. The signature / name check and the AES encryption of voices were removed in 1.2; the beep is `assets/beep.mp3` and voices are `assets/voices/<lang>/<Voice>/<amount>.mp3`. Code is still shrunk by R8.

## Device profiles and both sides of a note (1.1)
- `DeviceProfile.kt` has a profile per manufacturer (Samsung, Tecno, Infinix, itel, Xiaomi/Redmi/POCO, Oppo/Realme/OnePlus, Vivo/iQOO, Huawei/Honor, ZTE, Nokia, Motorola, QMobile ...). Add a brand by adding one line to `BRANDS`.
- If the camera stream of any phone shows no text for about 30 frames, the app also reads from the preview by itself.
- Front of a note has no English words; the serial number (e.g. TY1053186) tells the app it is the front, and the large numeral is then accepted at a smaller size.
- `reference/notes` holds sample pictures; `tools/calibrate_colours.py` shows how each one is classified by colour.

## Punjabi (1.4)
Voices are in `assets/voices/pa/Shoaib` (male) and `assets/voices/pa/Salma` (female), one `<amount>.mp3` each. Phrases for the TTS fallback are in `Phrases.kt` (Gurmukhi, needs a Punjabi voice in the phone's TTS engine).
