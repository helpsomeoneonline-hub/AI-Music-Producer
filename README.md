# AI Music Producer

Android app (personal use). Splits songs into instruments on the phone, marks the moments that hit,
and saves favourite parts as inspiration for new songs.

- Step 1: add songs, split into 6 instruments, mix, mark hits, Inspiration tray
- Step 2 (this version): Why I Like It and My Taste, using your own OpenAI or Gemini key
- Diagnostics: every failure with cause, fix and a report to copy
- Studio (one screen): Add, Sound, Cut, Blend and Ideas open their controls under the mix; library, My Taste, beat maker and settings are in the menu
- Mixer: several songs as tracks, video on top, trim, finger cut, snap, zoom, speed and key matching, Smart Blend, humming, export
- Step 3: Make a Song

Splitting uses Demucs `htdemucs_6s` (MIT, Meta) in ONNX form (phone build by AudioWeb, Andremi/audioweb-models), downloaded once and checked by SHA-256.

## Build
Every push to `main` tests the app on an Android emulator. With the `SIGNING_BUNDLE` secret set, it also
publishes a signed APK under Releases. `signing/cert-sha256.txt` is the expected signing certificate.

## API keys
The `OPENAI_API_KEY` and `GEMINI_API_KEY` secrets are built into the signed APK. A key typed in the app's Settings wins over a built-in one.

## Credits

Instrument recordings: Fluid R3 GM soundfont by Frank Wen, CC BY 3.0, rendered by midi-js-soundfonts (gleitz, paulrosen). Repacked by tools/make_band.py.
