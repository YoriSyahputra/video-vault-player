<div align="center">

# Zenith Player

**Ultra-lightweight, offline Android local video player built with Native Java and a Rust JNI core — featuring frame-exact UC Browser-style gesture scrubbing and Biometric/PIN vault security.**

[![Build Zenith Player APK](https://github.com/YoriSyahputra/video-vault-player/actions/workflows/build-apk.yml/badge.svg)](https://github.com/YoriSyahputra/video-vault-player/actions/workflows/build-apk.yml)
[![Android](https://img.shields.io/badge/Android-API%2026--35-3DDC84?style=flat-square&logo=android&logoColor=white)](https://developer.android.com)
[![Java](https://img.shields.io/badge/Java-17-ED8B00?style=flat-square&logo=openjdk&logoColor=white)](https://openjdk.org/)
[![Rust NDK](https://img.shields.io/badge/Rust%20NDK-arm64--v8a-CE422B?style=flat-square&logo=rust&logoColor=white)](https://www.rust-lang.org/)
[![Media3](https://img.shields.io/badge/Media3-ExoPlayer%201.4.1-6366F1?style=flat-square)](https://developer.android.com/media/media3)
[![License: MIT](https://img.shields.io/badge/License-MIT-06B6D4?style=flat-square)](LICENSE)

</div>

---

## Feature Highlights

- **Ultra-Low Memory Footprint (<40 MB RAM Target):** Pure Native Java UI without Compose or heavyweight view frameworks, backed by a bounded 6 MiB thumbnail `LruCache`, a 12 MiB Media3 `DefaultLoadControl` buffer, and a stripped `opt-level = "z"` Rust NDK shared library (`libzenith_core.so`, 16 KB ELF page-aligned).
- **Biometric + Rust-Verified PIN Gate:** Enforces `VaultLockActivity` immediately on cold launch and on resume after backgrounding (`VaultSessionManager`), auto-triggers AndroidX `BiometricPrompt`, and verifies 4–6 digit PINs inside Rust via domain-separated SHA-256 + `Argon2id` (`m=12288 KiB`) and constant-time comparison (`subtle::ConstantTimeEq`).
- **Frame-Exact UC Browser-Style Scrubbing:** Configures `ExoPlayer.setSeekParameters(SeekParameters.EXACT)` and delegates swipe math to Rust (`RustBridge.computeScrubTarget` + `RustBridge.formatScrubHud`) with an adaptive precision curve near zero, 16 ms anti-jitter deadband, throttled live preview seeks, and an exact seek commit on release.
- **Async Local MediaStore Gallery:** Queries `MediaStore.Video.Media.EXTERNAL_CONTENT_URI` off the main thread (`VideoRepository`), renders cached 16:9 thumbnails (`ThumbnailLoader`), and toggles smoothly between a 2-column Grid and List layout.
- **AMOLED Adaptive Vector Branding:** Pitch-black `#000000` UI and adaptive vector launcher icon (`ic_launcher`, `ic_launcher_round`) featuring a neon purple/cyan vault shield framing a sharp play glyph.

---

## Architecture

```text
video-vault-player/
├── .github/workflows/
│   └── build-apk.yml                    # CI: cargo test + cargo-ndk + Gradle debug APK
├── gradle.properties                    # Low-RAM Gradle flags (-Xmx1536m, daemon=false)
├── rust-core/
│   ├── .cargo/config.toml               # aarch64-linux-android 16KB page-size linker flag
│   ├── Cargo.toml                       # cdylib: jni, argon2, sha2, subtle, rand_core
│   └── src/lib.rs                       # Argon2id PIN hashing/verify + scrubbing & HUD engine
└── app/
    ├── build.gradle                     # SDK 26..35, NDK 27.2, Media3, Biometric, cargoNdkBuild
    └── src/main/
        ├── AndroidManifest.xml
        ├── res/                         # Pitch-black AMOLED layouts, vector icons & adaptive launcher
        └── java/com/zenith/vaultplayer/
            ├── ZenithApp.java           # Initializes global VaultSessionManager lifecycle hook
            ├── core/
            │   └── RustBridge.java      # JNI bindings to libzenith_core.so
            ├── auth/
            │   ├── VaultSessionManager.java  # Cold-launch & background re-lock enforcement
            │   ├── PinStorage.java           # PHC Argon2id hash & cooldown persistence
            │   └── VaultLockActivity.java    # BiometricPrompt + dark numeric 4–6 digit keypad
            ├── gallery/
            │   ├── VideoItem.java            # Video metadata & duration/size/resolution formatters
            │   ├── VideoRepository.java      # Background MediaStore video indexer
            │   ├── ThumbnailLoader.java      # 6 MiB LruCache async thumbnail decoder
            │   ├── VideoAdapter.java         # 2-column Grid & List RecyclerView adapter
            │   └── GalleryActivity.java      # Runtime permissions, refresh & vault lock button
            └── player/
                ├── PlayerGestureOverlayView.java # Touch router (scrub/brightness/volume/taps)
                └── PlayerActivity.java           # Immersive Media3 ExoPlayer + HUD + controls
```

---

## Gesture Controls

| Area | Action | HUD Feedback |
| :--- | :--- | :--- |
| **Anywhere / Center** | Horizontal Swipe | `[+00:04] (01:23 / 05:40)` with throttled & final exact seek |
| **Left Half** | Vertical Swipe | Sun icon + bar + `Brightness XX%` (`screenBrightness`) |
| **Right Half** | Vertical Swipe | Volume icon + bar + `Volume XX%` (`STREAM_MUSIC`, no OS popup) |
| **Left 40%** | Double Tap | `-10s` exact jump with left neon purple ripple badge |
| **Center 20%** | Double Tap | Toggle Play / Pause |
| **Right 40%** | Double Tap | `+10s` exact jump with right neon cyan ripple badge |
| **Anywhere** | Single Tap | Show / hide top & bottom player controls (auto-hides in 3.5s) |

Top bar controls also include **Aspect Ratio** (`FIT` → `ZOOM` → `FILL`) and **Screen Rotation Lock** (`SCREEN_ORIENTATION_LOCKED` toggle).

---

## Usage Guide

1. **First Launch PIN & Biometric Setup:**
   - On cold launch, `VaultLockActivity` prompts you to create and confirm a **4–6 digit PIN** using the dark numeric keypad.
   - Your PIN is pre-hashed with domain-separated SHA-256 and salted `Argon2id` inside `libzenith_core.so`; only the PHC hash is stored locally.
   - On subsequent opens or when returning from the background, Android's native `BiometricPrompt` triggers automatically alongside the **Use Vault PIN** fallback.
2. **Gallery Permissions & Browsing:**
   - Grant video access (`READ_MEDIA_VIDEO` / selected media on Android 13–16, or `READ_EXTERNAL_STORAGE` on Android 8–12).
   - Browse indexed local videos in **Grid** or **List** layout, pull down to refresh, or tap the lock icon in the top bar to immediately re-lock the vault.
3. **Frame-Exact Playback & Scrubbing:**
   - Tap any video to launch `PlayerActivity` in fullscreen immersive mode.
   - Drag horizontally across the screen to scrub frame-by-frame with live HUD timecodes, or swipe vertically on the left/right edges to fine-tune brightness and media volume.

---

## Local Build & Wireless ADB Install

### Prerequisites

- **JDK 17**
- **Android SDK** (`platforms;android-35`, `build-tools;35.0.0`, `ndk;27.2.12479018`)
- **Rust toolchain** with `aarch64-linux-android` target and `cargo-ndk`:
  ```bash
  rustup target add aarch64-linux-android
  cargo install cargo-ndk --locked
  ```

### Build & Test

`gradle.properties` is pre-tuned for low-RAM machines (`org.gradle.jvmargs=-Xmx1536m`, `org.gradle.daemon=false`, `org.gradle.workers.max=2`):

```bash
# 1. Run Rust unit tests (Argon2id PIN verification + scrub interpolation + HUD formatting)
cargo test --manifest-path rust-core/Cargo.toml

# 2. Compile Rust JNI shared library + Android Debug APK (low-RAM safe)
./gradlew assembleDebug --no-daemon
```

The Gradle `:app:cargoNdkBuild` task automatically compiles `rust-core` for `arm64-v8a` (`--platform 26`) into `app/src/main/jniLibs/arm64-v8a/libzenith_core.so` before packaging `app/build/outputs/apk/debug/app-debug.apk`.

### Wireless ADB Deployment

Pair and connect your Android device over Wi-Fi debugging, verify it is online, and install the debug APK:

```bash
adb connect <DEVICE_IP>:<PORT>
adb devices -l
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

---

## License

Licensed under the [MIT License](LICENSE).
