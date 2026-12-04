package com.zenith.vaultplayer.vault;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Local SQLite index for obfuscated private vault videos ({@code .zvlt}) and thumbnails.
 */
public final class VaultDatabaseHelper extends SQLiteOpenHelper {

    public enum SortOrder {
        DATE_DESC("created_at DESC", "Newest"),
        SIZE_ASC("size_bytes ASC, created_at DESC", "Smallest"),
        SIZE_DESC("size_bytes DESC, created_at DESC", "Largest"),
        NAME_ASC("display_title COLLATE NOCASE ASC, created_at DESC", "Name A-Z");

        private final String sqlOrderBy;
        private final String shortLabel;

        SortOrder(@NonNull String sqlOrderBy, @NonNull String shortLabel) {
            this.sqlOrderBy = sqlOrderBy;
            this.shortLabel = shortLabel;
        }

        @NonNull
        public String getSqlOrderBy() {
            return sqlOrderBy;
        }

        @NonNull
        public String getShortLabel() {
            return shortLabel;
        }

        @NonNull
        public static SortOrder fromName(@Nullable String name) {
            if (name != null) {
                for (SortOrder order : values()) {
                    if (order.name().equals(name)) {
                        return order;
                    }
                }
            }
            return DATE_DESC;
        }
    }

    private static final String DB_NAME = "zenith_vault.db";
    private static final int DB_VERSION = 1;

    private static final String TABLE_VIDEOS = "vault_videos";
    private static final String COL_ID = "id";
    private static final String COL_UUID = "uuid";
    private static final String COL_TITLE = "display_title";
    private static final String COL_VAULT_PATH = "vault_path";
    private static final String COL_THUMB_PATH = "thumb_path";
    private static final String COL_SIZE_BYTES = "size_bytes";
    private static final String COL_DURATION_MS = "duration_ms";
    private static final String COL_MIME = "original_mime";
    private static final String COL_CREATED_AT = "created_at";

    private static VaultDatabaseHelper instance;

    private VaultDatabaseHelper(@NonNull Context context) {
        super(context.getApplicationContext(), DB_NAME, null, DB_VERSION);
    }

    @NonNull
    public static synchronized VaultDatabaseHelper getInstance(@NonNull Context context) {
        if (instance == null) {
            instance = new VaultDatabaseHelper(context);
        }
        return instance;
    }

    @Override
    public void onCreate(@NonNull SQLiteDatabase db) {
        db.execSQL("CREATE TABLE " + TABLE_VIDEOS + " ("
                + COL_ID + " INTEGER PRIMARY KEY AUTOINCREMENT, "
                + COL_UUID + " TEXT NOT NULL UNIQUE, "
                + COL_TITLE + " TEXT NOT NULL, "
                + COL_VAULT_PATH + " TEXT NOT NULL, "
                + COL_THUMB_PATH + " TEXT NOT NULL, "
                + COL_SIZE_BYTES + " INTEGER NOT NULL, "
                + COL_DURATION_MS + " INTEGER NOT NULL, "
                + COL_MIME + " TEXT NOT NULL, "
                + COL_CREATED_AT + " INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX idx_vault_created_at ON " + TABLE_VIDEOS + "(" + COL_CREATED_AT + " DESC)");
        db.execSQL("CREATE INDEX idx_vault_size_bytes ON " + TABLE_VIDEOS + "(" + COL_SIZE_BYTES + ")");
        db.execSQL("CREATE INDEX idx_vault_title ON " + TABLE_VIDEOS + "(" + COL_TITLE + " COLLATE NOCASE)");
    }

    @Override
    public void onUpgrade(@NonNull SQLiteDatabase db, int oldVersion, int newVersion) {
        // Initial schema version 1
    }

