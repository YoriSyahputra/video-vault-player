package com.zenith.vaultplayer.vault;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Manages atomic import into app-private {@code filesDir/vault/*.zvlt} storage,
 * {@code .nomedia} shielding, private JPEG thumbnail extraction, public MediaStore
 * restoration, and permanent deletion.
 */
public final class VaultStorageManager {

    public interface ImportProgressListener {
        void onProgress(int completedCount, int totalCount, @NonNull String currentTitle);
        void onComplete(@NonNull ImportResult result);
    }

    public interface QueryCallback {
        void onResult(@NonNull List<VaultVideoItem> items, int totalVaultCount);
    }

    public interface RestoreCallback {
        void onComplete(boolean success, @Nullable String errorMessage);
    }

    public static final class ImportResult {
        public final int importedCount;
        public final int failedCount;
        public final List<Uri> mediaStoreUrisToDelete;

        ImportResult(int importedCount, int failedCount, @NonNull List<Uri> mediaStoreUrisToDelete) {
            this.importedCount = importedCount;
            this.failedCount = failedCount;
            this.mediaStoreUrisToDelete = mediaStoreUrisToDelete;
        }
    }

    private static final int COPY_BUFFER_BYTES = 64 * 1024;
    private static final int THUMB_MAX_WIDTH = 480;
    private static final int THUMB_JPEG_QUALITY = 82;

    private final Context appContext;
    private final ContentResolver contentResolver;
    private final VaultDatabaseHelper dbHelper;
    private final File vaultDir;
    private final File thumbDir;
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    public VaultStorageManager(@NonNull Context context) {
        this.appContext = context.getApplicationContext();
        this.contentResolver = appContext.getContentResolver();
        this.dbHelper = VaultDatabaseHelper.getInstance(appContext);
        this.vaultDir = new File(appContext.getFilesDir(), "vault");
        this.thumbDir = new File(appContext.getFilesDir(), "vault_thumbs");
        ensureVaultDirectories();
    }

    private void ensureVaultDirectories() {
        ensureDirWithNomedia(vaultDir);
        ensureDirWithNomedia(thumbDir);
    }

    private static void ensureDirWithNomedia(@NonNull File dir) {
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        File nomedia = new File(dir, ".nomedia");
        if (!nomedia.exists()) {
            try {
                //noinspection ResultOfMethodCallIgnored
                nomedia.createNewFile();
            } catch (IOException ignored) {
            }
        }
    }

    public void queryVaultVideos(
            @Nullable String searchQuery,
            @NonNull VaultDatabaseHelper.SortOrder sortOrder,
            @NonNull QueryCallback callback
    ) {
        ioExecutor.execute(() -> {
            List<VaultVideoItem> items = dbHelper.queryVideos(searchQuery, sortOrder);
            int total = TextUtils.isEmpty(searchQuery)
                    ? items.size()
                    : dbHelper.getTotalVaultCount();
            mainHandler.post(() -> callback.onResult(items, total));
        });
    }

    public void renameVideo(long id, @NonNull String newTitle, @NonNull Runnable onDone) {
        ioExecutor.execute(() -> {
            dbHelper.updateDisplayTitle(id, newTitle);
            mainHandler.post(onDone);
        });
    }

    public void deletePermanently(@NonNull VaultVideoItem item, @NonNull Runnable onDone) {
        ioExecutor.execute(() -> {
            deleteQuietly(new File(item.getVaultPath()));
            deleteQuietly(new File(item.getThumbPath()));
            dbHelper.deleteVideoRow(item.getId());
            mainHandler.post(onDone);
        });
    }

    public void importVideos(
            @NonNull List<Uri> sourceUris,
            @NonNull ImportProgressListener listener
    ) {
        ioExecutor.execute(() -> {
            ensureVaultDirectories();
            int total = sourceUris.size();
            int imported = 0;
            int failed = 0;
            List<Uri> pendingSystemDeletes = new ArrayList<>();

            for (int i = 0; i < total; i++) {
                Uri sourceUri = sourceUris.get(i);
                SourceMeta meta = readSourceMetadata(sourceUri);
                String displayTitle = stripExtension(meta.displayName);
                int step = i + 1;
                mainHandler.post(() -> listener.onProgress(step, total, displayTitle));

                String uuid = UUID.randomUUID().toString();
                File vaultFile = new File(vaultDir, uuid + ".zvlt");
                File thumbFile = new File(thumbDir, uuid + ".jpg");

                try {
                    long copiedBytes = streamCopyAndSync(sourceUri, vaultFile);
                    if (!verifyCopiedIntegrity(vaultFile, copiedBytes, meta.sizeBytes)) {
                        deleteQuietly(vaultFile);
                        failed++;
                        continue;
                    }

                    ProbeResult probe = extractThumbAndDuration(vaultFile, thumbFile, meta.mimeType);
                    long rowId = dbHelper.insertVideo(
                            uuid,
                            displayTitle,
                            vaultFile.getAbsolutePath(),
                            thumbFile.exists() ? thumbFile.getAbsolutePath() : "",
                            copiedBytes,
                            probe.durationMs,
                            probe.mimeType,
                            System.currentTimeMillis()
                    );
                    if (rowId <= 0L) {
                        deleteQuietly(vaultFile);
                        deleteQuietly(thumbFile);
                        failed++;
                        continue;
                    }

                    imported++;
                    handleSourceRemovalQueue(sourceUri, pendingSystemDeletes);
                } catch (IOException | RuntimeException e) {
                    deleteQuietly(vaultFile);
                    deleteQuietly(thumbFile);
                    failed++;
                }
            }

            ImportResult result = new ImportResult(imported, failed, pendingSystemDeletes);
            mainHandler.post(() -> listener.onComplete(result));
        });
    }

    public void restoreVideoToGallery(
            @NonNull VaultVideoItem item,
            boolean removeFromVault,
            @NonNull RestoreCallback callback
    ) {
        ioExecutor.execute(() -> {
            File vaultFile = new File(item.getVaultPath());
            if (!vaultFile.exists() || vaultFile.length() <= 0L) {
                mainHandler.post(() -> callback.onComplete(false, "Vault file missing on disk"));
                return;
            }

            String exportFileName = buildExportFileName(item.getDisplayTitle(), item.getOriginalMime());
            try {
                boolean exported;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    exported = restoreViaScopedMediaStore(vaultFile, exportFileName, item.getOriginalMime());
                } else {
                    exported = restoreViaLegacyPublicMovies(vaultFile, exportFileName, item.getOriginalMime());
                }

                if (!exported) {
                    mainHandler.post(() -> callback.onComplete(false, "Failed to write restored video"));
                    return;
                }

                if (removeFromVault) {
                    deleteQuietly(vaultFile);
                    deleteQuietly(new File(item.getThumbPath()));
                    dbHelper.deleteVideoRow(item.getId());
                }
                mainHandler.post(() -> callback.onComplete(true, null));
            } catch (IOException | RuntimeException e) {
                mainHandler.post(() -> callback.onComplete(false, e.getMessage()));
            }
        });
    }

    private boolean restoreViaScopedMediaStore(
            @NonNull File sourceFile,
            @NonNull String displayName,
            @NonNull String mimeType
    ) throws IOException {
        ContentValues values = new ContentValues();
        values.put(MediaStore.Video.Media.DISPLAY_NAME, displayName);
        values.put(MediaStore.Video.Media.MIME_TYPE, mimeType);
        values.put(MediaStore.Video.Media.RELATIVE_PATH,
                Environment.DIRECTORY_MOVIES + "/ZenithRestored");
        values.put(MediaStore.Video.Media.IS_PENDING, 1);

        Uri destUri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
        if (destUri == null) {
            return false;
        }

        long expectedLen = sourceFile.length();
        long written = 0L;
        try (InputStream in = new FileInputStream(sourceFile);
             OutputStream out = contentResolver.openOutputStream(destUri)) {
            if (out == null) {
                contentResolver.delete(destUri, null, null);
                return false;
            }
            byte[] buf = new byte[COPY_BUFFER_BYTES];
            int read;
            while ((read = in.read(buf)) != -1) {
                out.write(buf, 0, read);
                written += read;
            }
            out.flush();
        } catch (IOException e) {
            contentResolver.delete(destUri, null, null);
            throw e;
        }

        if (written != expectedLen) {
            contentResolver.delete(destUri, null, null);
            return false;
        }

        ContentValues publish = new ContentValues();
        publish.put(MediaStore.Video.Media.IS_PENDING, 0);
        contentResolver.update(destUri, publish, null, null);
        return true;
    }

    @SuppressWarnings("deprecation")
    private boolean restoreViaLegacyPublicMovies(
            @NonNull File sourceFile,
            @NonNull String displayName,
            @NonNull String mimeType
    ) throws IOException {
        File moviesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES);
        File targetDir = new File(moviesDir, "ZenithRestored");
        if (!targetDir.exists() && !targetDir.mkdirs()) {
            return false;
        }
        File targetFile = new File(targetDir, displayName);
        if (targetFile.exists()) {
            targetFile = new File(targetDir, System.currentTimeMillis() + "_" + displayName);
        }

        long written = 0L;
        try (InputStream in = new FileInputStream(sourceFile);
             FileOutputStream out = new FileOutputStream(targetFile)) {
            byte[] buf = new byte[COPY_BUFFER_BYTES];
            int read;
            while ((read = in.read(buf)) != -1) {
                out.write(buf, 0, read);
                written += read;
            }
            out.flush();
            out.getFD().sync();
        }

        if (written != sourceFile.length()) {
            deleteQuietly(targetFile);
            return false;
        }

        MediaScannerConnection.scanFile(
                appContext,
                new String[]{targetFile.getAbsolutePath()},
                new String[]{mimeType},
                null
        );
        return true;
    }

    private long streamCopyAndSync(@NonNull Uri sourceUri, @NonNull File destFile) throws IOException {
        long totalCopied = 0L;
        try (InputStream in = contentResolver.openInputStream(sourceUri);
             FileOutputStream out = new FileOutputStream(destFile)) {
            if (in == null) {
                throw new IOException("Unable to open source video stream");
            }
            byte[] buffer = new byte[COPY_BUFFER_BYTES];
            int bytesRead;
            while ((bytesRead = in.read(buffer)) != -1) {
                out.write(buffer, 0, bytesRead);
                totalCopied += bytesRead;
            }
            out.flush();
            out.getFD().sync();
        }
        return totalCopied;
    }

    private static boolean verifyCopiedIntegrity(
            @NonNull File vaultFile,
            long copiedBytes,
            long expectedSourceBytes
    ) {
        if (!vaultFile.exists() || copiedBytes <= 0L || vaultFile.length() != copiedBytes) {
            return false;
        }
        return expectedSourceBytes <= 0L || vaultFile.length() == expectedSourceBytes;
    }

    @NonNull
    private ProbeResult extractThumbAndDuration(
            @NonNull File vaultFile,
            @NonNull File thumbFile,
            @NonNull String fallbackMime
    ) {
        long durationMs = 0L;
        String mime = fallbackMime;
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(vaultFile.getAbsolutePath());
            String durStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (!TextUtils.isEmpty(durStr)) {
                durationMs = Math.max(0L, Long.parseLong(durStr));
            }
            String probedMime = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE);
            if (!TextUtils.isEmpty(probedMime)) {
                mime = probedMime;
            }

            long frameTimeUs = durationMs > 2000L ? 1_000_000L : (durationMs * 500L);
            Bitmap frame = retriever.getFrameAtTime(frameTimeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if (frame == null) {
                frame = retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            }
            if (frame != null) {
                saveScaledJpeg(frame, thumbFile);
            }
        } catch (RuntimeException | IOException ignored) {
            // Thumbnail extraction failure should not block importing playable video.
        } finally {
            try {
                retriever.release();
            } catch (Exception ignored) {
            }
        }
        return new ProbeResult(durationMs, mime);
    }

    private static void saveScaledJpeg(@NonNull Bitmap source, @NonNull File outFile) throws IOException {
        Bitmap toSave = source;
        if (source.getWidth() > THUMB_MAX_WIDTH && source.getHeight() > 0) {
            int scaledHeight = Math.max(1, Math.round(
                    (source.getHeight() * (float) THUMB_MAX_WIDTH) / source.getWidth()));
            toSave = Bitmap.createScaledBitmap(source, THUMB_MAX_WIDTH, scaledHeight, true);
        }
        try (FileOutputStream out = new FileOutputStream(outFile)) {
            toSave.compress(Bitmap.CompressFormat.JPEG, THUMB_JPEG_QUALITY, out);
            out.flush();
        } finally {
            if (toSave != source) {
                toSave.recycle();
            }
            source.recycle();
        }
    }

    private void handleSourceRemovalQueue(
            @NonNull Uri sourceUri,
            @NonNull List<Uri> pendingSystemDeletes
    ) {
        Uri mediaStoreUri = resolveMediaStoreVideoUri(sourceUri);
        if (mediaStoreUri != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                pendingSystemDeletes.add(mediaStoreUri);
            } else {
                try {
                    contentResolver.delete(mediaStoreUri, null, null);
                } catch (SecurityException | IllegalArgumentException ignored) {
                }
            }
            return;
        }

        if (DocumentsContract.isDocumentUri(appContext, sourceUri)) {
            try {
                DocumentsContract.deleteDocument(contentResolver, sourceUri);
            } catch (Exception ignored) {
            }
        }
    }

    @Nullable
    private Uri resolveMediaStoreVideoUri(@NonNull Uri uri) {
        if ("media".equals(uri.getAuthority())) {
            try {
                long id = ContentUris.parseId(uri);
                if (id > 0L) {
                    return ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id);
                }
            } catch (NumberFormatException ignored) {
            }
        }

        if (DocumentsContract.isDocumentUri(appContext, uri)
                && "com.android.providers.media.documents".equals(uri.getAuthority())) {
            String docId = DocumentsContract.getDocumentId(uri);
            if (!TextUtils.isEmpty(docId)) {
                String[] parts = docId.split(":");
                if (parts.length == 2 && "video".equals(parts[0])) {
                    try {
                        long id = Long.parseLong(parts[1]);
                        return ContentUris.withAppendedId(
                                MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id);
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        }
        return null;
    }

    @NonNull
    private SourceMeta readSourceMetadata(@NonNull Uri uri) {
        String name = "Vault Video";
        long size = -1L;
        String mime = contentResolver.getType(uri);
        if (TextUtils.isEmpty(mime)) {
            mime = "video/mp4";
        }

        try (Cursor cursor = contentResolver.query(
                uri,
                new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE},
                null,
                null,
                null
        )) {
            if (cursor != null && cursor.moveToFirst()) {
                int nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE);
                if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                    String queriedName = cursor.getString(nameIdx);
                    if (!TextUtils.isEmpty(queriedName)) {
                        name = queriedName;
                    }
                }
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                    size = cursor.getLong(sizeIdx);
                }
            }
        } catch (RuntimeException ignored) {
        }
        return new SourceMeta(name, size, mime);
    }

    @NonNull
    private static String stripExtension(@NonNull String name) {
        int lastDot = name.lastIndexOf('.');
        if (lastDot > 0) {
            return name.substring(0, lastDot);
        }
        return name;
    }

    @NonNull
    private static String buildExportFileName(@NonNull String title, @NonNull String mimeType) {
        String sanitized = title.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        if (TextUtils.isEmpty(sanitized)) {
            sanitized = "Zenith_Video";
        }
        String ext;
        switch (mimeType.toLowerCase(Locale.US)) {
            case "video/x-matroska":
            case "video/matroska":
                ext = ".mkv";
                break;
            case "video/webm":
                ext = ".webm";
                break;
            case "video/quicktime":
                ext = ".mov";
                break;
            case "video/3gpp":
                ext = ".3gp";
                break;
            default:
                ext = ".mp4";
                break;
        }
        if (sanitized.toLowerCase(Locale.US).endsWith(ext)) {
            return sanitized;
        }
        return sanitized + ext;
    }

    private static void deleteQuietly(@Nullable File file) {
        if (file != null && file.exists()) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }

    public void shutdown() {
        mainHandler.removeCallbacksAndMessages(null);
        ioExecutor.shutdownNow();
    }

    private static final class SourceMeta {
        final String displayName;
        final long sizeBytes;
        final String mimeType;

        SourceMeta(@NonNull String displayName, long sizeBytes, @NonNull String mimeType) {
            this.displayName = displayName;
            this.sizeBytes = sizeBytes;
            this.mimeType = mimeType;
        }
    }

    private static final class ProbeResult {
        final long durationMs;
        final String mimeType;

        ProbeResult(long durationMs, @NonNull String mimeType) {
            this.durationMs = durationMs;
            this.mimeType = mimeType;
        }
    }
}
