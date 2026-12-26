# Release build

```bash
cd pico
./gradlew :app:assembleRelease -PinkweaverAiUrl=https://your-service.example
```

## Build for trying out

```bash
cd pico
./gradlew :app:assemblePlay
adb install -r app/build/outputs/apk/play/app-play.apk
```

The release code, not debuggable, signed with the debug key of the computer that builds it, so it installs over its debug build. It has no debug activity or receiver. A debuggable build runs much slower, so judge speed only with this one.

## Address of the AI service

`-PinkweaverAiUrl=` (or `INKWEAVER_AI_URL`) must be a plain `https://` address without user name, query or fragment; anything else stops the build. Without it the release asks nobody and always shows the being made on the device. Debug and play builds ignore it and use the local bridge at `127.0.0.1` ([ai-designer.md](ai-designer.md)); only they allow plain text, and only to that address.

The address can be read from the APK. It is not a secret, and the service protects itself ([hosting.md](hosting.md)).

## Signing

The key is never in the repository. The owner puts these four lines into `~/.gradle/gradle.properties`:

```properties
inkweaverStoreFile=/absolute/path/to/release.keystore
inkweaverStorePassword=...
inkweaverKeyAlias=...
inkweaverKeyPassword=...
```

Without them the release APK is unsigned and cannot be installed. Raise `versionCode` in `pico/app/build.gradle.kts` for every build that replaces an installed one.

## What the release contains

- Permissions: `INTERNET`, and the private receiver permission that AndroidX adds for the app itself. No debug activity, debug receiver or cleartext exception. Backup is off.
- Logs hold counts, timings, touched object names and failure reasons. They hold no drawing points, pictures, AI answers or addresses.
- Icon: `python3 tools/art/app_icon.py`.

## Size

Measured on the debug APK of 2026-12-25 (55 MB). A release APK has not been measured here.

| Part | Size | Note |
|---|---|---|
| Code (dex) | 35.6 MB | Not shrunk: R8 is off. The largest possible saving, but it needs keep rules and a test of every screen on a device. |
| Sounds | 15.7 MB | Uncompressed WAV; the long ambience loops are the largest, 0.6 to 1.2 MB each. All are named in code (`SoundKitTest`). |
| Icons, ink textures, resource table | about 1.8 MB | |

`androidx.appcompat` and `androidx.core:core-ktx` are declared but imported nowhere. They were left in, because the PICO libraries were not tested without them.
