# UPDATE SPEC: Zenith Player v2 — True Vault, Privacy Blur & Management Upgrade

## 1. Branding & Terminology Cleanup

- **Remove all references to "UC Browser"** across the entire codebase (Java comments, Rust comments, UI strings, `SPEC.md`, and `README.md`).
- Replace with neutral terminology: **"Precision Horizontal Gesture Scrubbing"** or **"Frame-Exact Gesture Scrubbing"**.

## 2. True Private Video Vault (Hide from System Gallery)

Transition the app from a public `MediaStore` viewer into an **isolated private video vault** where imported videos exist exclusively inside Zenith Player and disappear from the Android system Gallery/Photos app.

### 2.1 Private Storage & Index Architecture

- **Vault Directory:** Store imported media strictly inside app-private internal storage: `context.getFilesDir() + "/vault/"`.
- **File Obfuscation:** Save each imported file using a random UUID and a non-media extension (e.g., `<uuid>.zvlt`) so system media scanners cannot recognize it. Create an empty `.nomedia` file in both `/vault/` and `/vault_thumbs/`.
- **Private Thumbnails:** Extract a video frame using `MediaMetadataRetriever` on import and save it to `context.getFilesDir() + "/vault_thumbs/<uuid>.jpg"`.
- **Metadata Database:** Use a lightweight local SQLite database (`VaultDatabaseHelper`) storing:
  - `id` (Primary Key)
  - `uuid` (Unique file identifier)
  - `display_title` (Editable filename shown in UI)
  - `vault_path` (Absolute path to `.zvlt` file)
  - `thumb_path` (Absolute path to thumbnail)
  - `size_bytes` (Exact file size in bytes for sorting/display)
  - `duration_ms` (Video duration in milliseconds)
  - `original_mime` (e.g., `video/mp4` for restore compatibility)
  - `created_at` (Import timestamp)

### 2.2 Import & Hide Flow (`+` Floating Action Button)

- Add a prominent **`+` Floating Action Button (FAB)** at the bottom-right of the Main Menu.
- Tapping `+` launches a multi-select video picker (`MediaStore` custom picker or `ActivityResultContracts.OpenMultipleDocuments` with MIME `video/*`).
- **Atomic Import Pipeline (Background Thread with Progress UI):**
  1. Stream-copy the selected video into `filesDir/vault/<uuid>.zvlt` using buffered I/O (no OOM on large files).
  2. Verify integrity: confirm copied file length matches source byte size.
  3. Generate and save private thumbnail, then insert record into SQLite.
  4. **Remove Original from Public Gallery:** Resolve the original `MediaStore` video URI and call `MediaStore.createDeleteRequest(contentResolver, uris)` (Android 11+ Scoped Storage compliant; fallback to `contentResolver.delete()` on API < 30). This prompts system-authorized deletion so the original disappears completely from the device's Gallery/Photos app and remains only inside Zenith.
- **Safety Feature (Restore to Gallery):** Include a **"Restore to Gallery"** option in each video's item menu (`⋮`) that copies the `.zvlt` file back into `MediaStore.Video.Media` (`Movies/ZenithRestored`) and optionally removes it from the vault.

### 2.3 Vault Playback

- Feed the local private file (`Uri.fromFile(new File(vaultPath))`) directly to AndroidX Media3 `ExoPlayer` with `SeekParameters.EXACT`.
- Configure `DefaultDataSource` / `FileDataSource` so `.zvlt` files play seamlessly regardless of extension.

## 3. Main Menu Upgrades

### 3.1 Replace "Lock" Button with "Change PIN / Password"

- Remove the manual "Lock" button from the Main Menu top app bar (auto-lock on backgrounding already handles locking).
- Replace it with a **Key / Security Settings icon ("Change PIN")**.
- **Change PIN Flow:**
  1. Verify identity first (via current PIN validated by Rust JNI or hardware `BiometricPrompt`).
  2. Prompt user to enter a new 4–6 digit PIN.
  3. Confirm the new PIN, hash via Rust JNI (`hashPin`), and overwrite the stored hash.
  4. Show a clean confirmation Toast/Snackbar.

### 3.2 Search Bar

- Add a sleek dark **Search Bar** (or expandable toolbar search) in the Main Menu header.
- Filter the RecyclerView list in real-time (case-insensitive substring match against `display_title`).

### 3.3 Sort / Filter by File Size

- Add a **Sort button** in the Main Menu toolbar opening a compact dark popup menu/bottom sheet with options:
  - **Size: Smallest to Largest** (`ORDER BY size_bytes ASC`)
  - **Size: Largest to Smallest** (`ORDER BY size_bytes DESC`)
  - **Date Added: Newest First** (`ORDER BY created_at DESC`, default)
  - **Name: A–Z** (`ORDER BY display_title COLLATE NOCASE ASC`)
- Persist the selected sort mode in `SharedPreferences` and combine it seamlessly with active search queries.

### 3.4 Rename & Item Management

- Add a `⋮` (overflow menu) button on every video card (also triggered via long-press) with:
  - **Rename:** Opens a dark Material dialog pre-filled with `display_title`. Validates non-empty input, updates SQLite `display_title`, and refreshes the item immediately without touching the underlying `.zvlt` file.
  - **Restore to Gallery:** Exports video back to public storage.
  - **Delete Permanently:** Deletes `.zvlt`, thumbnail, and SQLite row after confirmation dialog.

## 4. Video Player Enhancement: Mute Toggle

- Add a **Mute / Unmute toggle button** directly on the video player control overlay bar (next to Play/Pause or Aspect Ratio).
- **Behavior:**
  - Tapping **Mute** saves the current player volume (`lastVolume`), sets `player.setVolume(0f)`, and switches the icon to `volume_off`.
  - Tapping **Unmute** restores `player.setVolume(lastVolume)` (defaulting to `1.0f`) and switches the icon back to `volume_up`.
  - If the user swipes vertically on the right side to raise volume while muted, automatically clear the mute state and update the icon.

## 5. System Navigation / Recent Apps Privacy Blur

- Prevent video thumbnails, filenames, or playback frames from being visible in the Android Recent Apps / Overview switcher.
- **Implementation (Apply across `MainActivity` and `PlayerActivity` via a shared `BaseSecureActivity`):**
  - Include a root privacy overlay layer in the layout hierarchy.
  - On `onWindowFocusChanged(boolean hasFocus)` (when `!hasFocus`) and `onPause()`:
    - On Android 12+ (API 31+): Apply `RenderEffect.createBlurEffect(45f, 45f, Shader.TileMode.CLAMP)` to the main content container AND fade in a translucent dark frost scrim with the centered Zenith logo so the OS captures a blurred preview for the Recents card.
    - On API < 31: Show an opaque dark privacy shield overlay with the Zenith logo.
    - Auto-pause video playback if currently playing.
  - On `onWindowFocusChanged(true)` and `onResume()`: Clear the `RenderEffect` blur and hide the overlay once the screen is active/unlocked.

## 6. Docs, Git & Deployment

- Update `README.md` to document the Private Vault workflow, Mute button, Search/Size-Sort/Rename features, Change PIN flow, and Privacy Blur (with zero mention of UC Browser).
- Make clean, atomic commits per feature (`refactor: remove third-party browser references`, `feat(vault): implement private internal vault storage and gallery import/hide`, `feat(ui): add search, size sort, rename, and change pin`, `feat(player): add mute toggle`, `feat(security): add recent apps privacy blur`, `docs: update README`).
- Push to `origin main`, compile debug APK, and install via wireless ADB (`adb install -r`).
