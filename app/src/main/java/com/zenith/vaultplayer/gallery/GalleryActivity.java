package com.zenith.vaultplayer.gallery;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.ImageButton;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.zenith.vaultplayer.R;
import com.zenith.vaultplayer.auth.VaultSessionManager;
import com.zenith.vaultplayer.player.PlayerActivity;

import java.util.List;
import java.util.Locale;

/**
 * Local MediaStore video browser with async indexing, Grid/List view toggle,
 * and automatic vault lock enforcement on resume.
 */
public class GalleryActivity extends AppCompatActivity {

    private RecyclerView recyclerVideos;
    private SwipeRefreshLayout swipeRefresh;
    private View emptyState;
    private View permissionState;
    private TextView tvVideoCount;
    private ImageButton btnToggleLayout;

    private VideoRepository repository;
    private ThumbnailLoader thumbnailLoader;
    private VideoAdapter adapter;

    private boolean gridMode = true;
    private boolean hasAttemptedAutoPermission = false;

    private final ActivityResultLauncher<String[]> permissionLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.RequestMultiplePermissions(),
                    result -> refreshGalleryState()
            );

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_gallery);

        repository = new VideoRepository(this);
        thumbnailLoader = new ThumbnailLoader(this);
        adapter = new VideoAdapter(thumbnailLoader, this::openVideoPlayer);

        bindViews();
        applyLayoutManager();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (VaultSessionManager.getInstance().enforceLockIfNeeded(this)) {
            return;
        }
        refreshGalleryState();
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
        recyclerVideos = findViewById(R.id.recyclerVideos);
        swipeRefresh = findViewById(R.id.swipeRefresh);
        emptyState = findViewById(R.id.emptyState);
        permissionState = findViewById(R.id.permissionState);
        tvVideoCount = findViewById(R.id.tvVideoCount);
        btnToggleLayout = findViewById(R.id.btnToggleLayout);

        recyclerVideos.setAdapter(adapter);
        recyclerVideos.setHasFixedSize(true);

        swipeRefresh.setProgressBackgroundColorSchemeResource(R.color.surface_elevated);
        swipeRefresh.setColorSchemeResources(R.color.neon_cyan, R.color.neon_purple);
        swipeRefresh.setOnRefreshListener(this::refreshGalleryState);

        btnToggleLayout.setOnClickListener(v -> {
            gridMode = !gridMode;
            applyLayoutManager();
            adapter.setGridMode(gridMode);
            btnToggleLayout.setImageResource(
                    gridMode ? R.drawable.ic_list_view : R.drawable.ic_grid_view);
        });

        findViewById(R.id.btnLockVault).setOnClickListener(
                v -> VaultSessionManager.getInstance().lockNow(this));

        findViewById(R.id.btnGrantAccess).setOnClickListener(v -> requestVideoPermission());
        findViewById(R.id.btnOpenSettings).setOnClickListener(v -> openAppSettings());
    }

    private void applyLayoutManager() {
        if (gridMode) {
            recyclerVideos.setLayoutManager(new GridLayoutManager(this, 2));
        } else {
            recyclerVideos.setLayoutManager(new LinearLayoutManager(this));
        }
    }

    private void refreshGalleryState() {
        if (!hasVideoReadPermission()) {
            swipeRefresh.setRefreshing(false);
            recyclerVideos.setVisibility(View.GONE);
            emptyState.setVisibility(View.GONE);
            permissionState.setVisibility(View.VISIBLE);
            tvVideoCount.setText("Permission required");
            if (!hasAttemptedAutoPermission) {
                hasAttemptedAutoPermission = true;
                requestVideoPermission();
            }
            return;
        }

        permissionState.setVisibility(View.GONE);
        recyclerVideos.setVisibility(View.VISIBLE);
        swipeRefresh.setRefreshing(true);

        repository.loadVideos(this::onVideosLoaded);
    }

    private void onVideosLoaded(@NonNull List<VideoItem> videos) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        swipeRefresh.setRefreshing(false);
        adapter.submitList(videos);

        if (videos.isEmpty()) {
            emptyState.setVisibility(View.VISIBLE);
            tvVideoCount.setText("0 videos • Local Vault");
        } else {
            emptyState.setVisibility(View.GONE);
            tvVideoCount.setText(String.format(
                    Locale.US,
                    "%d %s • Local Vault",
                    videos.size(),
                    videos.size() == 1 ? "video" : "videos"
            ));
        }
    }

    private boolean hasVideoReadPermission() {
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

    private void requestVideoPermission() {
        VaultSessionManager.getInstance().suppressNextBackgroundLock();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            permissionLauncher.launch(new String[]{
                    Manifest.permission.READ_MEDIA_VIDEO,
                    Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
            });
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissionLauncher.launch(new String[]{Manifest.permission.READ_MEDIA_VIDEO});
        } else {
            permissionLauncher.launch(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE});
        }
    }

    private void openAppSettings() {
        VaultSessionManager.getInstance().suppressNextBackgroundLock();
        Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
        intent.setData(Uri.fromParts("package", getPackageName(), null));
        startActivity(intent);
    }

    private void openVideoPlayer(@NonNull VideoItem item) {
        Intent intent = new Intent(this, PlayerActivity.class);
        intent.putExtra(PlayerActivity.EXTRA_VIDEO_URI, item.getUri().toString());
        intent.putExtra(PlayerActivity.EXTRA_VIDEO_TITLE, item.getTitle());
        intent.putExtra(PlayerActivity.EXTRA_VIDEO_DURATION_MS, item.getDurationMs());
        startActivity(intent);
    }
}
