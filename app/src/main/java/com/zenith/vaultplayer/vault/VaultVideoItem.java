package com.zenith.vaultplayer.vault;

import android.net.Uri;
import android.text.TextUtils;

import androidx.annotation.NonNull;

import java.io.File;
import java.util.Locale;

/**
 * Immutable metadata record representing a private video stored in internal vault storage.
 */
public final class VaultVideoItem {

    private final long id;
    private final String uuid;
    private final String displayTitle;
    private final String vaultPath;
    private final String thumbPath;
    private final long sizeBytes;
    private final long durationMs;
    private final String originalMime;
    private final long createdAt;

    public VaultVideoItem(
            long id,
            @NonNull String uuid,
            @NonNull String displayTitle,
            @NonNull String vaultPath,
            @NonNull String thumbPath,
            long sizeBytes,
            long durationMs,
            @NonNull String originalMime,
            long createdAt
    ) {
        this.id = id;
        this.uuid = uuid;
        this.displayTitle = displayTitle;
        this.vaultPath = vaultPath;
        this.thumbPath = thumbPath;
        this.sizeBytes = Math.max(0L, sizeBytes);
        this.durationMs = Math.max(0L, durationMs);
        this.originalMime = TextUtils.isEmpty(originalMime) ? "video/mp4" : originalMime;
        this.createdAt = createdAt;
    }

    public long getId() {
        return id;
    }

    @NonNull
    public String getUuid() {
        return uuid;
    }

    @NonNull
    public String getDisplayTitle() {
        return displayTitle;
    }

    @NonNull
    public String getVaultPath() {
        return vaultPath;
    }

    @NonNull
    public String getThumbPath() {
        return thumbPath;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public long getDurationMs() {
        return durationMs;
    }

    @NonNull
    public String getOriginalMime() {
        return originalMime;
    }

    public long getCreatedAt() {
        return createdAt;
    }

    @NonNull
    public Uri getFileUri() {
        return Uri.fromFile(new File(vaultPath));
    }

    @NonNull
    public String getFormattedDuration() {
        long totalSeconds = durationMs / 1000L;
        long hours = totalSeconds / 3600L;
        long minutes = (totalSeconds % 3600L) / 60L;
        long seconds = totalSeconds % 60L;
        if (hours > 0L) {
            return String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds);
        }
        return String.format(Locale.US, "%02d:%02d", minutes, seconds);
    }

    @NonNull
    public String getFormattedSize() {
        if (sizeBytes < 1024L * 1024L) {
            return String.format(Locale.US, "%.0f KB", Math.max(1.0, sizeBytes / 1024.0));
        }
        double mb = sizeBytes / (1024.0 * 1024.0);
        if (mb < 1024.0) {
            return String.format(Locale.US, "%.1f MB", mb);
        }
        return String.format(Locale.US, "%.2f GB", mb / 1024.0);
    }

    @NonNull
    public String getFormatBadge() {
        int slash = originalMime.indexOf('/');
        if (slash >= 0 && slash + 1 < originalMime.length()) {
            String sub = originalMime.substring(slash + 1).toUpperCase(Locale.US);
            if ("X-MATROSKA".equals(sub) || "MATROSKA".equals(sub)) {
                return "MKV";
            }
            if ("QUICKTIME".equals(sub)) {
                return "MOV";
            }
            if ("3GPP".equals(sub)) {
                return "3GP";
            }
            if (sub.length() <= 5) {
                return sub;
            }
        }
        return "VAULT";
    }

    @NonNull
    public String getMetadataSummary() {
        return getFormattedSize() + " • Private Vault";
    }
}
