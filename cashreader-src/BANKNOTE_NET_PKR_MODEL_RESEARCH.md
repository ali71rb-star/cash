# BankNote-Net PKR model research (17 Dec 2026)

## Finding
Microsoft's public BankNote-Net repository lists PKR as a supported currency for its embedding-classifier training command. It documents a MobileNetV2 encoder, 256-dimensional embeddings, and support for face labels. The repository describes 24,816 embeddings across 17 currencies and 112 denominations. The encoder file is an HDF5/Keras `.h5` model, not a ready Android `.tflite` package.

## Why no model binary was added to this patch
The published workflow still requires a PKR classifier to be trained, the image encoder to be converted/validated for TensorFlow Lite, and its input normalization, output labels, face classes, and Android runtime to be matched exactly. A raw `.h5` encoder or an unverified community model is not executable by this app's current ML Kit camera path and should not be renamed or copied as a `.tflite` file.

## Candidate sources reviewed
- Microsoft BankNote-Net: https://github.com/microsoft/banknote-net — PKR is explicitly present in the training currency list; the project uses a pre-trained MobileNetV2 encoder and a downstream currency classifier. Repository code lists MIT; the dataset/model README describes the dataset under CDLA-Permissive-2.0.
- Pakistani Currency Notes Dataset (Roboflow): https://universe.roboflow.com/muhammadasjad/pakistani-currency-notes-dataset/dataset/1 — page lists 2,149 source images, 5,587 augmented images, 8 denomination classes, and CC BY 4.0. It is a dataset, not a ready-to-run model.
- Saad-Shakeel/PakCurrency-VisionAI: https://github.com/Saad-Shakeel/PakCurrency-VisionAI — README describes a YOLOv11 denomination detector to be trained from Roboflow and a separate VGG16 counterfeit classifier. The latter is not a denomination recognizer; the repo does not document an Android-ready TFLite input/output contract.

## Additional ready-model checks (17 Dec 2026)
- `abdulhaseebarkat/currency-detector` describes a Flutter PKR detector, but its README asks the developer to collect at least 50 images per denomination and train `currency_model.tflite`; it does not document a ready, validated model binary to drop into this Android project.
- `mzaryabrafique/Pakistan_Currency_Detection_App` is an Android/TensorFlow Lite example and says a Teachable Machine model zip is in its assets. The README does not publish the actual model's class labels, training coverage, old/new note coverage, input normalization, tensor shape, or validation results, so it cannot be integrated safely from the README alone.
- `Saad-Shakeel/PakCurrency-VisionAI` documents a YOLOv11 denomination model that must be trained from a Roboflow dataset and exported to ONNX; its included TFLite model is described as a separate VGG16 genuine/counterfeit classifier, not the denomination model.
- `Abdul-Manan-Kaleem/FYP-Fake-Currency-Detection` describes a mobile note-screening workflow that captures both faces and combines YOLO11s, ML Kit text recognition, and MobileNetV3 models. That is a larger screening pipeline, not a drop-in denomination classifier for this app. Its own README cautions that its results are app checks, not official authentication.

## Safe integration decision
No model was downloaded or embedded in this patch because a working PKR Android model binary and its validated preprocessing/class order were not available in the inspected materials. Existing supplied image templates are retained for now; deleting them before a tested replacement exists would remove the only visual reference path. The template matcher remains secondary evidence and must not be treated as a verified machine-learning model.

## Required before replacement
1. Train/fit a PKR denomination-and-face classifier using licensed PKR samples, including old/new note designs and both faces.
2. Evaluate on a device-independent held-out set, including Xiaomi/Redmi and lower-end Android phones.
3. Export to TensorFlow Lite (or another Android-supported runtime) and verify exact preprocessing, tensor dimensions, class order, and inference thresholds.
4. Integrate it as the primary recognizer; only then remove the image-template assets and compare both-side accuracy and false-positive rates.
