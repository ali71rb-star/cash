# Cash Reader — Mobile Model Research and Integration

Research reviewed on 16 December 2026.

## Google Play Services OCR model (integrated as an alternate build variant)

The project has two mutually exclusive OCR build variants:

- `universal`: `com.google.mlkit:text-recognition:16.0.1` — the bundled Latin OCR model, suitable for devices without Google Play Services.
- `googlePlayServices`: `com.google.android.gms:play-services-mlkit-text-recognition:19.0.2` — the unbundled Latin OCR model managed by Google Play Services. The flavor manifest declares `com.google.mlkit.vision.DEPENDENCIES=ocr` so Play Services can download the model after installation.

Both variants use the same `TextRecognition` API and the same scanner code. The Google Play Services variant needs working Google Play Services and internet access for the initial model download; recognition subsequently runs on-device. The bundled `universal` variant remains available for Huawei/non-GMS and other devices without Play Services.

Important: this is Google's general Latin text-recognition model, not a Pakistani banknote or denomination model. It reads printed text such as `STATE BANK OF PAKISTAN`, denomination words and digits. Cash Reader still determines the amount by combining OCR with SBP reverse-landmark data, the existing local image-template fallback, and colour checks. Google ML Kit's built-in object detector was reviewed too: its coarse built-in categories are not a Pakistani-banknote class or denomination classifier, so it is not used as a money detector.

Official Google references:
- https://developers.google.com/ml-kit/vision/text-recognition/v2/android
- https://developers.google.com/ml-kit/vision/object-detection/
- https://developers.google.com/ml-kit/vision/object-detection/custom-models/android

## Public Pakistani currency resources reviewed

### Roboflow — 4,006-image project

Project: https://universe.roboflow.com/zafar-imran/pakistani-currency-note-data-m8snc

The project page lists 4,006 images, one RF-DETR Small model, eight classes (Rs 10, 20, 50, 100, 500, 1,000, 5,000 and Rs 75), and project-reported mAP@50 88.5%, precision 89.4%, and recall 88.6%. Its published inference example calls Roboflow's hosted serverless endpoint and requires an API key. The public page did not provide a verified local TFLite/ONNX model file with mobile preprocessing details. It has not been wired to the camera; Cash Reader does not upload camera frames to this service.

### Roboflow — 2,149-original-image dataset

Project: https://universe.roboflow.com/muhammadasjad/pakistani-currency-notes-dataset

The project lists 2,149 original images and 5,587 augmented labelled examples (5,157 train / 215 validation / 215 test), CC BY 4.0, and eight classes including an unsupported Rs 75 class. It lists no trained models. This is a training dataset, not a ready-to-run Android model, so it is not presented as integrated weights and its image export is not bundled in this source archive.

### GitHub — PakCurrency VisionAI (YOLOv11 / VGG16)

Repository: https://github.com/Saad-Shakeel/PakCurrency-VisionAI

The README describes a YOLOv11 denomination model (`models/best.onnx`) and a VGG16 real/fake classifier (`models/vgg16_finetuned_model.tflite`) under a models folder. It also instructs users to train/export the denomination model from a Roboflow dataset and convert the authenticity model to TFLite. The available README did not give a verified Android input/output contract, preprocessing implementation, model labels file, or a verified downloadable binary in this working environment. VGG16 is for real/fake verification, not denomination recognition. These weights have therefore not been inserted as unverified assets.

### GitHub — Pakistani Currency YOLOv8

Repository: https://github.com/Saeer-jan/Pakistani_Currency_YOLO

The README describes a Python/OpenCV webcam demo and points to a `best.pt` file on Google Drive. This is a PyTorch/Ultralytics checkpoint, not a ready TFLite Android asset. It would need conversion, class-order verification, input preprocessing and Android inference integration before it could safely vote on a denomination. No undocumented conversion or model behaviour has been assumed here.

### GitHub — Android Teachable Machine demo

Repository: https://github.com/mzaryabrafique/Pakistan_Currency_Detection_App

The README identifies it as an Android TensorFlow Lite image-classification sample and says a model ZIP is in its Assets folder. It does not document the model's class order, exact denominations/sides, preprocessing, or a reusable model licence on the accessible project page. Without those details, adding it could silently map the wrong class to a rupee amount. It has not been used as a production classifier.

### GitHub — Flutter currency-detector training project

Repository: https://github.com/abdulhaseebarkat/currency-detector

The README describes collecting local images and running a training script that generates `currency_model.tflite`. It documents model-generation instructions, rather than providing a verified pre-trained model asset and labels/preprocessing contract for this Android project. It has not been integrated as a ready model.

### GitHub — Your Eyes Qwen2.5-VL LoRA

Repository: https://github.com/AmnaShafiq24/your-eyes-qwen-vl-LoRA

The README describes a Qwen2.5-VL 3B LoRA prototype trained for PKR 10, 20, 100, 500, 1,000 and 5,000, but it omits Rs 50. It explicitly recommends a GPU host for usable inference, reports no confidence score, and warns that the validation results may be optimistic. It is not a small offline Android model and is not used in the camera path.

### GitHub — counterfeit-note screening app

Repository: https://github.com/Abdul-Manan-Kaleem/FYP-Fake-Currency-Detection

Its README describes a MobileNetV3-Small TFLite classifier for genuine/counterfeit screening, plus a document scanner and banknote-validation stage. That is a different task from identifying a note's denomination. Its stated model accuracy is the project's own claim, not an independently checked benchmark. It is not used to announce a rupee amount.

### Other non-PKR/partial-coverage model reviewed

The `Currency_Recognition_RPi` project describes an offline MobileNetV2/TFLite model with classes 10, 20, 50, 100, 200, 500 and Others. It does not cover all Pakistani note denominations (notably Rs 1,000 and Rs 5,000), so it cannot replace this app's classifier.

## Scanner changes in this source version

- Empty preview frames now pass through a light colour/texture plus template precheck before OCR is submitted. This reduces continual OCR on blank backgrounds and the chance that unrelated text starts a scan.
- A note is not considered present merely because some OCR text or a weak template candidate appears. Front activation requires strong face-specific evidence. Reverse activation uses a complete SBP/reverse-print signature, or a partial reverse heading corroborated by a high-confidence reverse template, compatible denomination colour and matching amount.
- The reverse OCR path is allowed to continue through plausible, colour-compatible candidate frames even when front/reverse template scores are close; the OCR signature then confirms the side. A weak/colour-incompatible candidate alone cannot announce an amount.
- Extra tilt OCR is only used after a note has been established. Scan/OCR exception records remain suppressed while no note is active.
- The periodic scan beep is only enabled while a banknote is actually detected.
- After 3 seconds without banknote evidence (and at least three no-evidence frames), the scanner returns to its waiting state.
- The rear-camera analysis size is selected from the camera's advertised YUV 4:3 sizes. High-resource phones request up to 1600×1200; other phones request up to 1280×960, with CameraX fallback to the nearest supported stream.
- Frame sampling adapts to CPU capacity and stream size. Centre autofocus and auto-exposure metering are requested at camera start; tap-to-focus remains available.
- The existing gesture algorithm and gesture-application method are not changed.

## Build variants

- `universalDebug` / `universalRelease`: bundled OCR for broad Android compatibility, including devices without Google Play Services.
- `googlePlayServicesDebug` / `googlePlayServicesRelease`: unbundled OCR model managed by Google Play Services; requires Google Play Services and an initial model download.

No hosted AI API is enabled and no camera image is sent to a third-party recognition server. The public models above were not imported unless their mobile format, denomination labels and preprocessing could be verified.
