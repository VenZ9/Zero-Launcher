package com.kdt;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Streaming log-line adapter (Phase 3 premium terminal).
 *
 * One row per log line; each arrival animates through the RecyclerView item
 * animator (fade + slide) for a premium line-by-line rhythm.
 *
 * Phase 3 additions:
 * - Raw buffer + filtered display list → live SEARCH without losing data
 * - Severity-tagged lines (info / warn / error / success / debug)
 * - Full-text snapshot for Copy / Export
 */
public class LogLineAdapter extends RecyclerView.Adapter<LogLineAdapter.LineVH> {

    public static final class LogLine {
        public final CharSequence text;   // tinted, for display
        public final String raw;          // untinted, for search/copy/export
        public LogLine(CharSequence text, String raw) {
            this.text = text;
            this.raw = raw != null ? raw : "";
        }
    }

    private static final int MAX_LINES = 2000;
    public static final int LEVEL_ALL = 0;
    public static final int LEVEL_WARN = 1;
    public static final int LEVEL_ERROR = 2;
    private final List<LogLine> mRaw = new ArrayList<>();
    private final List<LogLine> mVisible = new ArrayList<>();
    @Nullable private String mFilter;
    private int mLevelFilter = LEVEL_ALL;

    public void appendLine(LogLine line) {
        if (mRaw.size() >= MAX_LINES) {
            int remove = Math.min(200, mRaw.size());
            mRaw.subList(0, remove).clear();
            refilter();
            // Continue and append the newest event. The previous implementation
            // returned here and silently lost the line that triggered trimming.
        }
        mRaw.add(line);
        if (matches(line)) {
            mVisible.add(line);
            notifyItemInserted(mVisible.size() - 1);
        }
    }

    /** Replace the newest terminal row (used by CLI typing/spinner animation). */
    public void replaceLastLine(@NonNull LogLine line) {
        if (mRaw.isEmpty()) {
            appendLine(line);
            return;
        }
        mRaw.set(mRaw.size() - 1, line);
        if (mFilter == null && mLevelFilter == LEVEL_ALL && !mVisible.isEmpty()) {
            mVisible.set(mVisible.size() - 1, line);
            notifyItemChanged(mVisible.size() - 1, "terminal-frame");
        } else {
            refilter();
        }
    }

    public void setFilter(@Nullable String query) {
        String f = query == null || query.trim().isEmpty()
                ? null : query.trim().toLowerCase(Locale.US);
        if ((f == null && mFilter == null) || (f != null && f.equals(mFilter))) return;
        mFilter = f;
        refilter();
    }

    /** 0 = all, 1 = warnings and errors, 2 = errors only. */
    public void setLevelFilter(int level) {
        if (mLevelFilter == level) return;
        mLevelFilter = level;
        refilter();
    }

    public int getLevelFilter() {
        return mLevelFilter;
    }

    private void refilter() {
        mVisible.clear();
        if (mFilter == null) {
            mVisible.addAll(mRaw);
        } else {
            for (LogLine l : mRaw) if (matches(l)) mVisible.add(l);
        }
        notifyDataSetChanged();
    }

    private boolean matches(@NonNull LogLine l) {
        if (!matchesLevel(l)) return false;
        return mFilter == null || l.raw.toLowerCase(Locale.US).contains(mFilter);
    }

    private boolean matchesLevel(@NonNull LogLine l) {
        if (mLevelFilter == LEVEL_ALL) return true;
        String up = l.raw.toUpperCase(Locale.US);
        boolean error = up.contains("ERROR") || up.contains("EXCEPTION")
                || up.contains("FATAL") || up.contains("OUTOFMEMORY");
        if (mLevelFilter == LEVEL_ERROR) return error;
        return error || up.contains("WARN");
    }

    public void clear() {
        mRaw.clear();
        mVisible.clear();
        notifyDataSetChanged();
    }

    /** Every line in the session as one plain-text blob for copy/share. */
    @NonNull
    public String dumpText() {
        StringBuilder sb = new StringBuilder();
        for (LogLine l : mRaw) sb.append(l.raw).append('\n');
        return sb.toString();
    }

    public int rawCount() { return mRaw.size(); }
    public int visibleCount() { return mVisible.size(); }

    @NonNull
    @Override
    public LineVH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        TextView tv = (TextView) LayoutInflater.from(parent.getContext())
                .inflate(net.kdt.pojavlaunch.R.layout.item_log_line, parent, false);
        return new LineVH(tv);
    }

    @Override
    public void onBindViewHolder(@NonNull LineVH holder, int position) {
        holder.textView.setText(mVisible.get(position).text);
    }

    @Override
    public void onBindViewHolder(@NonNull LineVH holder, int position,
                                 @NonNull java.util.List<Object> payloads) {
        if (!payloads.isEmpty()) {
            holder.textView.setText(mVisible.get(position).text);
            return;
        }
        super.onBindViewHolder(holder, position, payloads);
    }

    @Override
    public int getItemCount() {
        return mVisible.size();
    }

    static class LineVH extends RecyclerView.ViewHolder {
        final TextView textView;
        LineVH(View itemView) {
            super(itemView);
            textView = (TextView) itemView;
        }
    }
}