    public long insertVideo(
            @NonNull String uuid,
            @NonNull String displayTitle,
            @NonNull String vaultPath,
            @NonNull String thumbPath,
            long sizeBytes,
            long durationMs,
            @NonNull String originalMime,
            long createdAt
    ) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues values = new ContentValues();
        values.put(COL_UUID, uuid);
        values.put(COL_TITLE, displayTitle);
        values.put(COL_VAULT_PATH, vaultPath);
        values.put(COL_THUMB_PATH, thumbPath);
        values.put(COL_SIZE_BYTES, sizeBytes);
        values.put(COL_DURATION_MS, durationMs);
        values.put(COL_MIME, originalMime);
        values.put(COL_CREATED_AT, createdAt);
        return db.insert(TABLE_VIDEOS, null, values);
    }

    @NonNull
    public List<VaultVideoItem> queryVideos(@Nullable String searchQuery, @NonNull SortOrder sortOrder) {
        List<VaultVideoItem> result = new ArrayList<>();
        SQLiteDatabase db = getReadableDatabase();

        String selection = null;
        String[] selectionArgs = null;
        if (!TextUtils.isEmpty(searchQuery) && !searchQuery.trim().isEmpty()) {
            String escaped = searchQuery.trim()
                    .replace("\\", "\\\\")
                    .replace("%", "\\%")
                    .replace("_", "\\_");
            selection = COL_TITLE + " LIKE ? ESCAPE '\\' COLLATE NOCASE";
            selectionArgs = new String[]{"%" + escaped + "%"};
        }

        String[] columns = {
                COL_ID, COL_UUID, COL_TITLE, COL_VAULT_PATH, COL_THUMB_PATH,
                COL_SIZE_BYTES, COL_DURATION_MS, COL_MIME, COL_CREATED_AT
        };

        try (Cursor cursor = db.query(
                TABLE_VIDEOS,
                columns,
                selection,
                selectionArgs,
                null,
                null,
                sortOrder.getSqlOrderBy()
        )) {
            int idCol = cursor.getColumnIndexOrThrow(COL_ID);
            int uuidCol = cursor.getColumnIndexOrThrow(COL_UUID);
            int titleCol = cursor.getColumnIndexOrThrow(COL_TITLE);
            int pathCol = cursor.getColumnIndexOrThrow(COL_VAULT_PATH);
            int thumbCol = cursor.getColumnIndexOrThrow(COL_THUMB_PATH);
            int sizeCol = cursor.getColumnIndexOrThrow(COL_SIZE_BYTES);
            int durCol = cursor.getColumnIndexOrThrow(COL_DURATION_MS);
            int mimeCol = cursor.getColumnIndexOrThrow(COL_MIME);
            int createdCol = cursor.getColumnIndexOrThrow(COL_CREATED_AT);

            while (cursor.moveToNext()) {
                result.add(new VaultVideoItem(
                        cursor.getLong(idCol),
                        cursor.getString(uuidCol),
                        cursor.getString(titleCol),
                        cursor.getString(pathCol),
                        cursor.getString(thumbCol),
                        cursor.getLong(sizeCol),
                        cursor.getLong(durCol),
                        cursor.getString(mimeCol),
                        cursor.getLong(createdCol)
                ));
            }
        }
        return result;
    }

    public int getTotalVaultCount() {
        return (int) DatabaseUtils.queryNumEntries(getReadableDatabase(), TABLE_VIDEOS);
    }

    public boolean updateDisplayTitle(long id, @NonNull String newTitle) {
        String trimmed = newTitle.trim();
        if (TextUtils.isEmpty(trimmed)) {
            return false;
        }
        ContentValues values = new ContentValues();
        values.put(COL_TITLE, trimmed);
        int rows = getWritableDatabase().update(
                TABLE_VIDEOS,
                values,
                COL_ID + " = ?",
                new String[]{String.valueOf(id)}
        );
        return rows > 0;
    }

    public boolean deleteVideoRow(long id) {
        int rows = getWritableDatabase().delete(
                TABLE_VIDEOS,
                COL_ID + " = ?",
                new String[]{String.valueOf(id)}
        );
        return rows > 0;
    }
}
