# AI Music Producer

Android app (personal use). Splits songs into instruments on the phone, marks the moments that hit,
and saves favourite parts as inspiration for new songs.

- Step 1: add songs, split into 6 instruments, mix, mark hits, Inspiration tray
- Step 2 (this version): Why I Like It and My Taste, using your own OpenAI or Gemini key
- Diagnostics: every failure with cause, fix and a report to copy
- Step 3: Make a Song

Splitting uses Demucs `htdemucs_6s` (MIT, Meta) in ONNX form (phone build by AudioWeb, Andremi/audioweb-models), downloaded once and checked by SHA-256.

## Build
Every push to `main` tests the app on an Android emulator. With the `SIGNING_BUNDLE` secret set, it also
publishes a signed APK under Releases. `signing/cert-sha256.txt` is the expected signing certificate.

## API keys
Optional secrets `OPENAI_API_KEY` and `GEMINI_API_KEY` are built into the APK. Anyone who has that APK can extract them, so do not share it.
