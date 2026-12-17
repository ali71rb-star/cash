# SBP Banknote Reference Data

The scanner now carries a small offline OCR cue database for reverse-side landmark names described by the State Bank of Pakistan (SBP). A unique landmark OCR match is checked before the existing visual-template fallback and can provide a denomination vote.

This is **not a trained neural-network model** and does not contain a full downloaded image dataset. It is text reference data transcribed from the official SBP security-feature pages. It helps when ML Kit OCR reads a distinctive reverse-side landmark but misses some generic heading text. It cannot identify a note when those landmark words are not visible/readable.

Sources:

- Rs. 20 — Mohen-Jo-Daro, Larkana: https://www.sbp.org.pk/rupay-ko-pehchano/security-features/security-features-of-20-rupees
- Rs. 100 — Quaid-e-Azam Residency, Ziarat: https://www.sbp.org.pk/rupay-ko-pehchano/security-features/security-features-of-100-rupees
- Rs. 500 — Badshahi Mosque, Lahore: https://www.sbp.org.pk/rupay-ko-pehchano/security-features/security-features-of-500-rupees
- Rs. 1,000 — Islamia College, Peshawar: https://www.sbp.org.pk/rupay-ko-pehchano/security-features/security-features-of-1000-rupees
- Rs. 5,000 — Faisal Mosque, Islamabad: https://www.sbp.org.pk/rupay-ko-pehchano/security-features/security-features-of-5000-rupees

The SBP pages for Rs. 10 and Rs. 50 showed conflicting/duplicated landmark wording during verification, so no unique landmark cue was added for those denominations. Their existing OCR, colour, and image-template recognition paths remain unchanged.

The templates under `app/src/main/assets/note_samples/templates/` are retained as fallback/corroborating visual evidence. Gesture handling and gesture algorithms were not modified.
