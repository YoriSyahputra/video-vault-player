# SPEC: Zenith Player (Native Java + Rust JNI Android Video Player)

## 1. Objective

Build an ultra-lightweight, offline Android local video player using **Native Java (Android SDK)** and a **Rust JNI core (`cargo-ndk`)**. Prioritize low RAM usage (<40MB), smooth high-refresh-rate UI, frame-exact UC Browser-style horizontal scrubbing, biometric/PIN lock, and custom launcher branding.

## 2. Tech Stack & Constraints

- **Android App:** Native Java (Min SDK 26, Target SDK 35, Gradle CLI — no Android Studio dependency).
- **Gradle Memory Config:** Optimize `gradle.properties` for low-RAM machines (`org.gradle.jvmargs=-Xmx1536m`, `org.gradle.daemon=false`).
- **Native Core:** Rust (2021 edition, `cdylib`) compiled for `arm64-v8a` via `cargo-ndk` + `jni` crate.
- **Media Engine:** AndroidX Media3 (`media3-exoplayer`, `media3-ui`) with `SeekParameters.EXACT`.
- **Security:** AndroidX `BiometricPrompt` (hardware fingerprint) + fallback 4–6 digit PIN hashed & verified inside Rust (`sha2`/`argon2`).
- **CI/CD & Deploy:**
  - GitHub Actions workflow (`.github/workflows/build-apk.yml`) to compile Rust NDK + Debug APK automatically.
  - Direct wireless ADB deployment: `adb install -r app/build/outputs/apk/debug/app-debug.apk`.

## 3. Core Features

### 3.1 App Lock Gate (Biometric + PIN)

- Enforce lock screen immediately on cold launch and `onResume` after backgrounding.
- Auto-trigger native `BiometricPrompt` (Fingerprint / Device Credential) on open.
- Provide clean dark numeric keypad for 4–6 digit PIN setup (first launch) and fallback unlock.
- Route PIN hashing and constant-time verification through Rust JNI (`verifyPin`, `hashPin`).

### 3.2 Local Gallery Indexer

- Request runtime permissions: `READ_MEDIA_VIDEO` (Android 13+) and `READ_EXTERNAL_STORAGE` (legacy).
- Query `MediaStore.Video.Media.EXTERNAL_CONTENT_URI` on a background thread.
- Display RecyclerView grid/list with video thumbnails, title, duration, and file size.

### 3.3 Frame-Exact Gesture Video Player (UC Browser Style)

- Fullscreen immersive mode (`PlayerView` + `SeekParameters.EXACT`).
- **Horizontal Swipe (Anywhere / Center):**
  - Pass touch delta (`deltaX`, screen width, video duration) to Rust JNI scrubber engine for smooth, non-jittery millisecond interpolation.
  - Display real-time center HUD overlay: `[+00:04] (01:23 / 05:40)`.
  - Execute exact frame seek on move (throttled) and final exact seek on `ACTION_UP`.
- **Vertical Swipe:**
  - Left half: Adjust window brightness (`WindowManager.LayoutParams.screenBrightness`) with HUD percentage.
  - Right half: Adjust media volume (`AudioManager.STREAM_MUSIC`) with HUD bar.
- **Double Tap (Left/Right):** Instant -10s / +10s seek with ripple feedback.
- **Controls:** Auto-hiding play/pause, timeline bar, aspect ratio toggle (Fit/Zoom/Fill), and screen rotation lock.

### 3.4 Branding & Adaptive App Icon

- Generate clean custom vector adaptive launcher icon (`ic_launcher`, `ic_launcher_round`, `ic_launcher_foreground`, `ic_launcher_background`).
- Theme: Pitch-black AMOLED background (`#000000`) with a minimalist neon purple/cyan vault shield framing a sharp play glyph.

## 4. Documentation (`README.md`) & GitHub Metadata

- Create a polished, portfolio-grade `README.md` containing:
  - Centered header, project tagline, and Shields.io badges (Android, Java, Rust NDK, Media3, MIT License, CI Build).
  - Feature highlights and ASCII architecture tree.
  - Markdown table for Gesture Controls (Area, Action, HUD Feedback).
  - Step-by-step usage guide (First launch PIN/Fingerprint setup, gallery permissions, gesture scrubbing).
  - Local build & wireless ADB install instructions.
  - MIT `LICENSE` file.
- Repository setup via GitHub CLI:
  - Visibility: **Public** (`gh repo create video-vault-player --public --source=. --remote=origin`).
  - Set repo description: `"Ultra-lightweight Android video player built with Native Java & Rust JNI featuring frame-exact scrubbing and biometric lock."`
  - Add GitHub topics/tags via `gh repo edit --add-topic android,java,rust,jni,exoplayer,video-player,biometric,ndk`.

## 5. Git Workflow

- Initialize git and create the public repository first.
- Make **atomic, conventional commits** after every completed milestone (`chore:`, `feat(rust):`, `feat(auth):`, `feat(gallery):`, `feat(player):`, `docs:`, `ci:`) and push to `origin main`.
