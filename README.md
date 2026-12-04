<div align="center">

# Zenith Player

**Ultra-lightweight, offline Android private video vault & player built with Native Java and a Rust JNI core — featuring isolated storage, precision horizontal gesture scrubbing, Biometric/PIN security, and Recent Apps privacy blur.**

[![Build Zenith Player APK](https://github.com/YoriSyahputra/video-vault-player/actions/workflows/build-apk.yml/badge.svg)](https://github.com/YoriSyahputra/video-vault-player/actions/workflows/build-apk.yml)
[![Android](https://img.shields.io/badge/Android-API%2026--35-3DDC84?style=flat-square&logo=android&logoColor=white)](https://developer.android.com)
[![Java](https://img.shields.io/badge/Java-17-ED8B00?style=flat-square&logo=openjdk&logoColor=white)](https://openjdk.org/)
[![Rust NDK](https://img.shields.io/badge/Rust%20NDK-arm64--v8a-CE422B?style=flat-square&logo=rust&logoColor=white)](https://www.rust-lang.org/)
[![Media3](https://img.shields.io/badge/Media3-ExoPlayer%201.4.1-6366F1?style=flat-square)](https://developer.android.com/media/media3)
[![License: MIT](https://img.shields.io/badge/License-MIT-06B6D4?style=flat-square)](LICENSE)

</div>

---

## Feature Highlights

- **True Private Video Vault (Hidden from System Gallery):** Imports videos atomically into app-private internal storage (`filesDir/vault/<uuid>.zvlt`) and extracts JPEG frames into `filesDir/vault_thumbs/<uuid>.jpg`, both shielded with `.nomedia` files and indexed in a local SQLite database (`VaultDatabaseHelper`). Buffered streaming copies are byte-size verified before invoking `MediaStore.createDeleteRequest` (API 30+; direct delete on API < 30) so originals vanish from Android's Gallery/Photos app. Includes **Restore to Gallery** (`Movies/ZenithRestored`) per item.
- **Biometric + Rust-Verified PIN Gate & Change PIN:** Locks immediately on cold launch and background return (`VaultSessionManager`), auto-triggers AndroidX `BiometricPrompt`, and verifies 4–6 digit PINs inside Rust (`RustBridge.verifyPin` / `RustBridge.hashPin`) via domain-separated SHA-256 + `Argon2id` (`m=12288 KiB`) and constant-time comparison (`subtle::ConstantTimeEq`). Includes an in-app **Change PIN** flow that re-verifies identity before updating the stored hash.
- **Vault Management (Search, File-Size Sort, Rename):** Real-time case-insensitive substring search bar, persisted sorting (**Date Added: Newest**, **Size: Smallest to Largest**, **Size: Largest to Smallest**, **Name: A–Z**), Grid/List layout toggle, and per-item `⋮` / long-press actions (**Rename**, **Restore to Gallery**, **Delete Permanently**).
- **Frame-Exact Gesture Scrubbing & Mute Toggle:** Feeds `.zvlt` files directly through Media3 `DefaultDataSource` + `ExoPlayer` with `SeekParameters.EXACT`, delegates swipe math to Rust (`RustBridge.computeScrubTarget` + `RustBridge.formatScrubHud`), and pairs gestures with an on-screen **Mute / Unmute** button synced with right-side vertical volume swipes.
- **Recent Apps / Task Switcher Privacy Blur:** Shared `BaseSecureActivity` applies Android 12+ `RenderEffect.createBlurEffect(45f, 45f, Shader.TileMode.CLAMP)` + a translucent dark frost shield (opaque dark shield on API < 31) on `onWindowFocusChanged(false)` and `onPause()`, while auto-pausing playback so private frames, titles, and thumbnails stay hidden in the Android Recents switcher.
- **Low-Memory Footprint & Adaptive Branding:** Pure Native Java UI, 6 MiB `LruCache` thumbnail decoding, 12 MiB `DefaultLoadControl` buffer, stripped 16 KB ELF-aligned `libzenith_core.so`, and pitch-black `#000000` AMOLED adaptive vector shield branding.

---

## Architecture

```text
video-vault-player/
├── .github/workflows/
│   └── build-apk.yml                         # CI: cargo test + cargo-ndk + Gradle debug APK
├── gradle.properties                         # Low-RAM Gradle flags (-Xmx1536m, daemon=false)
├── rust-core/
│   ├── .cargo/config.toml                    # aarch64-linux-android 16KB page-size linker flag
│   ├── Cargo.toml                            # cdylib: jni, argon2, sha2, subtle, rand_core
│   └── src/lib.rs                            # Argon2id PIN hashing/verify + scrubbing & HUD math
└── app/
    ├── build.gradle                          # SDK 26..35, NDK 27.2, Media3, Biometric, cargoNdkBuild
    └── src/main/
        ├── AndroidManifest.xml
        ├── res/                              # AMOLED layouts, vector icons & adaptive launcher
        └── java/com/zenith/vaultplayer/
            ├── ZenithApp.java                # Initializes global VaultSessionManager lifecycle hook
            ├── core/
            │   └── RustBridge.java           # JNI bindings to libzenith_core.so
            ├── security/
            │   └── BaseSecureActivity.java   # Recent Apps RenderEffect blur + frost privacy shield
            ├── auth/
            │   ├── VaultSessionManager.java  # Cold-launch & background re-lock enforcement
            │   ├── PinStorage.java           # PHC Argon2id hash, cooldown & sort order persistence
            │   └── VaultLockActivity.java    # BiometricPrompt, dark keypad & Change PIN flow
            ├── vault/
            │   ├── VaultVideoItem.java       # Private vault record & size/duration/MIME helpers
            │   ├── VaultDatabaseHelper.java  # SQLite metadata index, LIKE search & size sorting
            │   └── VaultStorageManager.java  # Buffered .zvlt import, integrity check & gallery restore
            ├── gallery/
            │   ├── VideoItem.java            # Public MediaStore entry used during import picking
            │   ├── VideoRepository.java      # Background MediaStore indexer for import picker
            │   ├── ThumbnailLoader.java      # 6 MiB LruCache for vault JPEG & picker thumbnails
            │   ├── VideoAdapter.java         # Grid/List vault adapter with overflow & long-press menu
            │   ├── PickerVideoAdapter.java   # Multi-select grid adapter for public video import
            │   ├── VaultImportPickerActivity.java # Multi-select MediaStore + SAF import picker
            │   └── GalleryActivity.java      # Vault home: search, size sort, rename, + FAB & Change PIN
            └── player/
                ├── PlayerGestureOverlayView.java # Precision gesture router (scrub/brightness/volume/taps)
                └── PlayerActivity.java           # Immersive Media3 ExoPlayer, HUD, mute & controls
```

---

## Gesture & Player Controls

| Area / Control | Action | HUD / Player Feedback |
| :--- | :--- | :--- |
| **Anywhere / Center** | Horizontal Swipe | `[+00:04] (01:23 / 05:40)` with throttled & final exact seek |
| **Left Half** | Vertical Swipe | Sun icon + bar + `Brightness XX%` (`screenBrightness`) |
| **Right Half** | Vertical Swipe | Volume icon + bar + `Volume XX%` (`STREAM_MUSIC`; auto-unmutes when raised) |
| **Left 40%** | Double Tap | `-10s` exact jump with left neon purple ripple badge |
| **Center 20%** | Double Tap | Toggle Play / Pause |
| **Right 40%** | Double Tap | `+10s` exact jump with right neon cyan ripple badge |
| **Anywhere** | Single Tap | Show / hide top & bottom player controls (auto-hides in 3.5s) |
| **Mute Button** | Tap `volume_up` / `volume_off` | Toggles `player.setVolume(0f)` / restores `lastPlayerVolume` |
| **Top Bar** | Aspect / Rotation Lock | Cycles `FIT` → `ZOOM` → `FILL` and toggles `SCREEN_ORIENTATION_LOCKED` |

---

## Usage Guide

1. **First Launch PIN & Biometric Setup:**
   - On cold launch, `VaultLockActivity` prompts you to create and confirm a **4–6 digit PIN** via the dark numeric keypad.
   - Your PIN is pre-hashed with SHA-256 and salted `Argon2id` inside `libzenith_core.so`; subsequent unlocks auto-trigger `BiometricPrompt` with PIN fallback.
   - Tap the **Key icon** in the Main Menu top bar at any time to run the **Change PIN** flow (verifies current PIN or biometric before hashing and saving a new PIN).
2. **Import & Hide Videos (`+` FAB):**
   - Tap the bottom-right **`+` FAB** to open the multi-select video picker (with `Files` SAF fallback), select clips, and tap **Import & Hide Selected**.
   - Videos are buffered into `filesDir/vault/<uuid>.zvlt`, byte-verified, thumbnailed privately, indexed in SQLite, and submitted to `MediaStore.createDeleteRequest` so originals disappear from your public Gallery.
3. **Search, Sort, Rename & Restore:**
   - Filter in real time via the **Search** bar, tap **Sort** to order by file size (`Smallest` / `Largest`), date, or name, and tap `⋮` (or long-press) on any video card to **Rename**, **Restore to Gallery** (`Movies/ZenithRestored`), or **Delete Permanently**.
4. **Frame-Exact Playback & Privacy Protection:**
   - Tap any vault video for fullscreen playback with precision horizontal gesture scrubbing and the **Mute** button.
   - Switching to Recent Apps or losing window focus blurs the screen (Android 12+ `RenderEffect` + dark frost shield), pauses active playback, and locks the vault upon backgrounding.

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

```bash
adb connect <DEVICE_IP>:<PORT>
adb devices -l
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

---

## License

Licensed under the [MIT License](LICENSE).
