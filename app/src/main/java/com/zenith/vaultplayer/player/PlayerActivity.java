package com.zenith.vaultplayer.player;

import android.os.Bundle;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.zenith.vaultplayer.auth.VaultSessionManager;

/**
 * Placeholder video player host replaced by Media3 ExoPlayer with UC-style gestures in the player milestone.
 */
public class PlayerActivity extends AppCompatActivity {

    public static final String EXTRA_VIDEO_URI = "extra_video_uri";
    public static final String EXTRA_VIDEO_TITLE = "extra_video_title";
    public static final String EXTRA_VIDEO_DURATION_MS = "extra_video_duration_ms";

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
    }

    @Override
    protected void onResume() {
        super.onResume();
        VaultSessionManager.getInstance().enforceLockIfNeeded(this);
    }
}
