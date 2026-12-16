# Open-source Pakistani Banknote Dataset and Model Review

Research reviewed on 16 December 2026.

## Dataset A — Pakistani Currency Notes Dataset (MuhammadAsjad)

- Project: https://universe.roboflow.com/muhammadasjad/pakistani-currency-notes-dataset
- Version: `v1 / 2kbase`
- Original images listed by the project: 2,149
- Augmented labelled examples listed by the version: 5,587
- Split: 5,157 train / 215 validation / 215 test
- Classes: Rs 10, Rs 20, Rs 50, Rs 100, Rs 500, Rs 1,000, Rs 5,000 and Rs 75
- Project licence shown: CC BY 4.0
- The project lists zero trained models.

This is a labelled training dataset, not an Android-ready neural-network model. Its exported images/annotations are not bundled in this source archive. The unsupported Rs 75 class must not be mapped to a supported amount.

## Dataset B — Pakistani Currency Note Data (zafar-imran)

- Project: https://universe.roboflow.com/zafar-imran/pakistani-currency-note-data-m8snc
- Images listed: 4,006
- Trained model listed: RF-DETR Small
- Project-reported metrics: mAP@50 88.5%, precision 89.4%, recall 88.6%
- Classes: Rs 10, Rs 20, Rs 50, Rs 100, Rs 500, Rs 1,000, Rs 5,000 and Rs 75
- Project licence shown: CC BY 4.0
- The published inference example uses a hosted Roboflow serverless endpoint and an API key.

The public example is hosted inference rather than a verified local Android model. It would upload camera frames to a third-party service, so Cash Reader does not silently use it. No local model file with complete mobile preprocessing metadata was verified in this workspace.

## Other public model repositories checked

- `Saad-Shakeel/PakCurrency-VisionAI`: its README describes YOLOv11 `best.onnx` denomination detection and VGG16 `vgg16_finetuned_model.tflite` genuine/fake classification. A verified Android input/output contract, preprocessing and labels file were not available in the accessible page/workspace. VGG16 is not a denomination model; unverified binaries were not copied into the app.
- `Saeer-jan/Pakistani_Currency_YOLO`: its README points to a PyTorch `best.pt` checkpoint for a Python/Ultralytics webcam application. It is not a ready TFLite asset and needs conversion and class-order verification.
- `mzaryabrafique/Pakistan_Currency_Detection_App`: an Android TensorFlow Lite demo whose README mentions an Assets model ZIP, but does not document the model classes, preprocessing, or reuse licence clearly enough to map predictions safely.
- `abdulhaseebarkat/currency-detector`: provides data-collection and training instructions that generate a TFLite file; no verified ready model/label contract was available.
- `AmnaShafiq24/your-eyes-qwen-vl-LoRA`: a Qwen2.5-VL 3B prototype requiring a GPU-hosted inference path; its listed PKR classes omit Rs 50 and the README warns against using it as the only amount check.
- `Abdul-Manan-Kaleem/FYP-Fake-Currency-Detection`: describes a MobileNetV3-Small genuine/counterfeit screening model, which answers authenticity rather than denomination.
- `achalnm/Currency_Recognition_RPi`: describes a MobileNetV2/TFLite model with only partial PKR denomination coverage; it does not cover Rs 1,000 and Rs 5,000.

## Google Play Services model

The app source now has a `googlePlayServices` flavor using Google's unbundled ML Kit Latin text-recognition model (`com.google.android.gms:play-services-mlkit-text-recognition:19.0.2`). A separate `universal` flavor retains bundled OCR for devices without GMS. This provides a real Play Services-managed OCR option, but it is not a custom Pakistani-currency classifier. See `MODEL_RESEARCH_AND_INTEGRATION.md`.

## What is actually changed in this source version

1. Before a banknote is established, a lightweight colour/texture plus note-template precheck prevents OCR from processing ordinary blank frames continuously.
2. Front-side activation now requires strong face-specific evidence; serial-looking text on its own is insufficient.
3. Reverse-side text can confirm the face with the complete reverse print signature, or with a partial heading corroborated by a reverse template, compatible note colour and matching amount. Near-tied but colour-compatible candidates can still reach OCR; they cannot announce a value by themselves.
4. Extra tilt OCR and scan/OCR exception logs are suppressed until a banknote is established. After 3 seconds without note evidence and at least three no-evidence frames, the scanner returns to waiting mode.
5. The scanning beep is only enabled while a banknote is detected.
6. Camera analysis size and frame interval adapt to the device's advertised 4:3 camera streams and CPU tier.
7. Existing image templates remain in place as fallback. No public model with a verified, complete, offline Android denomination contract has been silently added.

## What is not claimed

The 2,149/4,006 image totals are not model weights. No public remote model is called from the app, no camera frame is uploaded to a service, and no false/fake note classifier is used to announce the amount. The changes are source-level and still require an Android build plus physical testing on multiple phones.
