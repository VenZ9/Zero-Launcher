package net.kdt.pojavlaunch.performance;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Build;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Turns a resolved {@link PerformancePolicy} into JVM arguments cleanly and deterministically.
 */
public final class JvmPolicy {

    private static final long GB = 1024L * 1024L * 1024L;

    private JvmPolicy() {}

    /**
     * Hardware-derived heap ceiling used only when the profile did not provide its own -Xmx.
     * <pre>
     *   &lt; 4 GB  -&gt; 1024 MB
     *   4-6 GB   -&gt; 2048 MB
     *   6-8 GB   -&gt; 3072 MB
     *   &gt;= 8 GB -&gt; 4096 MB
     * </pre>
     */
    public static int smartHeapMb(long totalMemBytes) {
        if (totalMemBytes < 4L * GB) return 1024;
        if (totalMemBytes < 6L * GB) return 2048;
        if (totalMemBytes < 8L * GB) return 3072;
        return 4096;
    }

    public static int smartHeapMb(Context context) {
        return smartHeapMb(totalMemoryBytes(context));
    }

    /** G1 on Android 10+ (API 29); SerialGC on older devices. */
    public static String smartGcFlag(int sdkInt) {
        return sdkInt >= 29 ? "-XX:+UseG1GC" : "-XX:+UseSerialGC";
    }

    /**
     * Smart heap + GC defaults for devices that did not provide a custom -Xmx.
     * Returned as a list so the launch path can append it exactly like user args.
     */
    public static List<String> smartFlags(Context context) {
        List<String> out = new ArrayList<>(2);
        out.add("-Xmx" + smartHeapMb(context) + "M");
        out.add(smartGcFlag(Build.VERSION.SDK_INT));
        return Collections.unmodifiableList(out);
    }

    private static long totalMemoryBytes(Context context) {
        if (context == null) return 0L;
        try {
            ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return 0L;
            ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(info);
            return info.totalMem;
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    public static List<String> flagsFor(PerformancePolicy policy) {
        if (policy == null) return Collections.emptyList();
        List<String> out = new ArrayList<>();

        // Prevent tmpfs/fuse writes on every GC event on Android
        out.add("-XX:+PerfDisableSharedMem");

        switch (policy.gcPlan) {
            case ZGC_GEN:
                if (policy.javaMajorHint >= 17) {
                    out.add("-XX:+UseZGC");
                    if (policy.javaMajorHint >= 21) {
                        out.add("-XX:+ZGenerational");
                    }
                    out.add("-XX:ConcGCThreads=" + concThreads(policy));
                } else {
                    addG1LowPause(out, policy);
                }
                break;
            case PARALLEL:
                out.add("-XX:+UseParallelGC");
                out.add("-XX:ParallelGCThreads=" + gcThreads(policy, 4));
                out.add("-XX:MaxGCPauseMillis=" + Math.max(20, Math.min(200, policy.gcPauseMs)));
                break;
            case G1_LOW_PAUSE:
                addG1LowPause(out, policy);
                break;
            case G1_THROUGHPUT:
                out.add("-XX:+UseG1GC");
                out.add("-XX:MaxGCPauseMillis=" + Math.max(80, Math.min(200, Math.max(policy.gcPauseMs, 100))));
                out.add("-XX:ParallelGCThreads=" + gcThreads(policy, 4));
                out.add("-XX:ConcGCThreads=" + concThreads(policy));
                out.add("-XX:+ExplicitGCInvokesConcurrent");
                out.add("-XX:+ParallelRefProcEnabled");
                if (policy.stringDedup) out.add("-XX:+UseStringDeduplication");
                break;
            case ERGONOMIC:
            default:
                break;
        }

        if (policy.alwaysPreTouch) {
            out.add("-XX:+AlwaysPreTouch");
        }

        int requestedCodeCache = policy.codeCacheMb;
        if (requestedCodeCache > 0) {
            out.add("-XX:ReservedCodeCacheSize=" + requestedCodeCache + "m");
            out.add("-XX:+UseCodeCacheFlushing");
        } else if (policy.experimentalJvmFlags) {
            int autoCodeCache = codeCacheMb(policy);
            if (autoCodeCache > 0) {
                out.add("-XX:ReservedCodeCacheSize=" + autoCodeCache + "m");
                out.add("-XX:+UseCodeCacheFlushing");
            }
        }

        if (policy.experimentalJvmFlags && policy.mode == PerformanceMode.MAXIMUM && policy.game.isModern()
                && (policy.gcPlan == PerformancePolicy.GcPlan.G1_LOW_PAUSE
                || policy.gcPlan == PerformancePolicy.GcPlan.G1_THROUGHPUT)) {
            // G1NewSizePercent/G1MaxNewSizePercent are experimental flags: without
            // this unlock HotSpot refuses to start. MANAGED_JVM_PREFIXES purges any
            // user-supplied unlock first, so it must be emitted here.
            out.add("-XX:+UnlockExperimentalVMOptions");
            out.add("-XX:G1NewSizePercent=40");
            out.add("-XX:G1MaxNewSizePercent=60");
        }

        return Collections.unmodifiableList(out);
    }

    private static void addG1LowPause(List<String> out, PerformancePolicy policy) {
        out.add("-XX:+UseG1GC");
        out.add("-XX:MaxGCPauseMillis=" + Math.max(20, Math.min(200, policy.gcPauseMs)));
        out.add("-XX:ParallelGCThreads=" + gcThreads(policy, 4));
        out.add("-XX:ConcGCThreads=" + concThreads(policy));
        out.add("-XX:+ExplicitGCInvokesConcurrent");
        if (policy.stringDedup) out.add("-XX:+UseStringDeduplication");
    }

    private static int gcThreads(PerformancePolicy policy, int cap) {
        int cores = policy.device.cores;
        if (cores <= 2) return 1;
        return Math.max(2, Math.min(cap, cores / 2));
    }

    private static int concThreads(PerformancePolicy policy) {
        return policy.device.cores >= 8 ? 2 : 1;
    }

    private static int codeCacheMb(PerformancePolicy policy) {
        int total = policy.device.totalRamMb;
        if (total <= 0) return 0;
        int budget = (int) (total * 0.08f);
        if (policy.mode == PerformanceMode.MAXIMUM) budget = Math.max(budget, 192);
        else budget = Math.max(budget, 128);
        return Math.max(96, Math.min(256, budget));
    }
}
