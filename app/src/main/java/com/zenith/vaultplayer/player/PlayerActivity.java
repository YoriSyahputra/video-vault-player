package com.zenith.vaultplayer.player;

import android.content.Context;
import android.content.pm.ActivityInfo;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.SeekParameters;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.PlayerView;

import com.zenith.vaultplayer.R;
import com.zenith.vaultplayer.auth.VaultSessionManager;
import com.zenith.vaultplayer.core.RustBridge;
import com.zenith.vaultplayer.security.BaseSecureActivity;

import java.util.Locale;

/**
 * Fullscreen Media3 video player featuring {@link SeekParameters#EXACT} scrubbing
 * powered by Rust JNI, precision horizontal gesture scrubbing, aspect ratio cycling,
 * and orientation lock.
 */
@OptIn(markerClass = UnstableApi.class)
public class PlayerActivity extends BaseSecureActivity {

    public static final String EXTRA_VIDEO_URI = "extra_video_uri";
    public static final String EXTRA_VIDEO_TITLE = "extra_video_title";
    public static final String EXTRA_VIDEO_DURATION_MS = "extra_video_duration_ms";

    private static final int SEEKBAR_MAX = 1000;
    private static final long CONTROLS_AUTO_HIDE_MS = 3500L;
    private static final long SCRUB_SEEK_THROTTLE_MS = 45L;
    private static final long DOUBLE_TAP_JUMP_MS = 10_000L;
    private static final int TARGET_BUFFER_BYTES = 12 * 1024 * 1024;

    private static final int[] RESIZE_MODES = {
            AspectRatioFrameLayout.RESIZE_MODE_FIT,
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM,
            AspectRatioFrameLayout.RESIZE_MODE_FILL
    };
    private static final String[] RESIZE_LABELS = {"FIT", "ZOOM", "FILL"};

    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private PlayerView playerView;
    private ExoPlayer player;
    private AudioManager audioManager;

    private View controlsContainer;
    private View centerHudContainer;
    private ImageView ivHudIcon;
    private TextView tvHudPrimary;
    private ProgressBar hudProgressBar;
    private View leftRippleOverlay;
    private View rightRippleOverlay;

    private TextView tvVideoTitle;
    private TextView tvAspectLabel;
    private TextView tvCurrentTime;
    private TextView tvTotalTime;
    private SeekBar playerSeekBar;
    private ImageButton btnPlayPause;
    private ImageButton btnRotationLock;
    private ImageButton btnMuteToggle;

    private Uri videoUri;
    private long fallbackDurationMs = 0L;
    private long resumePositionMs = 0L;
    private boolean shouldAutoPlay = true;
    private boolean controlsVisible = true;
    private boolean rotationLocked = false;
    private int resizeModeIndex = 0;
    private boolean muted = false;
    private float lastPlayerVolume = 1.0f;

    // Horizontal gesture scrub state
    private boolean horizontalScrubbing = false;
    private long scrubStartMs = 0L;
    private long scrubDurationMs = 0L;
    private long lastScrubTargetMs = 0L;
    private long lastSeekDispatchMs = 0L;
    private boolean wasPlayingBeforeScrub = false;

    // SeekBar drag state
    private boolean seekingFromBar = false;
    private long seekBarStartMs = 0L;
    private boolean wasPlayingBeforeSeekBar = false;

    // Brightness / Volume gesture accumulators
    private float brightnessLevel = 0.5f;
    private float volumeAccumulator = 0f;
    private int maxMusicVolume = 15;

    private final Runnable hideControlsTask = () -> setControlsVisible(false);
    private final Runnable hideHudTask = () -> {
        if (centerHudContainer != null) {
            centerHudContainer.setVisibility(View.GONE);
        }
    };
    private final Runnable hideLeftRippleTask = () -> {
        if (leftRippleOverlay != null) {
            leftRippleOverlay.setVisibility(View.GONE);
        }
    };
    private final Runnable hideRightRippleTask = () -> {
        if (rightRippleOverlay != null) {
            rightRippleOverlay.setVisibility(View.GONE);
        }
    };

