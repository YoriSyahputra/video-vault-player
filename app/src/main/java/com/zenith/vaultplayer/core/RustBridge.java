package com.zenith.vaultplayer.core;

/**
 * JNI bridge to the native Rust core (`libzenith_core.so`) providing
 * Argon2id + SHA-256 PIN verification and frame-exact gesture scrubbing math.
 */
public final class RustBridge {

    static {
        System.loadLibrary("zenith_core");
    }

    private RustBridge() {
    }

    /**
     * Hashes a 4-6 digit PIN via domain-separated SHA-256 + Argon2id.
     *
     * @return PHC hash string, or {@code null} if the PIN format is invalid.
     */
    public static native String hashPin(String pin);

    /**
     * Constant-time verification of a candidate PIN against a stored PHC hash.
     */
    public static native boolean verifyPin(String pin, String storedHash);

    /**
     * Computes a smoothed, deadband-filtered seek target in milliseconds for horizontal scrubbing.
     */
    public static native long computeScrubTarget(
            long startMs,
            long durationMs,
            float deltaXPx,
            float screenWidthPx,
            long lastEmittedMs
    );

    /**
     * Formats the center gesture HUD label, e.g. {@code [+00:04] (01:23 / 05:40)}.
     */
    public static native String formatScrubHud(long startMs, long targetMs, long durationMs);

    /**
     * Returns the embedded Rust core version string.
     */
    public static native String nativeVersion();
}
