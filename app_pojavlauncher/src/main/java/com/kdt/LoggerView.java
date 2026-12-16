package com.kdt;

import android.animation.ValueAnimator;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.text.Editable;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.constraintlayout.widget.ConstraintLayout;
import androidx.recyclerview.widget.DefaultItemAnimator;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import net.kdt.pojavlaunch.Logger;
import net.kdt.pojavlaunch.R;

import java.util.ArrayDeque;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * ZERO LAUNCHER // LIVE LOG.
 *
 * <p>A thin, branded console over {@link Logger}: real JVM/Minecraft output,
 * live search, manual scroll lock, copy/share/clear, and severity colouring.
 * When a fatal line arrives the stream stops auto-scrolling and the reason is
 * pinned above the bottom edge until the console is cleared.</p>
 */
public class LoggerView extends ConstraintLayout {
    private static final int COLOR_NORMAL = 0xFFA0A5B0;
    private static final int COLOR_ERROR = 0xFFEF4444;
    private static final int COLOR_WARN = 0xFFF59E0B;
    private static final int MAX_PENDING = 1200;
    private static final Pattern ANSI = Pattern.compile("\u001B\\[[;\\d]*m");
    private static final Pattern NON_ZERO_EXIT = Pattern.compile("EXIT CODE\\D*([1-9]\\d*)");

    private Logger.eventLogListener mLogListener;
    private Runnable mFlushRunnable;
    private RecyclerView mLogRecycler;
    private LogLineAdapter mAdapter;
    private LinearLayoutManager mLayoutManager;
    private TextView mCountText;
    private View mLiveDot;
    private TextView mScrollButton;
    private TextView mCrashBar;
    private EditText mSearch;
    private View mSearchClear;
    private DefaultItemAnimator mItemAnimator;
    private ValueAnimator mLivePulse;

    private final ArrayDeque<String> mPendingLines = new ArrayDeque<>();
    private boolean mFlushScheduled = false;
    private boolean mListening = false;
    private boolean mBackgroundCapture = false;
    private boolean mAutoScroll = true;
    private boolean mCrashed = false;
    private String mCrashReason;

    public LoggerView(@NonNull Context context) {
        this(context, null);
    }

