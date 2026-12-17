# Reference Currency Download Research

Research date: 17 December 2026

## Reference APK findings

The supplied Cash Reader Premium v2.35.4 APK contains the Cash Reader native SDK (`libnative-lib.so`) and TensorFlow Lite runtime libraries. Its native-library strings include references to `license.cashreader.app:8443/api/v1/`, `test.cashreader.app:8443/api/v1/`, and `cashreaderapp.appspot.com`.

These strings establish that the SDK has private service integrations, but they do not establish which endpoint serves currency packs. The APK contains no clearly identifiable public PKR model URL and no standalone `.tflite`, `.onnx`, `.pt`, or currency-pack archive in its assets. The exact model download endpoint and package format therefore remain unverified.

## Public Cash Reader website

- Currency catalogue: https://cashreader.app/currencies/
- Developer/contact page: https://cashreader.app/en/contact-us/

The public catalogue lists Pakistani rupees and the 2005 series. The product website describes one-time currency-data downloads followed by on-device offline recognition. It does not publish a direct downloadable PKR model or a public pack API.

## Public datasets reviewed

- MuhammadAsjad Roboflow dataset: https://universe.roboflow.com/muhammadasjad/pakistani-currency-notes-dataset
  - CC BY 4.0; 2,149 source images; no trained model listed on the project page.
- zafar-imran Roboflow dataset: https://universe.roboflow.com/zafar-imran/pakistani-currency-note-data-m8snc
  - CC BY 4.0; 4,006 images; RF-DETR Small model listed; published inference example is hosted and requires an API key.

These are not a verified Android offline currency pack. Their class sets include Rs 75, which must not be mapped to another denomination. The RF-DETR hosted inference example is not an offline model file. A local model would need a verified export/conversion, class-label map, image preprocessing contract, and on-device validation before it can safely announce amounts.

## Implementation decision

Do not call the reference app's private SDK endpoints or pretend that its public currency catalogue is a downloadable model. The current Cash Reader app continues to use its bundled SBP text cues and note-image templates offline. A genuine in-app **Download Currency** feature can be completed only after one of these is available:

1. an authorized Cash Reader SDK licence and supported currency-pack integration details; or
2. an openly licensed model/data package that can be exported as a tested on-device model and hosted at a stable HTTPS URL with version, labels, preprocessing details, and checksum.
