package net.kdt.pojavlaunch.recordings;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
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

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Two-column grid of captured PNGs with open / share / delete per card. */
public class ScreenshotAdapter extends RecyclerView.Adapter<ScreenshotAdapter.Holder> {
    public interface Listener {
        void onOpen(ScreenshotItem item);
        void onShare(ScreenshotItem item);
        void onDelete(ScreenshotItem item);
    }

    private static final int THUMB_CACHE = 16;
    private static final int THUMB_WIDTH = 360;
    private static final ExecutorService EXECUTOR = Executors.newFixedThreadPool(2);

    private final List<ScreenshotItem> items = new ArrayList<>();
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> thumbnails = new LruCache<String, Bitmap>(THUMB_CACHE) {
        @Override
        protected int sizeOf(@NonNull String key, @NonNull Bitmap value) {
            return 1;
        }
    };

    public ScreenshotAdapter(Listener listener) {
        this.listener = listener;
        setHasStableIds(false);
    }

    public void submit(List<ScreenshotItem> newItems) {
        items.clear();
        items.addAll(newItems);
        notifyDataSetChanged();
    }

    public void remove(ScreenshotItem item) {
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
                .inflate(R.layout.item_screenshot, parent, false);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        ScreenshotItem item = items.get(position);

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

        holder.thumb.setOnClickListener(v -> listener.onOpen(item));
        holder.open.setOnClickListener(v -> listener.onOpen(item));
        holder.share.setOnClickListener(v -> listener.onShare(item));
        holder.delete.setOnClickListener(v -> listener.onDelete(item));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    private void loadThumbnail(Holder holder, ScreenshotItem item) {
        final String path = item.path();
        EXECUTOR.execute(() -> {
            Bitmap bitmap = decode(path);
            if (bitmap != null) thumbnails.put(path, bitmap);
            main.post(() -> {
                if (!path.equals(holder.thumb.getTag())) return;
                if (bitmap != null) holder.thumb.setImageBitmap(bitmap);
            });
        });
    }

    private static Bitmap decode(String path) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;

            int sample = 1;
            while (bounds.outWidth / (sample * 2) >= THUMB_WIDTH) sample *= 2;

            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            options.inPreferredConfig = Bitmap.Config.RGB_565;
            Bitmap decoded = BitmapFactory.decodeFile(path, options);
            if (decoded == null || decoded.getWidth() <= THUMB_WIDTH) return decoded;

            int height = Math.max(1,
                    Math.round(decoded.getHeight() * (THUMB_WIDTH / (float) decoded.getWidth())));
            Bitmap scaled = Bitmap.createScaledBitmap(decoded, THUMB_WIDTH, height, true);
            if (scaled != decoded) decoded.recycle();
            return scaled;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String meta(ScreenshotItem item) {
        String size = humanSize(item.sizeBytes);
        String date = new SimpleDateFormat("MMM d, HH:mm", Locale.US)
                .format(new Date(item.modifiedAt));
        return size + "  ·  " + date;
    }

    private static String humanSize(long bytes) {
        if (bytes <= 0L) return "0 MB";
        double mb = bytes / (1024d * 1024d);
        if (mb >= 1024d) return String.format(Locale.US, "%.1f GB", mb / 1024d);
        if (mb >= 100d) return String.format(Locale.US, "%.0f MB", mb);
        return String.format(Locale.US, "%.1f MB", mb);
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final ImageView thumb;
        final TextView title;
        final TextView meta;
        final ImageButton open;
        final ImageButton share;
        final ImageButton delete;

        Holder(@NonNull View view) {
            super(view);
            thumb = view.findViewById(R.id.shot_thumb);
            title = view.findViewById(R.id.shot_title);
            meta = view.findViewById(R.id.shot_meta);
            open = view.findViewById(R.id.shot_open);
            share = view.findViewById(R.id.shot_share);
            delete = view.findViewById(R.id.shot_delete);
        }
    }
}