    public LoggerView(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        inflate(getContext(), R.layout.view_logger, this);

        mLogRecycler = findViewById(R.id.content_log_recycler);
        mAdapter = new LogLineAdapter();
        mLayoutManager = new LinearLayoutManager(getContext());
        mLogRecycler.setLayoutManager(mLayoutManager);
        mLogRecycler.setAdapter(mAdapter);

        DefaultItemAnimator animator = new DefaultItemAnimator();
        animator.setAddDuration(120);
        animator.setChangeDuration(100);
        animator.setMoveDuration(160);
        animator.setRemoveDuration(120);
        animator.setSupportsChangeAnimations(false);
        mLogRecycler.setItemAnimator(animator);
        mItemAnimator = animator;

        mCountText = findViewById(R.id.log_count_text);
        mLiveDot = findViewById(R.id.log_live_dot);
        mScrollButton = findViewById(R.id.log_btn_scroll);
        mCrashBar = findViewById(R.id.log_crash_bar);
        mSearch = findViewById(R.id.log_search_input);
        mSearchClear = findViewById(R.id.log_search_clear);

        ImageButton cancel = findViewById(R.id.log_view_cancel);
        if (cancel != null) {
            cancel.setOnClickListener(v -> setVisibility(View.GONE));
        }

        TextView clear = findViewById(R.id.log_btn_clear);
        if (clear != null) {
            clear.setOnClickListener(v -> clearLogs());
        }

        TextView level = findViewById(R.id.log_btn_level);
        if (level != null) {
            level.setOnClickListener(v -> {
                int next = (mAdapter.getLevelFilter() + 1) % 3;
                mAdapter.setLevelFilter(next);
                level.setText(next == LogLineAdapter.LEVEL_ALL ? R.string.zero_log_level_all
                        : next == LogLineAdapter.LEVEL_WARN ? R.string.zero_log_level_warn
                        : R.string.zero_log_level_error);
                level.setTextColor(next == LogLineAdapter.LEVEL_ALL
                        ? 0xFFA0A5B0 : next == LogLineAdapter.LEVEL_WARN ? 0xFFF59E0B : 0xFFEF4444);
                updateStatus();
                if (mAutoScroll) scrollToEnd(false);
            });
        }

        TextView copy = findViewById(R.id.log_btn_copy);
        if (copy != null) {
            copy.setOnClickListener(v -> copyLogs());
        }

        TextView share = findViewById(R.id.log_btn_share);
        if (share != null) {
            share.setOnClickListener(v -> shareLogs());
        }

        if (mScrollButton != null) {
            mScrollButton.setOnClickListener(v -> {
                mAutoScroll = !mAutoScroll;
                updateScrollButton();
                if (mAutoScroll) scrollToEnd(false);
                updateStatus();
            });
        }

        if (mSearch != null) {
            mSearch.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}

                @Override
                public void afterTextChanged(Editable s) {
                    mAdapter.setFilter(s != null ? s.toString() : null);
                    if (mSearchClear != null) {
                        mSearchClear.setVisibility(
                                s != null && s.length() > 0 ? View.VISIBLE : View.GONE);
                    }
                    updateStatus();
                    if (mAutoScroll) scrollToEnd(false);
                }
            });
            mSearch.setOnEditorActionListener((v, actionId, event) -> {
                mSearch.clearFocus();
                hideKeyboard();
                return true;
            });
        }

        if (mSearchClear != null) {
            mSearchClear.setOnClickListener(v -> {
                if (mSearch != null) {
                    mSearch.setText("");
                    mSearch.clearFocus();
                }
                mAdapter.setFilter(null);
                hideKeyboard();
                updateStatus();
            });
        }

        mLogListener = text -> {
            if (text == null) return;
            synchronized (mPendingLines) {
                if (mPendingLines.size() >= MAX_PENDING) mPendingLines.poll();
                mPendingLines.add(text);
            }
            scheduleFlush();
        };
        mFlushRunnable = this::flushPending;

        updateScrollButton();
        updateStatus();
        updateLivePulse();
    }

    /**
     * Keep the live log attached even while the console is hidden. The
     * Java GUI launcher calls this before starting a .jar, because a crash
     * that happens before the user taps "View output" would otherwise only
     * reach latestlog.txt and the console would open completely blank.
     */
    public void beginBackgroundCapture() {
        mBackgroundCapture = true;
        updateListening();
    }

    @Override
    public void setVisibility(int visibility) {
        super.setVisibility(visibility);
        if (mAdapter == null) return;
        if (visibility == View.VISIBLE) {
            updateListening();
            updateStatus();
            if (mAutoScroll) scrollToEnd(false);
        } else {
            updateListening();
            clearForHide();
        }
        updateLivePulse();
    }

    @Override
    protected void onVisibilityChanged(@NonNull View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (changedView == this) {
            updateListening();
            updateLivePulse();
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        updateListening();
        updateLivePulse();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (mLogListener != null && mListening) {
            Logger.removeLogListener(mLogListener);
            mListening = false;
        }
        if (mLivePulse != null) {
            mLivePulse.cancel();
            mLivePulse = null;
        }
        if (mFlushRunnable != null) removeCallbacks(mFlushRunnable);
        mFlushScheduled = false;
        synchronized (mPendingLines) {
            mPendingLines.clear();
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        updateLivePulse();
    }

    private void updateListening() {
        if (mLogListener == null) return;
        boolean shouldListen = isAttachedToWindow()
                && (mBackgroundCapture || getVisibility() == View.VISIBLE);
        if (shouldListen == mListening) return;
        mListening = shouldListen;

        if (shouldListen) {
            Logger.addLogListener(mLogListener);
            updateStatus();
            if (mAutoScroll) scrollToEnd(false);
        } else {
            Logger.removeLogListener(mLogListener);
            if (mFlushRunnable != null) removeCallbacks(mFlushRunnable);
            mFlushScheduled = false;
            synchronized (mPendingLines) {
                mPendingLines.clear();
            }
        }
    }

    private void clearForHide() {
        if (mBackgroundCapture) {
            // Keep the captured history: the console is hidden but the JVM is
            // still running, and reopening it must show what happened meanwhile.
            updateStatus();
            return;
        }
        if (mFlushRunnable != null) removeCallbacks(mFlushRunnable);
        mFlushScheduled = false;
        synchronized (mPendingLines) {
            mPendingLines.clear();
        }
        mAdapter.clear();
        resetCrashState(true);
        updateStatus();
    }

    // ═══════════════════════ STREAM ═══════════════════════

    private void scheduleFlush() {
        if (mFlushRunnable == null) return;
        synchronized (mPendingLines) {
            if (mFlushScheduled) return;
            mFlushScheduled = true;
        }
        postDelayed(mFlushRunnable, 70);
    }

    private void flushPending() {
        if (!mListening) {
            synchronized (mPendingLines) {
                mFlushScheduled = false;
                mPendingLines.clear();
            }
            return;
        }

        String line;
        int appended = 0;
        for (;;) {
            synchronized (mPendingLines) {
                line = mPendingLines.poll();
                if (line == null) {
                    mFlushScheduled = false;
                    break;
                }
            }
            if (appendLine(line)) appended++;
        }

        if (appended > 0) {
            if (mItemAnimator != null) {
                mItemAnimator.setAddDuration(appended > 5 ? 60 : 120);
            }
            if (mAutoScroll) scrollToEnd(appended <= 2);
            updateStatus();
        }
    }

    private boolean appendLine(String raw) {
        if (raw == null) return false;
        String line = stripAnsi(raw).trim();
        if (line.isEmpty()) return false;

        if (isCrashLine(line)) {
            mCrashed = true;
            mCrashReason = line;
            mAutoScroll = false;
            updateScrollButton();
            showCrashBar();
            updateLivePulse();
        } else if (mCrashed && isCrashDetail(line)) {
            mCrashReason = line;
            showCrashBar();
        }

        mAdapter.appendLine(new LogLineAdapter.LogLine(colorizeLine(line), line));
        return true;
    }

    private static boolean isCrashLine(@NonNull String line) {
        String up = line.toUpperCase(Locale.US);
        return up.contains("FATAL")
                || up.contains("CRASH REPORT")
                || up.contains("A FATAL ERROR HAS BEEN DETECTED")
                || up.contains("UNCAUGHT EXCEPTION")
                || up.contains("EXCEPTION IN THREAD")
                || up.contains("OUTOFMEMORYERROR")
                || NON_ZERO_EXIT.matcher(up).find();
    }

    private static boolean isCrashDetail(@NonNull String line) {
        String up = line.toUpperCase(Locale.US);
        return up.contains("CAUSED BY:")
                || up.contains("OUTOFMEMORYERROR")
                || up.contains("UNSATISFIEDLINKERROR")
                || up.contains("MIXIN APPLY FAILED")
                || up.contains("EXCEPTION:");
    }

    private void showCrashBar() {
        if (mCrashBar == null) return;
        String reason = mCrashReason != null
                ? mCrashReason
                : getContext().getString(R.string.zero_log_crash_unknown);
        reason = reason.replace('\n', ' ').replace('\r', ' ').trim();
        if (reason.length() > 280) reason = reason.substring(0, 280) + "…";
        mCrashBar.setText(getContext().getString(R.string.zero_log_crash, reason));
        mCrashBar.setVisibility(View.VISIBLE);
    }

    private void resetCrashState(boolean resumeAutoScroll) {
        mCrashed = false;
        mCrashReason = null;
        if (mCrashBar != null) {
            mCrashBar.setText("");
            mCrashBar.setVisibility(View.GONE);
        }
        if (resumeAutoScroll) mAutoScroll = true;
        updateScrollButton();
        updateLivePulse();
    }

    // ═══════════════════════ ACTIONS ═══════════════════════

    private void clearLogs() {
        mAdapter.clear();
        resetCrashState(true);
        updateStatus();
    }

    private void copyLogs() {
        String text = mAdapter.dumpText();
        if (text.trim().isEmpty()) {
            Toast.makeText(getContext(), R.string.cs_log_empty, Toast.LENGTH_SHORT).show();
            return;
        }
        ClipboardManager clipboard =
                (ClipboardManager) getContext().getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("Zero Launcher X game log", text));
        }
        Toast.makeText(getContext(), R.string.cs_log_copied, Toast.LENGTH_SHORT).show();
    }

    private void shareLogs() {
        String text = mAdapter.dumpText();
        if (text.trim().isEmpty()) {
            Toast.makeText(getContext(), R.string.cs_log_empty, Toast.LENGTH_SHORT).show();
            return;
        }
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/plain");
        send.putExtra(Intent.EXTRA_SUBJECT, "Zero Launcher X — Game Log");
        send.putExtra(Intent.EXTRA_TEXT, text);
        try {
            getContext().startActivity(Intent.createChooser(
                    send, getContext().getString(R.string.zero_log_share)));
        } catch (Exception ignored) {
        }
    }

    private void updateStatus() {
        if (mCountText == null || mAdapter == null) return;
        int raw = mAdapter.rawCount();
        int visible = mAdapter.visibleCount();
        String state = mCrashed ? "CRASHED" : (mAutoScroll ? "LIVE" : "PAUSED");
        String counts = visible == raw
                ? raw + " lines"
                : visible + "/" + raw + " lines";
        mCountText.setText(counts + " • " + state);
    }

    private void updateScrollButton() {
        if (mScrollButton == null) return;
        mScrollButton.setTextColor(mAutoScroll ? 0xFFFFFFFF : 0xFF71717A);
        mScrollButton.setAlpha(mAutoScroll ? 1f : 0.55f);
    }

    private void updateLivePulse() {
        if (mLiveDot == null) return;
        boolean live = mListening
                && !mCrashed
                && getVisibility() == View.VISIBLE
                && isAttachedToWindow();

        if (live) {
            if (mLivePulse != null && mLivePulse.isRunning()) return;
            ValueAnimator pulse = ValueAnimator.ofFloat(1f, 0.35f);
            pulse.setDuration(900);
            pulse.setRepeatCount(ValueAnimator.INFINITE);
            pulse.setRepeatMode(ValueAnimator.REVERSE);
            pulse.setInterpolator(new AccelerateDecelerateInterpolator());
            pulse.addUpdateListener(a -> {
                if (mLiveDot != null) mLiveDot.setAlpha((float) a.getAnimatedValue());
            });
            mLivePulse = pulse;
            pulse.start();
            return;
        }

        if (mLivePulse != null) {
            mLivePulse.cancel();
            mLivePulse = null;
        }
        mLiveDot.setAlpha(1f);
    }

    private void scrollToEnd(boolean smooth) {
        int last = mAdapter == null ? -1 : mAdapter.getItemCount() - 1;
        if (last < 0) return;
        if (!smooth) {
            mLogRecycler.scrollToPosition(last);
            return;
        }
        int first = mLayoutManager.findFirstVisibleItemPosition();
        int distance = first == RecyclerView.NO_POSITION
                ? Integer.MAX_VALUE
                : last - first;
        if (distance > 6) {
            mLogRecycler.scrollToPosition(last);
        } else {
            mLogRecycler.smoothScrollToPosition(last);
        }
    }

    private void hideKeyboard() {
        try {
            InputMethodManager imm = (InputMethodManager)
                    getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(getWindowToken(), 0);
        } catch (Throwable ignored) {
        }
    }

    private static String stripAnsi(@NonNull String text) {
        return ANSI.matcher(text).replaceAll("");
    }

    /** Error → #EF4444, warning → #F59E0B, everything else → #A0A5B0. */
    private static CharSequence colorizeLine(@NonNull String line) {
        String up = line.toUpperCase(Locale.US);
        int color = COLOR_NORMAL;
        if (up.contains("[ERROR]")
                || up.contains("EXCEPTION")
                || up.contains("FATAL")
                || up.contains("CRASH")) {
            color = COLOR_ERROR;
        } else if (up.contains("WARN")) {
            color = COLOR_WARN;
        }

        SpannableString styled = new SpannableString(line);
        styled.setSpan(new ForegroundColorSpan(color), 0, styled.length(),
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        return styled;
    }
}
