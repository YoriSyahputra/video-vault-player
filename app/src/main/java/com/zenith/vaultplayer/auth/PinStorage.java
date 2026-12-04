package com.zenith.vaultplayer.auth;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.zenith.vaultplayer.vault.VaultDatabaseHelper;

/**
 * Private SharedPreferences persistence for the Argon2id PIN PHC string,
 * brute-force cooldown state, and user vault sort preference.
 */
public final class PinStorage {

    private static final String PREFS_NAME = "zenith_vault_prefs";
    private static final String KEY_PIN_HASH = "pin_phc_hash";
    private static final String KEY_FAILED_ATTEMPTS = "failed_attempts";
    private static final String KEY_LOCKOUT_UNTIL_MS = "lockout_until_ms";
    private static final String KEY_SORT_ORDER = "vault_sort_order";

    private static final int MAX_ATTEMPTS_BEFORE_COOLDOWN = 5;
    private static final long COOLDOWN_DURATION_MS = 5_000L;

    private PinStorage() {
    }

    private static SharedPreferences prefs(@NonNull Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static boolean hasPin(@NonNull Context context) {
        return !TextUtils.isEmpty(getPinHash(context));
    }

    @Nullable
    public static String getPinHash(@NonNull Context context) {
        return prefs(context).getString(KEY_PIN_HASH, null);
    }

    public static void savePinHash(@NonNull Context context, @NonNull String phcHash) {
        prefs(context).edit()
                .putString(KEY_PIN_HASH, phcHash)
                .putInt(KEY_FAILED_ATTEMPTS, 0)
                .putLong(KEY_LOCKOUT_UNTIL_MS, 0L)
                .apply();
    }

    public static void recordFailedAttempt(@NonNull Context context) {
        SharedPreferences sp = prefs(context);
        int failures = sp.getInt(KEY_FAILED_ATTEMPTS, 0) + 1;
        SharedPreferences.Editor editor = sp.edit().putInt(KEY_FAILED_ATTEMPTS, failures);
        if (failures >= MAX_ATTEMPTS_BEFORE_COOLDOWN) {
            editor.putLong(KEY_LOCKOUT_UNTIL_MS, System.currentTimeMillis() + COOLDOWN_DURATION_MS);
            editor.putInt(KEY_FAILED_ATTEMPTS, 0);
        }
        editor.apply();
    }

    public static void resetFailures(@NonNull Context context) {
        prefs(context).edit()
                .putInt(KEY_FAILED_ATTEMPTS, 0)
                .putLong(KEY_LOCKOUT_UNTIL_MS, 0L)
                .apply();
    }

    public static int getRemainingCooldownSeconds(@NonNull Context context) {
        long untilMs = prefs(context).getLong(KEY_LOCKOUT_UNTIL_MS, 0L);
        long nowMs = System.currentTimeMillis();
        if (untilMs <= nowMs) {
            return 0;
        }
        long clampedRemaining = Math.min(COOLDOWN_DURATION_MS, untilMs - nowMs);
        return (int) Math.ceil(clampedRemaining / 1000.0);
    }

    @NonNull
    public static VaultDatabaseHelper.SortOrder getSortOrder(@NonNull Context context) {
        return VaultDatabaseHelper.SortOrder.fromName(
                prefs(context).getString(KEY_SORT_ORDER, null));
    }

    public static void saveSortOrder(
            @NonNull Context context,
            @NonNull VaultDatabaseHelper.SortOrder order
    ) {
        prefs(context).edit().putString(KEY_SORT_ORDER, order.name()).apply();
    }
}
