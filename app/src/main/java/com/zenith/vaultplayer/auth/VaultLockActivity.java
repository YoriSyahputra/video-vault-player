package com.zenith.vaultplayer.auth;

import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.text.TextUtils;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.biometric.BiometricManager;
import androidx.biometric.BiometricPrompt;
import androidx.core.content.ContextCompat;

import com.zenith.vaultplayer.R;
import com.zenith.vaultplayer.core.RustBridge;
import com.zenith.vaultplayer.gallery.GalleryActivity;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Biometric + Rust-verified 4–6 digit PIN gate presented on cold launch,
 * background return, and Change PIN verification flows.
 */
public class VaultLockActivity extends AppCompatActivity {

    public static final String EXTRA_CHANGE_PIN = "extra_change_pin";

    private static final int MIN_PIN_LENGTH = 4;
    private static final int MAX_PIN_LENGTH = 6;

    private static final int STAGE_VERIFY_CURRENT = 0;
    private static final int STAGE_ENTER_NEW = 1;
    private static final int STAGE_CONFIRM_NEW = 2;

    private final StringBuilder enteredPin = new StringBuilder(MAX_PIN_LENGTH);
    private final View[] pinDots = new View[MAX_PIN_LENGTH];
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService cryptoExecutor = Executors.newSingleThreadExecutor();

    private TextView tvLockTitle;
    private TextView tvLockSubtitle;
    private TextView tvBiometricLabel;
    private ImageButton keyConfirm;
    private LinearLayout btnBiometricUnlock;

    private BiometricPrompt biometricPrompt;
    private boolean canUseBiometric = false;
    private boolean canUseDeviceCredential = false;
    private boolean biometricAutoPrompted = false;
    private boolean setupConfirmStep = false;
    private boolean changePinMode = false;
    private int changePinStage = STAGE_VERIFY_CURRENT;
    private boolean busy = false;
    private String pendingSetupPin = null;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        setContentView(R.layout.activity_vault_lock);

        changePinMode = getIntent().getBooleanExtra(EXTRA_CHANGE_PIN, false) && PinStorage.hasPin(this);
        changePinStage = STAGE_VERIFY_CURRENT;