    private final Runnable progressTickTask = new Runnable() {
        @Override
        public void run() {
            updatePlaybackProgress();
            if (player != null && player.isPlaying()) {
                mainHandler.postDelayed(this, 250L);
            }
        }
    };

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        configureImmersiveWindow();
        setContentView(R.layout.activity_player);

        String uriString = getIntent().getStringExtra(EXTRA_VIDEO_URI);
        if (TextUtils.isEmpty(uriString)) {
            finish();
            return;
        }
        videoUri = Uri.parse(uriString);
        fallbackDurationMs = Math.max(0L, getIntent().getLongExtra(EXTRA_VIDEO_DURATION_MS, 0L));

        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (audioManager != null) {
            maxMusicVolume = Math.max(1, audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
            volumeAccumulator = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
        }

        bindViews();
        initializeBrightnessSeed();
        initializePlayer();
    }

    @Override
    protected void onResume() {
        super.onResume();
        hideSystemBars();
        if (VaultSessionManager.getInstance().enforceLockIfNeeded(this)) {
            if (player != null) {
                player.pause();
            }
            return;
        }
        if (player == null && videoUri != null) {
            initializePlayer();
        }
        updatePlayPauseIcon();
        scheduleControlsAutoHide();
    }

    @Override
    protected void onPrivacyShieldActivated() {
        if (player != null && player.isPlaying()) {
            player.pause();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        mainHandler.removeCallbacks(progressTickTask);
        if (player != null) {
            resumePositionMs = Math.max(0L, player.getCurrentPosition());
            shouldAutoPlay = player.getPlayWhenReady();
            player.pause();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mainHandler.removeCallbacksAndMessages(null);
        if (player != null) {
            player.release();
            player = null;
        }
    }

    private void configureImmersiveWindow() {
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(lp);
        }
        hideSystemBars();
    }

    private void hideSystemBars() {
        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        if (controller != null) {
            controller.setSystemBarsBehavior(
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            controller.hide(WindowInsetsCompat.Type.systemBars());
        }
    }

    private void bindViews() {
        playerView = findViewById(R.id.playerView);
        controlsContainer = findViewById(R.id.controlsContainer);
        centerHudContainer = findViewById(R.id.centerHudContainer);
        ivHudIcon = findViewById(R.id.ivHudIcon);
        tvHudPrimary = findViewById(R.id.tvHudPrimary);
        hudProgressBar = findViewById(R.id.hudProgressBar);
        leftRippleOverlay = findViewById(R.id.leftRippleOverlay);
        rightRippleOverlay = findViewById(R.id.rightRippleOverlay);

        tvVideoTitle = findViewById(R.id.tvVideoTitle);
        tvAspectLabel = findViewById(R.id.tvAspectLabel);
        tvCurrentTime = findViewById(R.id.tvCurrentTime);
        tvTotalTime = findViewById(R.id.tvTotalTime);
        playerSeekBar = findViewById(R.id.playerSeekBar);
        btnPlayPause = findViewById(R.id.btnPlayPause);
        btnRotationLock = findViewById(R.id.btnRotationLock);
        btnMuteToggle = findViewById(R.id.btnMuteToggle);

        String title = getIntent().getStringExtra(EXTRA_VIDEO_TITLE);
        tvVideoTitle.setText(!TextUtils.isEmpty(title) ? title : getString(R.string.app_name));

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        findViewById(R.id.btnAspectRatio).setOnClickListener(v -> cycleAspectRatio());
        btnRotationLock.setOnClickListener(v -> toggleRotationLock());
        btnPlayPause.setOnClickListener(v -> togglePlayPause());
        btnMuteToggle.setOnClickListener(v -> toggleMute());
        findViewById(R.id.btnReplay10).setOnClickListener(v -> jumpRelative(-DOUBLE_TAP_JUMP_MS, true));
        findViewById(R.id.btnForward10).setOnClickListener(v -> jumpRelative(DOUBLE_TAP_JUMP_MS, true));

        playerSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onStartTrackingTouch(@NonNull SeekBar seekBar) {
                if (player == null) {
                    return;
                }
                seekingFromBar = true;
                mainHandler.removeCallbacks(hideControlsTask);
                seekBarStartMs = Math.max(0L, player.getCurrentPosition());
                wasPlayingBeforeSeekBar = player.isPlaying();
                player.pause();
            }

            @Override
            public void onProgressChanged(@NonNull SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser || player == null) {
                    return;
                }
                long durationMs = getEffectiveDurationMs();
                long targetMs = (durationMs * progress) / SEEKBAR_MAX;
                tvCurrentTime.setText(formatClock(targetMs, durationMs >= 3_600_000L));
                showScrubHud(RustBridge.formatScrubHud(seekBarStartMs, targetMs, durationMs), false);
                dispatchThrottledExactSeek(targetMs);
            }

            @Override
            public void onStopTrackingTouch(@NonNull SeekBar seekBar) {
                seekingFromBar = false;
                if (player != null) {
                    long durationMs = getEffectiveDurationMs();
                    long targetMs = (durationMs * seekBar.getProgress()) / SEEKBAR_MAX;
                    player.seekTo(targetMs);
                    if (wasPlayingBeforeSeekBar) {
                        player.play();
                    }
                }
                scheduleHudHide(550L);
                scheduleControlsAutoHide();
            }
        });

