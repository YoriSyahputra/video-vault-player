package com.zenith.vaultplayer.gallery;

import android.app.PendingIntent;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.IntentSenderRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import com.zenith.vaultplayer.R;
import com.zenith.vaultplayer.auth.PinStorage;
import com.zenith.vaultplayer.auth.VaultLockActivity;
import com.zenith.vaultplayer.auth.VaultSessionManager;
import com.zenith.vaultplayer.player.PlayerActivity;
import com.zenith.vaultplayer.security.BaseSecureActivity;
import com.zenith.vaultplayer.vault.VaultDatabaseHelper;
import com.zenith.vaultplayer.vault.VaultStorageManager;
import com.zenith.vaultplayer.vault.VaultVideoItem;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Private Vault main gallery listing isolated {@code .zvlt} videos stored inside
 * app-private storage, with real-time search, size/date/name sorting, rename,
 * Change PIN access, atomic import/hide, and restore flows.
 */
public class GalleryActivity extends BaseSecureActivity {

    private RecyclerView recyclerVideos;
    private SwipeRefreshLayout swipeRefresh;
    private View emptyState;
    private TextView tvEmptyTitle;
    private TextView tvEmptySubtitle;
    private View importProgressOverlay;
    private TextView tvImportProgressTitle;
    private TextView tvImportProgressDetail;
    private TextView tvVideoCount;
    private ImageButton btnToggleLayout;
    private EditText etSearchVault;
    private ImageButton btnClearSearch;

    private VaultStorageManager vaultStorage;
    private ThumbnailLoader thumbnailLoader;
    private VideoAdapter adapter;

    private boolean gridMode = true;
    private boolean importing = false;
    private String currentSearchQuery = "";
    private VaultDatabaseHelper.SortOrder currentSortOrder = VaultDatabaseHelper.SortOrder.DATE_DESC;

