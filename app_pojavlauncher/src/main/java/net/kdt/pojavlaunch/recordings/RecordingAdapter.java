package net.kdt.pojavlaunch.recordings;

import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import net.kdt.pojavlaunch.R;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Two-column grid of finished clips with per-card play / share / delete. */
public class RecordingAdapter extends RecyclerView.Adapter<RecordingAdapter.Holder> {
    public interface Listener {
        void onPlay(RecordingItem item);
        void onShare(RecordingItem item);
        void onDelete(RecordingItem item);
    }

    private static final int THUMB_CACHE = 12;
    /** Cards are ~160 dp wide, so decoding full 1080p frames would waste buckets of heap. */
    private static final int THUMB_WIDTH = 360;
    /** Shared so navigating in and out of the manager never leaks worker threads. */
    private static final ExecutorService EXECUTOR = Executors.newFixedThreadPool(2);

    private final List<RecordingItem> items = new ArrayList<>();
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> thumbnails = new LruCache<String, Bitmap>(THUMB_CACHE) {
        @Override
        protected int sizeOf(@NonNull String key, @NonNull Bitmap value) {
            return 1;
        }
    };

    public RecordingAdapter(Listener listener) {
        this.listener = listener;
        setHasStableIds(false);
    }

    public void submit(List<RecordingItem> newItems) {
        items.clear();
        items.addAll(newItems);
        notifyDataSetChanged();
    }

    public void remove(RecordingItem item) {
        int index = items.indexOf(item);
        if (index < 0) return;
        items.remove(index);
        notifyItemRemoved(index);
    }

    public int size() {
        return items.size();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_recording, parent, false);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        RecordingItem item = items.get(position);

        holder.title.setText(item.file.getName());
        holder.meta.setText(meta(item));
        holder.thumb.setTag(item.path());

        Bitmap cached = thumbnails.get(item.path());
        if (cached != null) {
            holder.thumb.setImageBitmap(cached);
        } else {
            holder.thumb.setImageDrawable(null);
            loadThumbnail(holder, item);
        }

        holder.play.setOnClickListener(v -> listener.onPlay(item));
        holder.share.setOnClickListener(v -> listener.onShare(item));
        holder.delete.setOnClickListener(v -> listener.onDelete(item));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    private void loadThumbnail(Holder holder, RecordingItem item) {
        final String path = item.path();
        EXECUTOR.execute(() -> {
            Bitmap frame = null;
            long duration = 0L;
            MediaMetadataRetriever retriever = new MediaMetadataRetriever();
            try {
                retriever.setDataSource(path);
                frame = retriever.getFrameAtTime(0L,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                if (frame == null) frame = retriever.getFrameAtTime();
                if (frame != null && frame.getWidth() > THUMB_WIDTH) {
                    int height = Math.max(1,
                            Math.round(frame.getHeight() * (THUMB_WIDTH / (float) frame.getWidth())));
                    Bitmap scaled = Bitmap.createScaledBitmap(frame, THUMB_WIDTH, height, true);
                    if (scaled != frame) {
                        frame.recycle();
                        frame = scaled;
                    }
                }
                String raw = retriever.extractMetadata(
                        MediaMetadataRetriever.METADATA_KEY_DURATION);
                if (raw != null) duration = Long.parseLong(raw);
            } catch (Throwable ignored) {
            } finally {
                try {
                    retriever.release();
                } catch (Throwable ignored) {
                }
            }

            if (duration > 0L) {
                item.durationMs = duration;
                item.durationLoaded = true;
            }
            final Bitmap bitmap = frame;
            if (bitmap != null) thumbnails.put(path, bitmap);

            final long shownDuration = duration;
            main.post(() -> {
                if (!path.equals(holder.thumb.getTag())) return;
                if (bitmap != null) holder.thumb.setImageBitmap(bitmap);
                if (shownDuration > 0L) holder.meta.setText(meta(item));
            });
        });
    }

    private static String meta(RecordingItem item) {
        String size = humanSize(item.sizeBytes);
        return item.durationMs > 0L ? size + "  ·  " + clock(item.durationMs) : size;
    }

    private static String humanSize(long bytes) {
        if (bytes <= 0L) return "0 MB";
        double mb = bytes / (1024d * 1024d);
        if (mb >= 1024d) return String.format(Locale.US, "%.1f GB", mb / 1024d);
        if (mb >= 100d) return String.format(Locale.US, "%.0f MB", mb);
        return String.format(Locale.US, "%.1f MB", mb);
    }

    private static String clock(long millis) {
        long totalSeconds = Math.max(0L, millis / 1000L);
        long minutes = totalSeconds / 60L;
        long seconds = totalSeconds % 60L;
        return String.format(Locale.US, "%d:%02d", minutes, seconds);
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final ImageView thumb;
        final TextView title;
        final TextView meta;
        final ImageButton play;
        final ImageButton share;
        final ImageButton delete;

        Holder(@NonNull View view) {
            super(view);
            thumb = view.findViewById(R.id.rec_thumb);
            title = view.findViewById(R.id.rec_title);
            meta = view.findViewById(R.id.rec_meta);
            play = view.findViewById(R.id.rec_play);
            share = view.findViewById(R.id.rec_share);
            delete = view.findViewById(R.id.rec_delete);
        }
    }
}
