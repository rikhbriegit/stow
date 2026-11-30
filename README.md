# Stow

**[⬇ Download Stow 0.8.5 APK](https://github.com/rikhbriegit/stow/releases/latest/download/Stow-0.8.5.apk)** (debug-signed, Android 8.0+; on-device answers need a phone with Gemini Nano) · [all releases](https://github.com/rikhbriegit/stow/releases) · also in [release/](release/Stow-0.8.5.apk)

An Android vault for the documents people need when the network is gone: ID cards, medical records, field manuals. Stow reads, organises and answers questions about them on the phone. The cloud is used only when the owner asks.

Built for **#BuildHybridAI 2026 (Firebase AI Logic)**. Demo video: https://youtu.be/FoN1YyyYfog

## Firebase AI Logic: hybrid inference

| Mode | Firebase AI Logic setting | Used for |
|---|---|---|
| On this phone | `InferenceMode.ONLY_ON_DEVICE` (Gemini Nano) | Proposing document details; answering questions offline; every question about files shared by someone else |
| On this phone, cloud if needed | `InferenceMode.PREFER_ON_DEVICE` | Default when cloud help is switched on and the phone is online |
| Cloud on request | Cloud model only (Gemini Flash; falls back to lighter models when busy) | When the owner taps **Ask the cloud model** or **Read with the cloud** |

Each answer records `response.inferenceSource` and shows it to the owner ("Answered on this phone" or "cloud"). Model status and download use `FirebaseAIOnDevice.checkStatus()` and `download()`. The code is in `app/src/main/java/id/rikh/stow/Ai.kt`.

## AI proposes, code verifies

- Text is read on the phone with ML Kit (Latin and Chinese scripts). The model proposes a type, a title, an expiry date and details.
- Code checks every proposed value and date against the document text. Green means confirmed; amber means the owner should check it.
- Answers cite a passage and page. An answer that says more than its passage, such as a relationship or role that does not appear there, is not marked green.
- Passports and ID cards are read from their machine-readable zone (ICAO 9303) and checked with its check digits. Numeric dates are read in the document's own day/month order.

## Folders and sharing

- Work folders are named from a category, a date and a place (`DISASTER-30112026-ACEH`). Every item added gets that stamp; shared copies of photos carry it drawn on the image.
- Albums and phone folders can be linked: Stow reads their text on the phone without copying the files.
- A folder is shared as one `.stow` file, encrypted end to end (AES-256-GCM in 1 MiB segments). It can be locked to a recipient's key (ECDH P-256 + HKDF, key kept in the Android Keystore) or to a passphrase (Argon2id). It travels by Quick Share, Bluetooth, WhatsApp or e-mail; no server keeps it.
- People who are not on Stow yet can still be sent a file; when they sign in, the sender approves their key. Public keys and approval requests are kept in Firestore; the files never are.

## Build

Requirements: JDK 17, Android SDK 36.

```
gradle testDebugUnitTest assembleDebug   (Gradle 8.11 or newer)
```

The Firebase project values are set in `Ai.kt` (`FirebaseConfig`). To run against your own project, replace them and register the app's App Check debug token (shown in Settings) in the Firebase console. The on-device model needs a phone that supports Gemini Nano (for example, Galaxy S25 series); other phones still read text and answer from passages found by search.

## Licence

Apache License 2.0 (see `LICENSE`). The Plus Jakarta Sans font is under the SIL Open Font License (see `FONT-LICENSE-OFL.txt`).

All people and documents in the demo are fictional.
