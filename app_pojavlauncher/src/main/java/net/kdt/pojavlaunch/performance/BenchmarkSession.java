package net.kdt.pojavlaunch.performance;

import android.app.AlertDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.Logger;
import net.kdt.pojavlaunch.utils.FpsCounter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 60-second in-game benchmark.
 *
 * <p>Samples the real GL swap-boundary FPS every half second, then reports
 * average / 1% low / peak with a plain-language suggestion. Runs in the
 * {@code :game} process from the quick settings panel; the live FPS text of
 * that panel doubles as the progress display.</p>
 */
public final class BenchmarkSession {

    public static final long DURATION_MS = 60_000L;
    private static final long SAMPLE_MS = 500L;

    @Nullable private static BenchmarkSession sRunning;

    private final Context mContext;
    @Nullable private final TextView mStatus;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final List<Integer> mSamples = new ArrayList<>();
    private final long mStartMs = System.currentTimeMillis();

    private BenchmarkSession(@NonNull Context context, @Nullable TextView status) {
        this.mContext = context.getApplicationContext();
        this.mStatus = status;
    }

    /** Starts a run unless one is already in progress. */
    public static void start(@NonNull Context context, @Nullable TextView status) {
        if (sRunning != null) return;
        BenchmarkSession session = new BenchmarkSession(context, status);
        sRunning = session;
        Logger.appendToLog("Benchmark: started (" + (DURATION_MS / 1000) + "s)");
        session.mHandler.post(session.mSampleTask);
    }

    private final Runnable mSampleTask = new Runnable() {
        @Override
        public void run() {
            long elapsed = System.currentTimeMillis() - mStartMs;
            int fps = FpsCounter.getFps();
            // 0 = warming up, -1 = native not ready: skip rather than count.
            if (fps > 0) mSamples.add(fps);

            long remaining = Math.max(0, DURATION_MS - elapsed);
            if (remaining <= 0) {
                finish();
                return;
            }
            if (mStatus != null) {
                mStatus.setText(String.format(Locale.ROOT, "  %ds left · %s FPS",
                        (remaining + 999) / 1000, fps > 0 ? String.valueOf(fps) : "…"));
            }
            mHandler.postDelayed(this, SAMPLE_MS);
        }
    };

    private void finish() {
        sRunning = null;
        if (mStatus != null) mStatus.setText("  done");
        if (mSamples.isEmpty()) {
            new AlertDialog.Builder(mContext)
                    .setTitle("Benchmark")
                    .setMessage("No frames were captured. Start the benchmark while the game is running and visible.")
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
            return;
        }

        List<Integer> sorted = new ArrayList<>(mSamples);
        Collections.sort(sorted);
        long sum = 0;
        for (int sample : mSamples) sum += sample;
        int average = (int) (sum / mSamples.size());
        int peak = sorted.get(sorted.size() - 1);
        // 1% low: mean of the worst 1% of samples (at least the single worst).
        int worstCount = Math.max(1, sorted.size() / 100);
        long worstSum = 0;
        for (int i = 0; i < worstCount; i++) worstSum += sorted.get(i);
        int onePercentLow = (int) (worstSum / worstCount);

        String verdict;
        if (average < 25) {
            verdict = "Low frame rate. Lower render distance or resolution scale, or try MobileGlues / Zink.";
        } else if (onePercentLow < average / 2) {
            verdict = "Unstable: big frame spikes. Lower render distance or switch renderer for smoother gameplay.";
        } else if (average >= 55) {
            verdict = "Smooth. You have headroom: try a higher render distance or shaders.";
        } else {
            verdict = "Moderate. Capping the FPS or lowering resolution scale will make it feel steadier.";
        }

        String report = String.format(Locale.ROOT,
                "Average: %d FPS\n1%% low: %d FPS\nPeak: %d FPS\nSamples: %d\n\n%s",
                average, onePercentLow, peak, mSamples.size(), verdict);
        Logger.appendToLog("Benchmark result -> " + report.replace('\n', ' '));

        new AlertDialog.Builder(mContext)
                .setTitle("Benchmark result")
                .setMessage(report)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }
}
