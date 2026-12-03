package com.zenith.vaultplayer.gallery;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Queries {@link MediaStore.Video.Media#EXTERNAL_CONTENT_URI} asynchronously on a
 * dedicated worker thread and delivers results on the main thread.
 */
public final class VideoRepository {

    public interface Callback {
        void onVideosLoaded(@NonNull List<VideoItem> videos);
    }

    private final ContentResolver contentResolver;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    public VideoRepository(@NonNull Context context) {
        this.contentResolver = context.getApplicationContext().getContentResolver();
    }

    public void loadVideos(@NonNull Callback callback) {
        executor.execute(() -> {
            List<VideoItem> result = queryMediaStore();
            mainHandler.post(() -> callback.onVideosLoaded(result));
        });
    }

    @NonNull
    private List<VideoItem> queryMediaStore() {
        List<VideoItem> items = new ArrayList<>();
        String[] projection = new String[]{
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.TITLE,
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.DURATION,
                MediaStore.Video.Media.SIZE,
                MediaStore.Video.Media.WIDTH,
                MediaStore.Video.Media.HEIGHT,
                MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
                MediaStore.Video.Media.DATE_MODIFIED
        };

        String selection = MediaStore.Video.Media.SIZE + " > 0";
        String sortOrder = MediaStore.Video.Media.DATE_MODIFIED + " DESC";

        try (Cursor cursor = contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                null,
                sortOrder
        )) {
            if (cursor == null) {
                return items;
            }
            int idCol = cursor.getColumnIndex(MediaStore.Video.Media._ID);
            int titleCol = cursor.getColumnIndex(MediaStore.Video.Media.TITLE);
            int nameCol = cursor.getColumnIndex(MediaStore.Video.Media.DISPLAY_NAME);
            int durCol = cursor.getColumnIndex(MediaStore.Video.Media.DURATION);
            int sizeCol = cursor.getColumnIndex(MediaStore.Video.Media.SIZE);
            int widthCol = cursor.getColumnIndex(MediaStore.Video.Media.WIDTH);
            int heightCol = cursor.getColumnIndex(MediaStore.Video.Media.HEIGHT);
            int bucketCol = cursor.getColumnIndex(MediaStore.Video.Media.BUCKET_DISPLAY_NAME);
            int modifiedCol = cursor.getColumnIndex(MediaStore.Video.Media.DATE_MODIFIED);

            if (idCol < 0) {
                return items;
            }

            while (cursor.moveToNext()) {
                long id = cursor.getLong(idCol);
                Uri uri = ContentUris.withAppendedId(
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id);
                String title = titleCol >= 0 ? nonNull(cursor.getString(titleCol)) : "";
                String displayName = nameCol >= 0 ? nonNull(cursor.getString(nameCol)) : "Video";
                long duration = durCol >= 0 ? cursor.getLong(durCol) : 0L;
                long size = sizeCol >= 0 ? cursor.getLong(sizeCol) : 0L;
                int width = widthCol >= 0 ? cursor.getInt(widthCol) : 0;
                int height = heightCol >= 0 ? cursor.getInt(heightCol) : 0;
                String bucket = bucketCol >= 0 ? nonNull(cursor.getString(bucketCol)) : "";
                long modified = modifiedCol >= 0 ? cursor.getLong(modifiedCol) : 0L;

                items.add(new VideoItem(
                        id, uri, title, displayName, duration, size, width, height, bucket, modified));
            }
        } catch (SecurityException ignored) {
            // Permission revoked mid-query; return empty list cleanly.
        }
        return items;
    }

    @NonNull
    private static String nonNull(String value) {
        return value != null ? value : "";
    }

    public void shutdown() {
        mainHandler.removeCallbacksAndMessages(null);
        executor.shutdownNow();
    }
}
