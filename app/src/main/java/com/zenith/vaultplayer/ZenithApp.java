package com.zenith.vaultplayer;

import android.app.Application;

import com.zenith.vaultplayer.auth.VaultSessionManager;

/**
 * Application entry point initializing global vault session lock tracking.
 */
public class ZenithApp extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        VaultSessionManager.init(this);
    }
}