    private final ActivityResultLauncher<Intent> importPickerLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.StartActivityForResult(),
                    result -> {
                        if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                            ArrayList<String> uriStrings = result.getData()
                                    .getStringArrayListExtra(VaultImportPickerActivity.EXTRA_SELECTED_URIS);
                            if (uriStrings != null && !uriStrings.isEmpty()) {
                                startVaultImport(uriStrings);
                            }
                        }
                    }
            );

    private final ActivityResultLauncher<IntentSenderRequest> deleteOriginalLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.StartIntentSenderForResult(),
                    result -> {
                        if (result.getResultCode() == RESULT_OK) {
                            Toast.makeText(
                                    this,
                                    "Imported & hidden originals from Gallery",
                                    Toast.LENGTH_SHORT
                            ).show();
                        } else {
                            Toast.makeText(
                                    this,
                                    "Imported into Vault (originals kept in Gallery)",
                                    Toast.LENGTH_SHORT
                            ).show();
                        }
                        refreshVaultList();
                    }
            );

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_gallery);

        currentSortOrder = PinStorage.getSortOrder(this);
        vaultStorage = new VaultStorageManager(this);
        thumbnailLoader = new ThumbnailLoader(this);
        adapter = new VideoAdapter(thumbnailLoader, new VideoAdapter.OnVideoActionListener() {
            @Override
            public void onVideoClick(@NonNull VaultVideoItem item) {
                openVideoPlayer(item);
            }

            @Override
            public void onVideoMenuClick(@NonNull VaultVideoItem item, @NonNull View anchor) {
                showItemActionDialog(item);
            }
        });

        bindViews();
        applyLayoutManager();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (VaultSessionManager.getInstance().enforceLockIfNeeded(this)) {
            return;
        }
        refreshVaultList();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (vaultStorage != null) {
            vaultStorage.shutdown();
        }
        if (thumbnailLoader != null) {
            thumbnailLoader.release();
        }
    }

    private void bindViews() {
        recyclerVideos = findViewById(R.id.recyclerVideos);
        swipeRefresh = findViewById(R.id.swipeRefresh);
        emptyState = findViewById(R.id.emptyState);
        tvEmptyTitle = findViewById(R.id.tvEmptyTitle);
        tvEmptySubtitle = findViewById(R.id.tvEmptySubtitle);
        importProgressOverlay = findViewById(R.id.importProgressOverlay);
        tvImportProgressTitle = findViewById(R.id.tvImportProgressTitle);
        tvImportProgressDetail = findViewById(R.id.tvImportProgressDetail);
        tvVideoCount = findViewById(R.id.tvVideoCount);
        btnToggleLayout = findViewById(R.id.btnToggleLayout);
        etSearchVault = findViewById(R.id.etSearchVault);
        btnClearSearch = findViewById(R.id.btnClearSearch);

        recyclerVideos.setAdapter(adapter);
        recyclerVideos.setHasFixedSize(true);

        swipeRefresh.setProgressBackgroundColorSchemeResource(R.color.surface_elevated);
        swipeRefresh.setColorSchemeResources(R.color.neon_cyan, R.color.neon_purple);
        swipeRefresh.setOnRefreshListener(this::refreshVaultList);

        findViewById(R.id.btnSort).setOnClickListener(v -> showSortDialog());

        btnToggleLayout.setOnClickListener(v -> {
            gridMode = !gridMode;
            applyLayoutManager();
            adapter.setGridMode(gridMode);
            btnToggleLayout.setImageResource(
                    gridMode ? R.drawable.ic_list_view : R.drawable.ic_grid_view);
        });

        findViewById(R.id.btnChangePin).setOnClickListener(v -> {
            Intent intent = new Intent(this, VaultLockActivity.class);
            intent.putExtra(VaultLockActivity.EXTRA_CHANGE_PIN, true);
            startActivity(intent);
        });

        btnClearSearch.setOnClickListener(v -> etSearchVault.setText(""));
        etSearchVault.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                currentSearchQuery = s != null ? s.toString() : "";
                btnClearSearch.setVisibility(
                        TextUtils.isEmpty(currentSearchQuery) ? View.GONE : View.VISIBLE);
                refreshVaultList();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        findViewById(R.id.btnAddVaultFab).setOnClickListener(v -> {
            if (!importing) {
                importPickerLauncher.launch(new Intent(this, VaultImportPickerActivity.class));
            }
        });
    }

    private void applyLayoutManager() {
        if (gridMode) {
            recyclerVideos.setLayoutManager(new GridLayoutManager(this, 2));
        } else {
            recyclerVideos.setLayoutManager(new LinearLayoutManager(this));
        }
    }

    private void refreshVaultList() {
        vaultStorage.queryVaultVideos(
                currentSearchQuery,
                currentSortOrder,
                this::onVaultVideosLoaded
        );
    }

    private void onVaultVideosLoaded(@NonNull List<VaultVideoItem> videos, int totalVaultCount) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        swipeRefresh.setRefreshing(false);
        adapter.submitList(videos);

        boolean searching = !TextUtils.isEmpty(currentSearchQuery.trim());
        if (videos.isEmpty()) {
            emptyState.setVisibility(View.VISIBLE);
            if (searching) {
                tvEmptyTitle.setText(R.string.vault_search_empty_title);
                tvEmptySubtitle.setText(R.string.vault_search_empty_subtitle);
                tvVideoCount.setText(String.format(
                        Locale.US, "0 of %d • Filtered", totalVaultCount));
            } else {
                tvEmptyTitle.setText(R.string.vault_empty_title);
                tvEmptySubtitle.setText(R.string.vault_empty_subtitle);
                tvVideoCount.setText("0 videos • Private Vault");
            }
        } else {
            emptyState.setVisibility(View.GONE);
            if (searching) {
                tvVideoCount.setText(String.format(
                        Locale.US,
                        "%d of %d • %s",
                        videos.size(),
                        totalVaultCount,
                        currentSortOrder.getShortLabel()
                ));
            } else {
                tvVideoCount.setText(String.format(
                        Locale.US,
                        "%d %s • %s",
                        totalVaultCount,
                        totalVaultCount == 1 ? "video" : "videos",
                        currentSortOrder.getShortLabel()
                ));
            }
        }
    }

    private void showSortDialog() {
        final VaultDatabaseHelper.SortOrder[] orders = {
                VaultDatabaseHelper.SortOrder.DATE_DESC,
                VaultDatabaseHelper.SortOrder.SIZE_ASC,
                VaultDatabaseHelper.SortOrder.SIZE_DESC,
                VaultDatabaseHelper.SortOrder.NAME_ASC
        };
        final String[] labels = {
                "Date Added: Newest First",
                "Size: Smallest to Largest",
                "Size: Largest to Smallest",
                "Name: A–Z"
        };
        int checked = 0;
        for (int i = 0; i < orders.length; i++) {
            if (orders[i] == currentSortOrder) {
                checked = i;
                break;
            }
        }

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Sort Private Vault")
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    currentSortOrder = orders[which];
                    PinStorage.saveSortOrder(this, currentSortOrder);
                    refreshVaultList();
                    d.dismiss();
                })
                .setNegativeButton("Cancel", null)
                .create();
        showDialogWithoutFocusBlur(dialog);
    }

    private void showDialogWithoutFocusBlur(@NonNull AlertDialog dialog) {
        setSuppressWindowFocusBlur(true);
        dialog.setOnDismissListener(d -> setSuppressWindowFocusBlur(false));
        dialog.show();
    }

    private void startVaultImport(@NonNull List<String> uriStrings) {
        List<Uri> uris = new ArrayList<>(uriStrings.size());
        for (String raw : uriStrings) {
            uris.add(Uri.parse(raw));
        }

        importing = true;
        importProgressOverlay.setVisibility(View.VISIBLE);
        tvImportProgressTitle.setText("Importing into Private Vault…");
        tvImportProgressDetail.setText("Preparing " + uris.size() + " video(s)");

        vaultStorage.importVideos(uris, new VaultStorageManager.ImportProgressListener() {
            @Override
            public void onProgress(int completedCount, int totalCount, @NonNull String currentTitle) {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                tvImportProgressTitle.setText(String.format(
                        Locale.US, "Importing %d/%d into Private Vault…", completedCount, totalCount));
                tvImportProgressDetail.setText(currentTitle);
            }

            @Override
            public void onComplete(@NonNull VaultStorageManager.ImportResult result) {
                importing = false;
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                importProgressOverlay.setVisibility(View.GONE);
                refreshVaultList();

                if (result.importedCount > 0 && !result.mediaStoreUrisToDelete.isEmpty()
                        && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    launchSystemDeleteOriginals(result.mediaStoreUrisToDelete);
                } else if (result.importedCount > 0) {
                    String msg = result.failedCount > 0
                            ? String.format(Locale.US, "Imported %d (%d failed)", result.importedCount, result.failedCount)
                            : String.format(Locale.US, "Imported %d video(s) into Vault", result.importedCount);
                    Toast.makeText(GalleryActivity.this, msg, Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(GalleryActivity.this, "Unable to import selected video(s)", Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    private void launchSystemDeleteOriginals(@NonNull List<Uri> uris) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || uris.isEmpty()) {
            return;
        }
        try {
            VaultSessionManager.getInstance().suppressNextBackgroundLock();
            PendingIntent pendingIntent = MediaStore.createDeleteRequest(getContentResolver(), uris);
            deleteOriginalLauncher.launch(
                    new IntentSenderRequest.Builder(pendingIntent.getIntentSender()).build());
        } catch (RuntimeException e) {
            Toast.makeText(
                    this,
                    "Imported into Vault (system delete prompt unavailable)",
                    Toast.LENGTH_SHORT
            ).show();
        }
    }

    private void showItemActionDialog(@NonNull VaultVideoItem item) {
        String[] actions = {"Rename", "Restore to Gallery", "Delete Permanently"};
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(item.getDisplayTitle())
                .setItems(actions, (d, which) -> {
                    if (which == 0) {
                        showRenameDialog(item);
                    } else if (which == 1) {
                        confirmRestoreToGallery(item);
                    } else if (which == 2) {
                        confirmPermanentDelete(item);
                    }
                })
                .create();
        showDialogWithoutFocusBlur(dialog);
    }

    private void showRenameDialog(@NonNull VaultVideoItem item) {
        int padPx = Math.round(getResources().getDisplayMetrics().density * 18f);
        FrameLayout container = new FrameLayout(this);
        container.setPadding(padPx, padPx / 2, padPx, 0);

        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setSingleLine(true);
        input.setText(item.getDisplayTitle());
        input.setSelection(input.getText().length());
        container.addView(input);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Rename Video")
                .setView(container)
                .setPositiveButton("Save", (d, which) -> {
                    String newTitle = input.getText().toString().trim();
                    if (TextUtils.isEmpty(newTitle)) {
                        Toast.makeText(this, "Title cannot be empty", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    vaultStorage.renameVideo(item.getId(), newTitle, this::refreshVaultList);
                })
                .setNegativeButton("Cancel", null)
                .create();
        showDialogWithoutFocusBlur(dialog);
    }

    private void confirmRestoreToGallery(@NonNull VaultVideoItem item) {
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Restore to Gallery")
                .setMessage("Export \"" + item.getDisplayTitle() + "\" back to Movies/ZenithRestored?")
                .setPositiveButton("Restore & Remove", (d, w) -> performRestore(item, true))
                .setNeutralButton("Keep Vault Copy", (d, w) -> performRestore(item, false))
                .setNegativeButton("Cancel", null)
                .create();
        showDialogWithoutFocusBlur(dialog);
    }

    private void performRestore(@NonNull VaultVideoItem item, boolean removeFromVault) {
        vaultStorage.restoreVideoToGallery(item, removeFromVault, (success, errorMessage) -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            if (success) {
                if (removeFromVault) {
                    thumbnailLoader.evictVaultThumbnail(item.getUuid());
                    refreshVaultList();
                }
                Toast.makeText(this, "Restored to Movies/ZenithRestored", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(
                        this,
                        errorMessage != null ? errorMessage : "Restore failed",
                        Toast.LENGTH_SHORT
                ).show();
            }
        });
    }

    private void confirmPermanentDelete(@NonNull VaultVideoItem item) {
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Delete Permanently")
                .setMessage("Permanently erase \"" + item.getDisplayTitle() + "\" from the private vault?")
                .setPositiveButton("Delete", (d, w) -> vaultStorage.deletePermanently(item, () -> {
                    thumbnailLoader.evictVaultThumbnail(item.getUuid());
                    refreshVaultList();
                }))
                .setNegativeButton("Cancel", null)
                .create();
        showDialogWithoutFocusBlur(dialog);
    }

    private void openVideoPlayer(@NonNull VaultVideoItem item) {
        Intent intent = new Intent(this, PlayerActivity.class);
        intent.putExtra(PlayerActivity.EXTRA_VIDEO_URI, item.getFileUri().toString());
        intent.putExtra(PlayerActivity.EXTRA_VIDEO_TITLE, item.getDisplayTitle());
        intent.putExtra(PlayerActivity.EXTRA_VIDEO_DURATION_MS, item.getDurationMs());
        startActivity(intent);
    }
}
