package com.zenith.vaultplayer.gallery;

import android.graphics.Outline;
import android.net.Uri;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.zenith.vaultplayer.R;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Multi-select RecyclerView adapter for importing public MediaStore videos into the private vault.
 */
public final class PickerVideoAdapter extends RecyclerView.Adapter<PickerVideoAdapter.PickerViewHolder> {

    public interface SelectionChangedListener {
        void onSelectionChanged(int selectedCount);
    }

    private final List<VideoItem> items = new ArrayList<>();
    private final Set<Long> selectedIds = new LinkedHashSet<>();
    private final ThumbnailLoader thumbnailLoader;
    private final SelectionChangedListener selectionListener;

    public PickerVideoAdapter(
            @NonNull ThumbnailLoader thumbnailLoader,
            @NonNull SelectionChangedListener selectionListener
    ) {
        this.thumbnailLoader = thumbnailLoader;
        this.selectionListener = selectionListener;
        setHasStableIds(true);
    }

    public void submitList(@NonNull List<VideoItem> newItems) {
        items.clear();
        items.addAll(newItems);
        selectedIds.clear();
        notifyDataSetChanged();
        selectionListener.onSelectionChanged(0);
    }

    public void toggleSelectAll() {
        if (items.isEmpty()) {
            return;
        }
        if (selectedIds.size() == items.size()) {
            selectedIds.clear();
        } else {
            for (VideoItem item : items) {
                selectedIds.add(item.getId());
            }
        }
        notifyDataSetChanged();
        selectionListener.onSelectionChanged(selectedIds.size());
    }

    @NonNull
    public ArrayList<String> getSelectedUriStrings() {
        ArrayList<String> out = new ArrayList<>(selectedIds.size());
        for (VideoItem item : items) {
            if (selectedIds.contains(item.getId())) {
                Uri uri = item.getUri();
                out.add(uri.toString());
            }
        }
        return out;
    }

    @Override
    public long getItemId(int position) {
        return items.get(position).getId();
    }

    @NonNull
    @Override
    public PickerViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_picker_video, parent, false);
        return new PickerViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull PickerViewHolder holder, int position) {
        VideoItem item = items.get(position);
        boolean selected = selectedIds.contains(item.getId());

        holder.tvTitle.setText(item.getTitle());
        holder.tvDuration.setText(item.getFormattedDuration());
        holder.tvMeta.setText(item.getFormattedSize());
        holder.ivCheck.setVisibility(selected ? View.VISIBLE : View.GONE);
        holder.selectionOverlay.setVisibility(selected ? View.VISIBLE : View.GONE);
        thumbnailLoader.load(item, holder.ivThumbnail);

        holder.itemView.setOnClickListener(v -> {
            if (selectedIds.contains(item.getId())) {
                selectedIds.remove(item.getId());
            } else {
                selectedIds.add(item.getId());
            }
            notifyItemChanged(holder.getBindingAdapterPosition());
            selectionListener.onSelectionChanged(selectedIds.size());
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static final class PickerViewHolder extends RecyclerView.ViewHolder {
        final ImageView ivThumbnail;
        final ImageView ivCheck;
        final View selectionOverlay;
        final TextView tvTitle;
        final TextView tvDuration;
        final TextView tvMeta;

        PickerViewHolder(@NonNull View itemView) {
            super(itemView);
            ivThumbnail = itemView.findViewById(R.id.ivThumbnail);
            ivCheck = itemView.findViewById(R.id.ivCheck);
            selectionOverlay = itemView.findViewById(R.id.selectionOverlay);
            tvTitle = itemView.findViewById(R.id.tvTitle);
            tvDuration = itemView.findViewById(R.id.tvDuration);
            tvMeta = itemView.findViewById(R.id.tvMeta);

            float radiusPx = itemView.getResources().getDisplayMetrics().density * 8f;
            ivThumbnail.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radiusPx);
                }
            });
            ivThumbnail.setClipToOutline(true);
        }
    }
}
