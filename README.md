# IMEI

IMEI is an Android English intensive-listening app. Share a YouTube video to
IMEI and study it sentence by sentence with a floating caption window:
English captions with Chinese translation, tap any word for an offline
dictionary lookup, save words to your vocabulary book, and optionally
download on-device translation models (ML Kit / Qwen2.5 via MNN).

## Features

- Sentence-by-sentence listening: auto-pause at sentence end, previous /
  replay / next controls in the floating window
- Silent companion mode: captions appear when you pause
- Tap-to-look-up offline dictionary (ECDICT) with vocabulary book,
  masked-definition review, and CSV export
- On-device translation: ML Kit built in, optional Qwen2.5-0.5B / 1.5B
  models downloaded on demand
- Cache management: clear temporary cache, partial downloads, and the
  extracted dictionary without touching your vocabulary or models

## Permissions

- Display over other apps: shows the caption window above the video
- Notification access: reads YouTube playback state (play/pause/position)
  for sentence control. Other apps' notifications are not read or uploaded.
- No accessibility service, no microphone, no screen recording.

## Build

Requires JDK 17, Android SDK 36, Gradle 8.11.1+.

```bash
./gradlew :app:assembleDebug
```

Prebuilt MNN native libraries live in `app/src/main/jniLibs/arm64-v8a/`
and the offline dictionary database in `app/src/main/assets/`.

## License

IMEI is free software licensed under the GNU General Public License v3.0
(see [LICENSE](LICENSE)). It uses NewPipeExtractor (GPL-3.0), MNN and
Qwen2.5 models (Apache-2.0), ECDICT (MIT), and ML Kit.

IMEI is not affiliated with YouTube or Google.
