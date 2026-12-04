package com.zenith.vaultplayer.gallery;

import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.util.LruCache;
import android.util.Size;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.zenith.vaultplayer.R;
import com.zenith.vaultplayer.vault.VaultVideoItem;

import java.io.File;
import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Low-RAM asynchronous thumbnail loader backed by a 6 MiB {@link LruCache}
 * supporting both private vault JPEG thumbnails and MediaStore video previews.
 */
public final class ThumbnailLoader {

    private static final int CACHE_SIZE_BYTES = 6 * 1024 * 1024;
    private static final int THUMB_WIDTH = 320;
    private static final int THUMB_HEIGHT = 180;

    private final ContentResolver contentResolver;
    private final ExecutorService executor = Executors.newFixedThreadPool(2);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> memoryCache = new LruCache<String, Bitmap>(CACHE_SIZE_BYTES) {
        @Override
        protected int sizeOf(@NonNull String key, @NonNull Bitmap value) {
            return value.getAllocationByteCount();
        }
    };

    public ThumbnailLoader(@NonNull Context context) {
        this.contentResolver = context.getApplicationContext().getContentResolver();
    }

    public void load(@NonNull VideoItem item, @NonNull ImageView target) {
        String key = "ms:" + item.getId();
        target.setTag(key);

        Bitmap cached = memoryCache.get(key);
        if (cached != null && !cached.isRecycled()) {
            target.setImageBitmap(cached);
            return;
        }

        target.setImageResource(R.drawable.ic_video_placeholder);

        executor.execute(() -> {
            Bitmap loaded = decodeMediaStoreThumbnail(item);
            if (loaded != null) {
                memoryCache.put(key, loaded);
                mainHandler.post(() -> {
                    if (Objects.equals(target.getTag(), key)) {
                        target.setImageBitmap(loaded);
                    }
                });
            }
        });
    }

    public void loadVaultThumbnail(@NonNull VaultVideoItem item, @NonNull ImageView target) {
        String key = "vault:" + item.getUuid();
        target.setTag(key);

        Bitmap cached = memoryCache.get(key);
        if (cached != null && !cached.isRecycled()) {
            target.setImageBitmap(cached);
            return;
        }

        target.setImageResource(R.drawable.ic_video_placeholder);

        executor.execute(() -> {
            Bitmap loaded = decodeVaultThumbnail(item);
            if (loaded != null) {
                memoryCache.put(key, loaded);
                mainHandler.post(() -> {
                    if (Objects.equals(target.getTag(), key)) {
                        target.setImageBitmap(loaded);
                    }
                });
            }
        });
    }

    public void evictVaultThumbnail(@NonNull String uuid) {
        memoryCache.remove("vault:" + uuid);
    }

    @Nullable
    private Bitmap decodeVaultThumbnail(@NonNull VaultVideoItem item) {
        String thumbPath = item.getThumbPath();
        if (!TextUtils.isEmpty(thumbPath)) {
            File file = new File(thumbPath);
            if (file.exists()) {
                Bitmap decoded = BitmapFactory.decodeFile(thumbPath);
                if (decoded != null) {
                    return decoded;
                }
            }
        }

        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(item.getVaultPath());
            Bitmap frame = retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if (frame == null) {
                frame = retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            }
            if (frame != null && frame.getWidth() > THUMB_WIDTH && frame.getHeight() > 0) {
                int h = Math.max(1, Math.round(frame.getHeight() * (float) THUMB_WIDTH / frame.getWidth()));
                Bitmap scaled = Bitmap.createScaledBitmap(frame, THUMB_WIDTH, h, true);
                if (scaled != frame) {
                    frame.recycle();
                }
                return scaled;
            }
            return frame;
        } catch (RuntimeException ignored) {
            return null;
        } finally {
            try {
                retriever.release();
            } catch (Exception ignored) {
            }
        }
    }

    @SuppressWarnings("deprecation")
    @Nullable
    private Bitmap decodeMediaStoreThumbnail(@NonNull VideoItem item) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                return contentResolver.loadThumbnail(
                        item.getUri(), new Size(THUMB_WIDTH, THUMB_HEIGHT), null);
            }
            return MediaStore.Video.Thumbnails.getThumbnail(
                    contentResolver,
                    item.getId(),
                    MediaStore.Video.Thumbnails.MINI_KIND,
                    null
            );
        } catch (IOException | RuntimeException ignored) {
            return null;
        }
    }

    public void release() {
        mainHandler.removeCallbacksAndMessages(null);
        executor.shutdownNow();
        memoryCache.evictAll();
    }
}
