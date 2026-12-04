package com.zenith.vaultplayer.security;

import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.os.Build;
import android.view.View;
import android.widget.FrameLayout;

import androidx.annotation.LayoutRes;
import androidx.appcompat.app.AppCompatActivity;

import com.zenith.vaultplayer.R;
import com.zenith.vaultplayer.auth.VaultSessionManager;

/**
 * Base activity enforcing system navigation / Recent Apps privacy blur across
 * vault and playback screens using Android 12+ {@link RenderEffect} plus a dark frost shield.
 */
public abstract class BaseSecureActivity extends AppCompatActivity {

    private static final float PRIVACY_BLUR_RADIUS_PX = 45f;
    private static final int SCRIM_FROST_TRANSLUCENT = 0xCC05050C;
    private static final int SCRIM_OPAQUE_LEGACY = 0xFF05050A;

    private FrameLayout secureContentContainer;
    private View privacyShieldOverlay;
    private boolean suppressWindowFocusBlur = false;

    @Override
    public void setContentView(@LayoutRes int layoutResID) {
        super.setContentView(R.layout.layout_base_secure);
        secureContentContainer = findViewById(R.id.secureContentContainer);
        privacyShieldOverlay = findViewById(R.id.privacyShieldOverlay);
        getLayoutInflater().inflate(layoutResID, secureContentContainer, true);
    }

    protected void setSuppressWindowFocusBlur(boolean suppress) {
        this.suppressWindowFocusBlur = suppress;
    }

    /**
     * Hook invoked immediately when privacy blur engages (used by playback screens to auto-pause).
     */
    protected void onPrivacyShieldActivated() {
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus) {
            if (!suppressWindowFocusBlur) {
                activatePrivacyShield();
            }
        } else if (VaultSessionManager.getInstance().isUnlocked()) {
            clearPrivacyShield();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        activatePrivacyShield();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (hasWindowFocus() && VaultSessionManager.getInstance().isUnlocked()) {
            clearPrivacyShield();
        }
    }

    protected final void activatePrivacyShield() {
        onPrivacyShieldActivated();
        if (secureContentContainer == null || privacyShieldOverlay == null) {
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            secureContentContainer.setRenderEffect(
                    RenderEffect.createBlurEffect(
                            PRIVACY_BLUR_RADIUS_PX,
                            PRIVACY_BLUR_RADIUS_PX,
                            Shader.TileMode.CLAMP
                    ));
            privacyShieldOverlay.setBackgroundColor(SCRIM_FROST_TRANSLUCENT);
        } else {
            privacyShieldOverlay.setBackgroundColor(SCRIM_OPAQUE_LEGACY);
        }
        privacyShieldOverlay.animate().cancel();
        privacyShieldOverlay.setAlpha(1f);
        privacyShieldOverlay.setVisibility(View.VISIBLE);
    }

    protected final void clearPrivacyShield() {
        if (secureContentContainer == null || privacyShieldOverlay == null) {
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            secureContentContainer.setRenderEffect(null);
        }
        privacyShieldOverlay.animate().cancel();
        privacyShieldOverlay.setVisibility(View.GONE);
    }
}
