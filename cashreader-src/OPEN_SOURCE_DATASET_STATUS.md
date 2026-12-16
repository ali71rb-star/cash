# Open-source Pakistani Banknote Dataset Integration Status

This source package records two relevant public Roboflow Universe resources that were reviewed for a possible on-device recognition model.

## Dataset A — Pakistani Currency Notes Dataset (MuhammadAsjad)

- Project: https://universe.roboflow.com/muhammadasjad/pakistani-currency-notes-dataset
- Version: `v1 / 2kbase`
- Original images listed by the project: 2,149
- Augmented labelled examples listed by the version: 5,587
- Split: 5,157 train / 215 validation / 215 test
- Classes: Rs 10, Rs 20, Rs 50, Rs 100, Rs 500, Rs 1,000, Rs 5,000 and Rs 75
- License shown on the project: CC BY 4.0
- The page lists dataset export formats, but lists zero trained models for this project.

This is a labelled training dataset, not an Android-ready neural-network model. Its images and annotations are not bundled in this source archive because the downloadable export itself was not available in the working files. The dataset also includes an Rs 75 class that this app does not currently support and which must not be mapped to another denomination.

## Dataset B — Pakistani Currency Note Data (zafar-imran)

- Project: https://universe.roboflow.com/zafar-imran/pakistani-currency-note-data-m8snc
- Images listed: 4,006
- Trained model listed: RF-DETR Small
- Project-reported metrics: mAP@50 88.5%, precision 89.4%, recall 88.6%
- Classes: Rs 10, Rs 20, Rs 50, Rs 100, Rs 500, Rs 1,000, Rs 5,000 and Rs 75
- License shown on the project: CC BY 4.0
- The published inference example calls Roboflow's hosted serverless endpoint and requires an API key.

The public model page describes hosted inference, not a locally downloadable Android/TFLite model weight. Using that hosted API would upload camera frames from the phone to a third-party service and would require the app to be deliberately configured for online inference. It has therefore not been silently enabled or presented as offline recognition.

## What is actually changed in this package

The current scan-stability patch is in `app/src/main/java/com/abrothers/cashreader/MainActivity.kt`:

1. When the reverse side has just been read and the reverse visual candidate still matches the last announced denomination, a short OCR/colour dropout no longer immediately causes the banknote to be marked as removed. This continuity cue keeps the scanner active but does not add a denomination vote on its own.
2. After the last banknote evidence, the scanner now requires 8.5 seconds of continuous missing evidence (and at least three no-evidence frames) before clearing the current note. A newly detected note resumes processing immediately.
3. Existing OCR, SBP landmark reference data, image-template fallback, announcement repeat interval, and gesture handling remain unchanged.

## Required assets for full offline model integration

A full dataset-backed on-device stage still needs the actual exported dataset archive and a trained model exported to a mobile-compatible format (for example, a verified TFLite or ONNX asset with its labels and preprocessing specification). Those binary assets were not present in the provided files and could not be obtained from the public project pages in this environment. This package does not claim that the 2,149/4,006 images or RF-DETR weights have been integrated.

Before adding such assets to the APK, the model must be evaluated on real front and reverse banknote photos from the target phone, including partial movement, glare, rotation, blur, and non-note backgrounds. The app should ignore the unsupported Rs 75 output rather than convert it to a supported value.
