package com.zenith.vaultplayer.gallery;

import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.LruCache;
import android.util.Size;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.zenith.vaultplayer.R;

import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Low-RAM asynchronous video thumbnail loader backed by a 6 MiB {@link LruCache}.
 */
public final class ThumbnailLoader {

    private static final int CACHE_SIZE_BYTES = 6 * 1024 * 1024;
    private static final int THUMB_WIDTH = 320;
    private static final int THUMB_HEIGHT = 180;

    private final ContentResolver contentResolver;
    private final ExecutorService executor = Executors.newFixedThreadPool(2);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final LruCache<Long, Bitmap> memoryCache = new LruCache<Long, Bitmap>(CACHE_SIZE_BYTES) {
        @Override
        protected int sizeOf(@NonNull Long key, @NonNull Bitmap value) {
            return value.getAllocationByteCount();
        }
    };

    public ThumbnailLoader(@NonNull Context context) {
        this.contentResolver = context.getApplicationContext().getContentResolver();
    }

    public void load(@NonNull VideoItem item, @NonNull ImageView target) {
        long videoId = item.getId();
        target.setTag(videoId);

        Bitmap cached = memoryCache.get(videoId);
        if (cached != null && !cached.isRecycled()) {
            target.setImageBitmap(cached);
            return;
        }

        target.setImageResource(R.drawable.ic_video_placeholder);

        executor.execute(() -> {
            Bitmap loaded = decodeThumbnail(item);
            if (loaded != null) {
                memoryCache.put(videoId, loaded);
                mainHandler.post(() -> {
                    if (Objects.equals(target.getTag(), videoId)) {
                        target.setImageBitmap(loaded);
                    }
                });
            }
        });
    }

    @SuppressWarnings("deprecation")
    @Nullable
    private Bitmap decodeThumbnail(@NonNull VideoItem item) {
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
