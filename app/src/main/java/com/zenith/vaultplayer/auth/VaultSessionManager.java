package com.zenith.vaultplayer.auth;

import android.app.Activity;
import android.app.Application;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Tracks foreground/background transitions across all activities and enforces
 * immediate vault re-locking on cold launch and after backgrounding.
 */
public final class VaultSessionManager implements Application.ActivityLifecycleCallbacks {

    private static VaultSessionManager instance;

    private volatile boolean unlocked = false;
    private volatile boolean suppressNextBackgroundLock = false;
    private int startedActivityCount = 0;
    private boolean changingConfigurations = false;

    private VaultSessionManager() {
    }

    public static synchronized void init(@NonNull Application app) {
        if (instance == null) {
            instance = new VaultSessionManager();
            app.registerActivityLifecycleCallbacks(instance);
        }
    }

    @NonNull
    public static synchronized VaultSessionManager getInstance() {
        if (instance == null) {
            instance = new VaultSessionManager();
        }
        return instance;
    }

    public boolean isUnlocked() {
        return unlocked;
    }

    public void markUnlocked() {
        unlocked = true;
        suppressNextBackgroundLock = false;
    }

    /**
     * Prevents the next {@code onActivityStopped} background transition from locking
     * the vault (used right before invoking system runtime permission prompts).
     */
    public void suppressNextBackgroundLock() {
        suppressNextBackgroundLock = true;
    }

    public void lockNow(@NonNull Activity current) {
        unlocked = false;
        suppressNextBackgroundLock = false;
        launchLockScreen(current);
    }

    /**
     * Checks session lock state and immediately redirects to {@link VaultLockActivity}
     * if locked. Returns {@code true} when redirection occurred.
     */
    public boolean enforceLockIfNeeded(@NonNull Activity current) {
        if (unlocked || current instanceof VaultLockActivity) {
            return false;
        }
        launchLockScreen(current);
        return true;
    }

    @SuppressWarnings("deprecation")
    private void launchLockScreen(@NonNull Activity current) {
        Intent intent = new Intent(current, VaultLockActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        current.startActivity(intent);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            current.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_OPEN, 0, 0);
        } else {
            current.overridePendingTransition(0, 0);
        }
    }

    @Override
    public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle savedInstanceState) {
    }

    @Override
    public void onActivityStarted(@NonNull Activity activity) {
        startedActivityCount++;
        changingConfigurations = false;
    }

    @Override
    public void onActivityResumed(@NonNull Activity activity) {
        if (!(activity instanceof VaultLockActivity)) {
            suppressNextBackgroundLock = false;
        }
    }

    @Override
    public void onActivityPaused(@NonNull Activity activity) {
    }

    @Override
    public void onActivityStopped(@NonNull Activity activity) {
        changingConfigurations = activity.isChangingConfigurations();
        startedActivityCount = Math.max(0, startedActivityCount - 1);
        if (startedActivityCount == 0 && !changingConfigurations) {
            if (suppressNextBackgroundLock) {
                suppressNextBackgroundLock = false;
            } else {
                unlocked = false;
            }
        }
    }

    @Override
    public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle outState) {
    }

    @Override
    public void onActivityDestroyed(@NonNull Activity activity) {
    }
}