        bindViews();
        configureBackPress();
        configureBiometrics();
        refreshHeaderState();
    }

    @Override
    protected void onNewIntent(@NonNull Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        changePinMode = intent.getBooleanExtra(EXTRA_CHANGE_PIN, false) && PinStorage.hasPin(this);
        changePinStage = STAGE_VERIFY_CURRENT;
        enteredPin.setLength(0);
        setupConfirmStep = false;
        pendingSetupPin = null;
        biometricAutoPrompted = false;
        updateDotsAndConfirmButton();
        refreshHeaderState();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!changePinMode && VaultSessionManager.getInstance().isUnlocked()) {
            proceedAfterUnlock();
            return;
        }
        boolean shouldPromptBio = PinStorage.hasPin(this)
                && (!changePinMode || changePinStage == STAGE_VERIFY_CURRENT)
                && !biometricAutoPrompted
                && (canUseBiometric || canUseDeviceCredential);
        if (shouldPromptBio) {
            biometricAutoPrompted = true;
            mainHandler.post(this::launchBiometricPrompt);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mainHandler.removeCallbacksAndMessages(null);
        cryptoExecutor.shutdownNow();
    }

    private void bindViews() {
        tvLockTitle = findViewById(R.id.tvLockTitle);
        tvLockSubtitle = findViewById(R.id.tvLockSubtitle);
        tvBiometricLabel = findViewById(R.id.tvBiometricLabel);
        keyConfirm = findViewById(R.id.keyConfirm);
        btnBiometricUnlock = findViewById(R.id.btnBiometricUnlock);

        pinDots[0] = findViewById(R.id.pinDot0);
        pinDots[1] = findViewById(R.id.pinDot1);
        pinDots[2] = findViewById(R.id.pinDot2);
        pinDots[3] = findViewById(R.id.pinDot3);
        pinDots[4] = findViewById(R.id.pinDot4);
        pinDots[5] = findViewById(R.id.pinDot5);

        TextView tvRustBadge = findViewById(R.id.tvRustBadge);
        try {
            tvRustBadge.setText("Argon2id • " + RustBridge.nativeVersion());
        } catch (UnsatisfiedLinkError ignored) {
            tvRustBadge.setText("Argon2id • Native Core Unavailable");
        }

        int[] digitViewIds = {
                R.id.key0, R.id.key1, R.id.key2, R.id.key3, R.id.key4,
                R.id.key5, R.id.key6, R.id.key7, R.id.key8, R.id.key9
        };
        for (int i = 0; i < digitViewIds.length; i++) {
            final char digit = (char) ('0' + i);
            View key = findViewById(digitViewIds[i]);
            key.setOnClickListener(v -> onDigitPressed(v, digit));
        }

        View backspace = findViewById(R.id.keyBackspace);
        backspace.setOnClickListener(this::onBackspacePressed);
        backspace.setOnLongClickListener(v -> {
            if (!busy && enteredPin.length() > 0) {
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                enteredPin.setLength(0);
                updateDotsAndConfirmButton();
            }
            return true;
        });
        keyConfirm.setOnClickListener(v -> onConfirmPressed());
        btnBiometricUnlock.setOnClickListener(v -> launchBiometricPrompt());

        updateDotsAndConfirmButton();
    }

    private void configureBackPress() {
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (changePinMode && VaultSessionManager.getInstance().isUnlocked()) {
                    finish();
                } else {
                    moveTaskToBack(true);
                }
            }
        });
    }

    private void configureBiometrics() {
        BiometricManager manager = BiometricManager.from(this);
        int bioAuth = BiometricManager.Authenticators.BIOMETRIC_STRONG
                | BiometricManager.Authenticators.BIOMETRIC_WEAK;
        canUseBiometric = manager.canAuthenticate(bioAuth) == BiometricManager.BIOMETRIC_SUCCESS;

        if (!canUseBiometric && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            canUseDeviceCredential = manager.canAuthenticate(
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL) == BiometricManager.BIOMETRIC_SUCCESS;
        }

        biometricPrompt = new BiometricPrompt(
                this,
                ContextCompat.getMainExecutor(this),
                new BiometricPrompt.AuthenticationCallback() {
                    @Override
                    public void onAuthenticationSucceeded(@NonNull BiometricPrompt.AuthenticationResult result) {
                        PinStorage.resetFailures(VaultLockActivity.this);
                        VaultSessionManager.getInstance().markUnlocked();
                        if (changePinMode) {
                            changePinStage = STAGE_ENTER_NEW;
                            enteredPin.setLength(0);
                            pendingSetupPin = null;
                            updateDotsAndConfirmButton();
                            refreshHeaderState();
                        } else {
                            proceedAfterUnlock();
                        }
                    }

                    @Override
                    public void onAuthenticationError(int errorCode, @NonNull CharSequence errString) {
                        // User chose PIN fallback or cancelled; keypad remains active.
                    }
                }
        );
    }

    private void launchBiometricPrompt() {
        if (!PinStorage.hasPin(this) || biometricPrompt == null) {
            return;
        }
        if (changePinMode && changePinStage != STAGE_VERIFY_CURRENT) {
            return;
        }
        BiometricPrompt.PromptInfo.Builder builder = new BiometricPrompt.PromptInfo.Builder()
                .setTitle(getString(R.string.app_name))
                .setSubtitle(changePinMode
                        ? "Confirm identity before changing Vault PIN"
                        : "Verify fingerprint to unlock Zenith Vault");

        if (canUseBiometric) {
            builder.setAllowedAuthenticators(
                            BiometricManager.Authenticators.BIOMETRIC_STRONG
                                    | BiometricManager.Authenticators.BIOMETRIC_WEAK)
                    .setNegativeButtonText(getString(R.string.use_vault_pin));
        } else if (canUseDeviceCredential && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setAllowedAuthenticators(BiometricManager.Authenticators.DEVICE_CREDENTIAL);
        } else {
            return;
        }

        try {
            biometricPrompt.authenticate(builder.build());
        } catch (IllegalArgumentException ignored) {
            // Device biometric state changed; PIN keypad fallback remains active.
        }
    }

    private void refreshHeaderState() {
        boolean hasPin = PinStorage.hasPin(this);
        if (!hasPin) {
            btnBiometricUnlock.setVisibility(View.GONE);
            if (setupConfirmStep) {
                tvLockTitle.setText(R.string.confirm_pin_title);
                tvLockSubtitle.setText(R.string.confirm_pin_hint);
            } else {
                tvLockTitle.setText(R.string.create_pin_title);
                tvLockSubtitle.setText(R.string.create_pin_hint);
            }
            tvLockSubtitle.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
            return;
        }

        if (changePinMode) {
            if (changePinStage == STAGE_ENTER_NEW) {
                btnBiometricUnlock.setVisibility(View.GONE);
                tvLockTitle.setText(R.string.new_pin_title);
                tvLockSubtitle.setText(R.string.new_pin_hint);
                tvLockSubtitle.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
                return;
            }
            if (changePinStage == STAGE_CONFIRM_NEW) {
                btnBiometricUnlock.setVisibility(View.GONE);
                tvLockTitle.setText(R.string.confirm_new_pin_title);
                tvLockSubtitle.setText(R.string.confirm_new_pin_hint);
                tvLockSubtitle.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
                return;
            }
            tvLockTitle.setText(R.string.verify_current_pin_title);
            tvLockSubtitle.setText(R.string.verify_current_pin_hint);
        } else {
            tvLockTitle.setText(R.string.unlock_pin_title);
            tvLockSubtitle.setText(R.string.unlock_pin_hint);
        }

        tvLockSubtitle.setTextColor(ContextCompat.getColor(this, R.color.text_secondary));
        if (canUseBiometric || canUseDeviceCredential) {
            btnBiometricUnlock.setVisibility(View.VISIBLE);
            tvBiometricLabel.setText(canUseBiometric
                    ? getString(R.string.unlock_biometric)
                    : "Unlock with Device Lock");
        } else {
            btnBiometricUnlock.setVisibility(View.GONE);
        }
    }

    private void onDigitPressed(@NonNull View view, char digit) {
        if (busy || enteredPin.length() >= MAX_PIN_LENGTH) {
            return;
        }
        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        enteredPin.append(digit);
        updateDotsAndConfirmButton();
    }

    private void onBackspacePressed(@NonNull View view) {
        if (busy || enteredPin.length() == 0) {
            return;
        }
        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        enteredPin.deleteCharAt(enteredPin.length() - 1);
        updateDotsAndConfirmButton();
    }

    private void onConfirmPressed() {
        if (busy || enteredPin.length() < MIN_PIN_LENGTH) {
            return;
        }
        String candidate = enteredPin.toString();

        if (!PinStorage.hasPin(this)) {
            handlePinSetupStep(candidate, false);
            return;
        }

        if (changePinMode) {
            if (changePinStage == STAGE_VERIFY_CURRENT) {
                verifyCurrentPin(candidate);
            } else {
                handleChangePinNewStep(candidate);
            }
            return;
        }

        verifyCurrentPin(candidate);
    }

    private void verifyCurrentPin(@NonNull String candidate) {
        int cooldownSec = PinStorage.getRemainingCooldownSeconds(this);
        if (cooldownSec > 0) {
            showPinError(getString(R.string.pin_cooldown_error, cooldownSec));
            return;
        }

        String storedHash = PinStorage.getPinHash(this);
        if (TextUtils.isEmpty(storedHash)) {
            return;
        }

        setBusyState(true);
        cryptoExecutor.execute(() -> {
            boolean valid = RustBridge.verifyPin(candidate, storedHash);
            mainHandler.post(() -> {
                setBusyState(false);
                if (valid) {
                    PinStorage.resetFailures(this);
                    VaultSessionManager.getInstance().markUnlocked();
                    if (changePinMode) {
                        changePinStage = STAGE_ENTER_NEW;
                        enteredPin.setLength(0);
                        pendingSetupPin = null;
                        updateDotsAndConfirmButton();
                        refreshHeaderState();
                    } else {
                        proceedAfterUnlock();
                    }
                } else {
                    PinStorage.recordFailedAttempt(this);
                    int waitSec = PinStorage.getRemainingCooldownSeconds(this);
                    if (waitSec > 0) {
                        showPinError(getString(R.string.pin_cooldown_error, waitSec));
                    } else {
                        showPinError(getString(R.string.pin_invalid_error));
                    }
                }
            });
        });
    }

    private void handleChangePinNewStep(@NonNull String candidate) {
        if (changePinStage == STAGE_ENTER_NEW) {
            pendingSetupPin = candidate;
            changePinStage = STAGE_CONFIRM_NEW;
            enteredPin.setLength(0);
            updateDotsAndConfirmButton();
            refreshHeaderState();
            return;
        }

        if (!candidate.equals(pendingSetupPin)) {
            pendingSetupPin = null;
            changePinStage = STAGE_ENTER_NEW;
            showPinError(getString(R.string.pin_mismatch_error));
            tvLockTitle.setText(R.string.new_pin_title);
            return;
        }

        commitHashedPin(candidate, true);
    }

    private void handlePinSetupStep(@NonNull String candidate, boolean updatingExisting) {
        if (!setupConfirmStep) {
            pendingSetupPin = candidate;
            setupConfirmStep = true;
            enteredPin.setLength(0);
            updateDotsAndConfirmButton();
            refreshHeaderState();
            return;
        }

        if (!candidate.equals(pendingSetupPin)) {
            pendingSetupPin = null;
            setupConfirmStep = false;
            showPinError(getString(R.string.pin_mismatch_error));
            tvLockTitle.setText(R.string.create_pin_title);
            return;
        }

        commitHashedPin(candidate, updatingExisting);
    }

    private void commitHashedPin(@NonNull String newPin, boolean updatingExisting) {
        setBusyState(true);
        cryptoExecutor.execute(() -> {
            String phcHash = RustBridge.hashPin(newPin);
            mainHandler.post(() -> {
                setBusyState(false);
                if (TextUtils.isEmpty(phcHash)) {
                    pendingSetupPin = null;
                    setupConfirmStep = false;
                    changePinStage = updatingExisting ? STAGE_ENTER_NEW : STAGE_VERIFY_CURRENT;
                    showPinError(getString(R.string.pin_mismatch_error));
                    return;
                }
                PinStorage.savePinHash(this, phcHash);
                pendingSetupPin = null;
                setupConfirmStep = false;
                VaultSessionManager.getInstance().markUnlocked();
                if (updatingExisting) {
                    Toast.makeText(this, "Vault PIN updated", Toast.LENGTH_SHORT).show();
                }
                proceedAfterUnlock();
            });
        });
    }

    private void showPinError(@NonNull String message) {
        enteredPin.setLength(0);
        updateDotsAndConfirmButton();
        tvLockSubtitle.setText(message);
        tvLockSubtitle.setTextColor(ContextCompat.getColor(this, R.color.danger_red));
        vibrateError();
    }

    @SuppressWarnings("deprecation")
    private void vibrateError() {
        Vibrator vibrator;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            VibratorManager vm = (VibratorManager) getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
            vibrator = vm != null ? vm.getDefaultVibrator() : null;
        } else {
            vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        }
        if (vibrator != null && vibrator.hasVibrator()) {
            vibrator.vibrate(VibrationEffect.createOneShot(90L, VibrationEffect.DEFAULT_AMPLITUDE));
        }
    }

    private void setBusyState(boolean busy) {
        this.busy = busy;
        updateDotsAndConfirmButton();
    }

    private void updateDotsAndConfirmButton() {
        int len = enteredPin.length();
        for (int i = 0; i < MAX_PIN_LENGTH; i++) {
            pinDots[i].setBackgroundResource(
                    i < len ? R.drawable.bg_pin_dot_filled : R.drawable.bg_pin_dot_empty);
        }
        boolean ready = !busy && len >= MIN_PIN_LENGTH;
        keyConfirm.setEnabled(ready);
        keyConfirm.setAlpha(ready ? 1.0f : 0.35f);
    }

    @SuppressWarnings("deprecation")
    private void proceedAfterUnlock() {
        if (isTaskRoot()) {
            Intent intent = new Intent(this, GalleryActivity.class);
            startActivity(intent);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0);
            } else {
                overridePendingTransition(0, 0);
            }
        }
        finish();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0);
        } else {
            overridePendingTransition(0, 0);
        }
    }
}
