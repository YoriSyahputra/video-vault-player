package com.zenith.vaultplayer.gallery;

import android.net.Uri;
import android.text.TextUtils;

import androidx.annotation.NonNull;

import java.util.Locale;

/**
 * Immutable MediaStore descriptor for a locally stored video asset.
 */
public final class VideoItem {

    private final long id;
    private final Uri uri;
    private final String title;
    private final String displayName;
    private final long durationMs;
    private final long sizeBytes;
    private final int width;
    private final int height;
    private final String bucketName;
    private final long dateModifiedSec;

    public VideoItem(
            long id,
            @NonNull Uri uri,
            @NonNull String title,
            @NonNull String displayName,
            long durationMs,
            long sizeBytes,
            int width,
            int height,
            @NonNull String bucketName,
            long dateModifiedSec
    ) {
        this.id = id;
        this.uri = uri;
        this.title = title;
        this.displayName = displayName;
        this.durationMs = Math.max(0L, durationMs);
        this.sizeBytes = Math.max(0L, sizeBytes);
        this.width = Math.max(0, width);
        this.height = Math.max(0, height);
        this.bucketName = bucketName;
        this.dateModifiedSec = dateModifiedSec;
    }

    public long getId() {
        return id;
    }

    @NonNull
    public Uri getUri() {
        return uri;
    }

    @NonNull
    public String getTitle() {
        return !TextUtils.isEmpty(title) ? title : displayName;
    }

    @NonNull
    public String getDisplayName() {
        return displayName;
    }

    public long getDurationMs() {
        return durationMs;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public int getWidth() {
        return width;
    }

    public int getHeight() {
        return height;
    }

    @NonNull
    public String getBucketName() {
        return bucketName;
    }

    public long getDateModifiedSec() {
        return dateModifiedSec;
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
    public String getResolutionBadge() {
        int shortEdge = Math.min(width, height);
        int longEdge = Math.max(width, height);
        if (shortEdge <= 0 || longEdge <= 0) {
            return "VIDEO";
        }
        if (shortEdge >= 2160 || longEdge >= 3840) {
            return "4K";
        }
        if (shortEdge >= 1080 || longEdge >= 1920) {
            return "1080p";
        }
        if (shortEdge >= 720 || longEdge >= 1280) {
            return "720p";
        }
        if (shortEdge >= 480) {
            return "480p";
        }
        return shortEdge + "p";
    }

    @NonNull
    public String getMetadataSummary() {
        if (TextUtils.isEmpty(bucketName)) {
            return getFormattedSize();
        }
        return getFormattedSize() + " • " + bucketName;
    }
}