        PlayerGestureOverlayView gestureOverlay = findViewById(R.id.gestureOverlay);
        gestureOverlay.setGestureListener(new PlayerGestureHandler());
    }

    private void initializeBrightnessSeed() {
        float current = getWindow().getAttributes().screenBrightness;
        if (current >= 0f) {
            brightnessLevel = Math.max(0.01f, Math.min(1.0f, current));
            return;
        }
        try {
            int sys = Settings.System.getInt(
                    getContentResolver(), Settings.System.SCREEN_BRIGHTNESS);
            brightnessLevel = Math.max(0.05f, Math.min(1.0f, sys / 255f));
        } catch (Settings.SettingNotFoundException ignored) {
            brightnessLevel = 0.5f;
        }
    }

    private void initializePlayer() {
        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(10_000, 25_000, 1_000, 2_000)
                .setTargetBufferBytes(TARGET_BUFFER_BYTES)
                .setPrioritizeTimeOverSizeThresholds(false)
                .build();

        DefaultDataSource.Factory dataSourceFactory = new DefaultDataSource.Factory(this);
        player = new ExoPlayer.Builder(this)
                .setMediaSourceFactory(new DefaultMediaSourceFactory(dataSourceFactory))
                .setLoadControl(loadControl)
                .build();
        player.setSeekParameters(SeekParameters.EXACT);
        playerView.setPlayer(player);

        player.addListener(new Player.Listener() {
            @Override
            public void onIsPlayingChanged(boolean isPlaying) {
                updatePlayPauseIcon();
                mainHandler.removeCallbacks(progressTickTask);
                if (isPlaying) {
                    mainHandler.post(progressTickTask);
                    scheduleControlsAutoHide();
                } else {
                    mainHandler.removeCallbacks(hideControlsTask);
                }
            }

            @Override
            public void onPlaybackStateChanged(int playbackState) {
                updatePlaybackProgress();
            }
        });

        player.setMediaItem(MediaItem.fromUri(videoUri));
        if (muted) {
            player.setVolume(0f);
        }
        if (resumePositionMs > 0L) {
            player.seekTo(resumePositionMs);
        }
        player.prepare();
        if (shouldAutoPlay && VaultSessionManager.getInstance().isUnlocked()) {
            player.play();
        }
    }

    private long getEffectiveDurationMs() {
        if (player != null) {
            long dur = player.getDuration();
            if (dur != C.TIME_UNSET && dur > 0L) {
                return dur;
            }
        }
        return fallbackDurationMs;
    }

    private void updatePlaybackProgress() {
        if (player == null || horizontalScrubbing || seekingFromBar) {
            return;
        }
        long durationMs = getEffectiveDurationMs();
        long posMs = Math.max(0L, player.getCurrentPosition());
        boolean useHours = durationMs >= 3_600_000L;

        tvCurrentTime.setText(formatClock(posMs, useHours));
        tvTotalTime.setText(formatClock(durationMs, useHours));

        if (durationMs > 0L) {
            int progress = (int) Math.min(SEEKBAR_MAX, Math.max(0L, (posMs * SEEKBAR_MAX) / durationMs));
            playerSeekBar.setProgress(progress);
        } else {
            playerSeekBar.setProgress(0);
        }
    }

    private void updatePlayPauseIcon() {
        if (btnPlayPause == null) {
            return;
        }
        boolean playing = player != null && player.isPlaying();
        btnPlayPause.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
    }

    private void togglePlayPause() {
        if (player == null) {
            return;
        }
        if (player.isPlaying()) {
            player.pause();
        } else {
            if (player.getPlaybackState() == Player.STATE_ENDED) {
                player.seekTo(0L);
            }
            player.play();
        }
        updatePlayPauseIcon();
        scheduleControlsAutoHide();
    }

    private void jumpRelative(long deltaMs, boolean showBadge) {
        if (player == null) {
            return;
        }
        long durationMs = getEffectiveDurationMs();
        long currentMs = Math.max(0L, player.getCurrentPosition());
        long targetMs = Math.max(0L, durationMs > 0L
                ? Math.min(durationMs, currentMs + deltaMs)
                : currentMs + deltaMs);
        player.seekTo(targetMs);
        updatePlaybackProgress();

        if (showBadge) {
            if (deltaMs < 0L) {
                showSideRipple(leftRippleOverlay, hideLeftRippleTask);
            } else {
                showSideRipple(rightRippleOverlay, hideRightRippleTask);
            }
        }
        scheduleControlsAutoHide();
    }

    private void showSideRipple(@NonNull View overlay, @NonNull Runnable hideTask) {
        mainHandler.removeCallbacks(hideTask);
        overlay.setVisibility(View.VISIBLE);
        mainHandler.postDelayed(hideTask, 450L);
    }

    private void cycleAspectRatio() {
        resizeModeIndex = (resizeModeIndex + 1) % RESIZE_MODES.length;
        playerView.setResizeMode(RESIZE_MODES[resizeModeIndex]);
        String label = RESIZE_LABELS[resizeModeIndex];
        tvAspectLabel.setText(label);
        showIconHud(R.drawable.ic_aspect_ratio, "Aspect: " + label, -1);
        scheduleHudHide(900L);
        scheduleControlsAutoHide();
    }

    private void toggleRotationLock() {
        rotationLocked = !rotationLocked;
        if (rotationLocked) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LOCKED);
            btnRotationLock.setImageResource(R.drawable.ic_screen_lock_rotation);
            showIconHud(R.drawable.ic_screen_lock_rotation, "Rotation Locked", -1);
        } else {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
            btnRotationLock.setImageResource(R.drawable.ic_screen_rotation);
            showIconHud(R.drawable.ic_screen_rotation, "Auto-Rotation", -1);
        }
        scheduleHudHide(900L);
        scheduleControlsAutoHide();
    }

    private void toggleMute() {
        if (!muted) {
            if (player != null) {
                float current = player.getVolume();
                lastPlayerVolume = current > 0f ? current : 1.0f;
                player.setVolume(0f);
            }
            muted = true;
            updateMuteIcon();
            showIconHud(R.drawable.ic_volume_off, "Muted", 0);
        } else {
            clearMuteState();
            showIconHud(R.drawable.ic_volume, "Unmuted", -1);
        }
        scheduleHudHide(800L);
        scheduleControlsAutoHide();
    }

    private void clearMuteState() {
        muted = false;
        if (player != null) {
            player.setVolume(lastPlayerVolume > 0f ? lastPlayerVolume : 1.0f);
        }
        updateMuteIcon();
    }

    private void updateMuteIcon() {
        if (btnMuteToggle != null) {
            btnMuteToggle.setImageResource(muted ? R.drawable.ic_volume_off : R.drawable.ic_volume);
        }
    }

    private void setControlsVisible(boolean visible) {
        controlsVisible = visible;
        controlsContainer.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (visible) {
            scheduleControlsAutoHide();
        } else {
            mainHandler.removeCallbacks(hideControlsTask);
            hideSystemBars();
        }
    }

    private void scheduleControlsAutoHide() {
        mainHandler.removeCallbacks(hideControlsTask);
        if (controlsVisible && player != null && player.isPlaying()
                && !horizontalScrubbing && !seekingFromBar) {
            mainHandler.postDelayed(hideControlsTask, CONTROLS_AUTO_HIDE_MS);
        }
    }

    private void dispatchThrottledExactSeek(long targetMs) {
        if (player == null) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastSeekDispatchMs >= SCRUB_SEEK_THROTTLE_MS) {
            lastSeekDispatchMs = now;
            player.seekTo(targetMs);
        }
    }

    private void showScrubHud(@NonNull String hudText, boolean autoHide) {
        mainHandler.removeCallbacks(hideHudTask);
        ivHudIcon.setVisibility(View.GONE);
        hudProgressBar.setVisibility(View.GONE);
        tvHudPrimary.setText(hudText);
        centerHudContainer.setVisibility(View.VISIBLE);
        if (autoHide) {
            scheduleHudHide(550L);
        }
    }

    private void showIconHud(int iconRes, @NonNull String label, int percent) {
        mainHandler.removeCallbacks(hideHudTask);
        ivHudIcon.setImageResource(iconRes);
        ivHudIcon.setVisibility(View.VISIBLE);
        tvHudPrimary.setText(label);
        if (percent >= 0) {
            hudProgressBar.setProgress(Math.max(0, Math.min(100, percent)));
            hudProgressBar.setVisibility(View.VISIBLE);
        } else {
            hudProgressBar.setVisibility(View.GONE);
        }
        centerHudContainer.setVisibility(View.VISIBLE);
    }

    private void scheduleHudHide(long delayMs) {
        mainHandler.removeCallbacks(hideHudTask);
        mainHandler.postDelayed(hideHudTask, delayMs);
    }

    @NonNull
    private static String formatClock(long ms, boolean includeHours) {
        long totalSec = Math.max(0L, ms) / 1000L;
        long h = totalSec / 3600L;
        long m = (totalSec % 3600L) / 60L;
        long s = totalSec % 60L;
        if (includeHours || h > 0L) {
            return String.format(Locale.US, "%02d:%02d:%02d", h, m, s);
        }
        return String.format(Locale.US, "%02d:%02d", m, s);
    }

    private final class PlayerGestureHandler implements PlayerGestureOverlayView.GestureListener {

        @Override
        public void onSingleTap() {
            setControlsVisible(!controlsVisible);
        }

        @Override
        public void onDoubleTapLeft() {
            jumpRelative(-DOUBLE_TAP_JUMP_MS, true);
        }

        @Override
        public void onDoubleTapCenter() {
            togglePlayPause();
        }

        @Override
        public void onDoubleTapRight() {
            jumpRelative(DOUBLE_TAP_JUMP_MS, true);
        }

        @Override
        public void onHorizontalScrubStart() {
            if (player == null) {
                return;
            }
            horizontalScrubbing = true;
            scrubDurationMs = getEffectiveDurationMs();
            scrubStartMs = Math.max(0L, player.getCurrentPosition());
            lastScrubTargetMs = scrubStartMs;
            lastSeekDispatchMs = 0L;
            wasPlayingBeforeScrub = player.isPlaying();
            player.pause();
            mainHandler.removeCallbacks(hideControlsTask);
        }

        @Override
        public void onHorizontalScrubUpdate(float deltaXPx, float viewWidthPx) {
            if (!horizontalScrubbing || player == null) {
                return;
            }
            long targetMs = RustBridge.computeScrubTarget(
                    scrubStartMs, scrubDurationMs, deltaXPx, viewWidthPx, lastScrubTargetMs);
            lastScrubTargetMs = targetMs;

            String hud = RustBridge.formatScrubHud(scrubStartMs, targetMs, scrubDurationMs);
            showScrubHud(hud, false);

            tvCurrentTime.setText(formatClock(targetMs, scrubDurationMs >= 3_600_000L));
            if (scrubDurationMs > 0L) {
                playerSeekBar.setProgress((int) ((targetMs * SEEKBAR_MAX) / scrubDurationMs));
            }
            dispatchThrottledExactSeek(targetMs);
        }

        @Override
        public void onHorizontalScrubEnd(float deltaXPx, float viewWidthPx) {
            if (!horizontalScrubbing) {
                return;
            }
            horizontalScrubbing = false;
            if (player != null) {
                long finalTargetMs = RustBridge.computeScrubTarget(
                        scrubStartMs, scrubDurationMs, deltaXPx, viewWidthPx, -1L);
                player.seekTo(finalTargetMs);
                showScrubHud(
                        RustBridge.formatScrubHud(scrubStartMs, finalTargetMs, scrubDurationMs),
                        true
                );
                if (wasPlayingBeforeScrub) {
                    player.play();
                }
            }
            scheduleControlsAutoHide();
        }

        @Override
        public void onVerticalBrightnessStart() {
            initializeBrightnessSeed();
            int pct = Math.round(brightnessLevel * 100f);
            showIconHud(R.drawable.ic_brightness, "Brightness " + pct + "%", pct);
        }

        @Override
        public void onVerticalBrightnessDelta(float deltaNormalized) {
            brightnessLevel = Math.max(0.01f, Math.min(1.0f, brightnessLevel + deltaNormalized));
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.screenBrightness = brightnessLevel;
            getWindow().setAttributes(lp);

            int pct = Math.round(brightnessLevel * 100f);
            showIconHud(R.drawable.ic_brightness, "Brightness " + pct + "%", pct);
        }

        @Override
        public void onVerticalVolumeStart() {
            if (audioManager != null) {
                maxMusicVolume = Math.max(
                        1, audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
                volumeAccumulator = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
            }
            int pct = Math.round((volumeAccumulator / maxMusicVolume) * 100f);
            showIconHud(R.drawable.ic_volume, "Volume " + pct + "%", pct);
        }

        @Override
        public void onVerticalVolumeDelta(float deltaNormalized) {
            if (audioManager == null) {
                return;
            }
            if (muted && deltaNormalized > 0f) {
                clearMuteState();
            }
            volumeAccumulator = Math.max(
                    0f, Math.min(maxMusicVolume, volumeAccumulator + (deltaNormalized * maxMusicVolume)));
            int targetVol = Math.round(volumeAccumulator);
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0);

            int pct = Math.round((volumeAccumulator / maxMusicVolume) * 100f);
            showIconHud(muted ? R.drawable.ic_volume_off : R.drawable.ic_volume,
                    "Volume " + pct + "%", pct);
        }

        @Override
        public void onVerticalGestureEnd() {
            scheduleHudHide(550L);
        }
    }
}
