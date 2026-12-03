package com.zenith.vaultplayer.gallery;

import android.graphics.Outline;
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
import java.util.List;

/**
 * RecyclerView adapter supporting seamless toggling between 2-column Grid and List modes.
 */
public final class VideoAdapter extends RecyclerView.Adapter<VideoAdapter.VideoViewHolder> {

    public interface OnVideoClickListener {
        void onVideoClick(@NonNull VideoItem item);
    }

    private static final int VIEW_TYPE_GRID = 0;
    private static final int VIEW_TYPE_LIST = 1;

    private final List<VideoItem> items = new ArrayList<>();
    private final ThumbnailLoader thumbnailLoader;
    private final OnVideoClickListener listener;
    private boolean gridMode = true;

    public VideoAdapter(
            @NonNull ThumbnailLoader thumbnailLoader,
            @NonNull OnVideoClickListener listener
    ) {
        this.thumbnailLoader = thumbnailLoader;
        this.listener = listener;
        setHasStableIds(true);
    }

    public void setGridMode(boolean gridMode) {
        if (this.gridMode != gridMode) {
            this.gridMode = gridMode;
            notifyDataSetChanged();
        }
    }

    public void submitList(@NonNull List<VideoItem> newItems) {
        items.clear();
        items.addAll(newItems);
        notifyDataSetChanged();
    }

    @Override
    public int getItemViewType(int position) {
        return gridMode ? VIEW_TYPE_GRID : VIEW_TYPE_LIST;
    }

    @Override
    public long getItemId(int position) {
        return items.get(position).getId();
    }

    @NonNull
    @Override
    public VideoViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        int layoutId = viewType == VIEW_TYPE_GRID
                ? R.layout.item_video_grid
                : R.layout.item_video_list;
        View view = LayoutInflater.from(parent.getContext()).inflate(layoutId, parent, false);
        return new VideoViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull VideoViewHolder holder, int position) {
        VideoItem item = items.get(position);
        holder.tvTitle.setText(item.getTitle());
        holder.tvDuration.setText(item.getFormattedDuration());
        holder.tvResolution.setText(item.getResolutionBadge());
        holder.tvMeta.setText(item.getMetadataSummary());
        thumbnailLoader.load(item, holder.ivThumbnail);
        holder.itemView.setOnClickListener(v -> listener.onVideoClick(item));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static final class VideoViewHolder extends RecyclerView.ViewHolder {
        final ImageView ivThumbnail;
        final TextView tvTitle;
        final TextView tvDuration;
        final TextView tvResolution;
        final TextView tvMeta;

        VideoViewHolder(@NonNull View itemView) {
            super(itemView);
            ivThumbnail = itemView.findViewById(R.id.ivThumbnail);
            tvTitle = itemView.findViewById(R.id.tvTitle);
            tvDuration = itemView.findViewById(R.id.tvDuration);
            tvResolution = itemView.findViewById(R.id.tvResolution);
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
