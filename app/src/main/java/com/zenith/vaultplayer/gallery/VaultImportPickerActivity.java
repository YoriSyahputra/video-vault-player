package com.zenith.vaultplayer.gallery;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.zenith.vaultplayer.R;
import com.zenith.vaultplayer.auth.VaultSessionManager;
import com.zenith.vaultplayer.security.BaseSecureActivity;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Multi-select picker over device MediaStore videos (with SAF document fallback)
 * returning canonical URIs so originals can be moved and hidden from the system Gallery.
 */
public class VaultImportPickerActivity extends BaseSecureActivity {

    public static final String EXTRA_SELECTED_URIS = "extra_selected_uris";

    private RecyclerView recyclerPickerVideos;
    private View pickerEmptyState;
    private View pickerPermissionState;
    private TextView btnImportSelected;
    private TextView tvPickerSubtitle;

    private VideoRepository repository;
    private ThumbnailLoader thumbnailLoader;
    private PickerVideoAdapter adapter;
    private boolean hasAutoRequestedPermission = false;

    private final ActivityResultLauncher<String[]> permissionLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.RequestMultiplePermissions(),
                    result -> refreshMediaStoreList()
            );

    private final ActivityResultLauncher<String[]> safMultiplePickerLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.OpenMultipleDocuments(),
                    uris -> {
                        if (uris != null && !uris.isEmpty()) {
                            ArrayList<String> uriStrings = new ArrayList<>(uris.size());
                            for (Uri uri : uris) {
                                uriStrings.add(uri.toString());
                            }
                            returnSelectedUris(uriStrings);
                        }
                    }
            );

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_vault_import_picker);

        repository = new VideoRepository(this);
        thumbnailLoader = new ThumbnailLoader(this);
        adapter = new PickerVideoAdapter(thumbnailLoader, this::updateImportButton);

        bindViews();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (VaultSessionManager.getInstance().enforceLockIfNeeded(this)) {
            return;
        }
        refreshMediaStoreList();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (repository != null) {
            repository.shutdown();
        }
        if (thumbnailLoader != null) {
            thumbnailLoader.release();
        }
    }

    private void bindViews() {
        recyclerPickerVideos = findViewById(R.id.recyclerPickerVideos);
        pickerEmptyState = findViewById(R.id.pickerEmptyState);
        pickerPermissionState = findViewById(R.id.pickerPermissionState);
        btnImportSelected = findViewById(R.id.btnImportSelected);
        tvPickerSubtitle = findViewById(R.id.tvPickerSubtitle);

        recyclerPickerVideos.setLayoutManager(new GridLayoutManager(this, 2));
        recyclerPickerVideos.setAdapter(adapter);
        recyclerPickerVideos.setHasFixedSize(true);

        findViewById(R.id.btnPickerBack).setOnClickListener(v -> finish());
        findViewById(R.id.btnSelectAll).setOnClickListener(v -> adapter.toggleSelectAll());
        findViewById(R.id.btnBrowseSaf).setOnClickListener(v -> launchSystemDocumentPicker());
        findViewById(R.id.btnPickerGrantAccess).setOnClickListener(v -> requestPickerPermissions());
        findViewById(R.id.btnPickerOpenSettings).setOnClickListener(v -> openAppSettings());
        btnImportSelected.setOnClickListener(v -> returnSelectedUris(adapter.getSelectedUriStrings()));
    }

    private void refreshMediaStoreList() {
        if (!hasPickerReadPermission()) {
            recyclerPickerVideos.setVisibility(View.GONE);
            pickerEmptyState.setVisibility(View.GONE);
            pickerPermissionState.setVisibility(View.VISIBLE);
            tvPickerSubtitle.setText("Video permission required or use Files");
            if (!hasAutoRequestedPermission) {
                hasAutoRequestedPermission = true;
                requestPickerPermissions();
            }
            return;
        }

        pickerPermissionState.setVisibility(View.GONE);
        recyclerPickerVideos.setVisibility(View.VISIBLE);
        repository.loadVideos(this::onPublicVideosLoaded);
    }

    private void onPublicVideosLoaded(@NonNull List<VideoItem> videos) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        adapter.submitList(videos);
        pickerEmptyState.setVisibility(videos.isEmpty() ? View.VISIBLE : View.GONE);
        tvPickerSubtitle.setText(String.format(
                Locale.US,
                "%d device %s • Tap to select",
                videos.size(),
                videos.size() == 1 ? "video" : "videos"
        ));
    }

    private void updateImportButton(int selectedCount) {
        boolean enabled = selectedCount > 0;
        btnImportSelected.setEnabled(enabled);
        btnImportSelected.setAlpha(enabled ? 1.0f : 0.45f);
        btnImportSelected.setText(String.format(
                Locale.US, "Import & Hide Selected (%d)", selectedCount));
    }

    private void returnSelectedUris(@NonNull ArrayList<String> uriStrings) {
        if (uriStrings.isEmpty()) {
            return;
        }
        Intent result = new Intent();
        result.putStringArrayListExtra(EXTRA_SELECTED_URIS, uriStrings);
        setResult(RESULT_OK, result);
        finish();
    }

    private boolean hasPickerReadPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            boolean full = ContextCompat.checkSelfPermission(
                    this, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED;
            boolean selected = ContextCompat.checkSelfPermission(
                    this, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED;
            return full || selected;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(
                    this, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED;
        }
        return ContextCompat.checkSelfPermission(
                this, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestPickerPermissions() {
        VaultSessionManager.getInstance().suppressNextBackgroundLock();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            permissionLauncher.launch(new String[]{
                    Manifest.permission.READ_MEDIA_VIDEO,
                    Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
            });
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissionLauncher.launch(new String[]{Manifest.permission.READ_MEDIA_VIDEO});
        } else if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q) {
            permissionLauncher.launch(new String[]{
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
            });
        } else {
            permissionLauncher.launch(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE});
        }
    }

    private void launchSystemDocumentPicker() {
        VaultSessionManager.getInstance().suppressNextBackgroundLock();
        safMultiplePickerLauncher.launch(new String[]{"video/*"});
    }

    private void openAppSettings() {
        VaultSessionManager.getInstance().suppressNextBackgroundLock();
        Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
        intent.setData(Uri.fromParts("package", getPackageName(), null));
        startActivity(intent);
    }
}
