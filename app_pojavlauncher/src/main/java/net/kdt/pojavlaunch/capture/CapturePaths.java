package net.kdt.pojavlaunch.capture;

import android.content.Context;
import android.os.StatFs;

import net.kdt.pojavlaunch.Tools;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Single source of truth for where clips and screenshots live.
 *
 * <p>Both folders sit under the launcher storage root (external app storage on
 * API 29+, {@code /sdcard/games/Amethyst} below that), so nothing here needs a
 * runtime storage permission and the existing FileProvider already exposes it.
 */
public final class CapturePaths {
    /** Refuse to start a recording below this much free space (same rule as CS X). */
    public static final long MIN_FREE_BYTES = 157_286_400L; // 150 MB

    private CapturePaths() {}

    public static File root(Context context) {
        String configured = Tools.DIR_GAME_HOME;
        if (configured != null && !configured.isEmpty()) return new File(configured);
        File fallback = Tools.getPojavStorageRoot(context);
        if (fallback != null) return fallback;
        File external = context.getExternalFilesDir(null);
        return external != null ? external : context.getFilesDir();
    }

    public static File recordingsDir(Context context) {
        return ensure(new File(root(context), "recordings"));
    }

    public static File screenshotsDir(Context context) {
        return ensure(new File(root(context), "screenshots"));
    }

    public static File newRecording(Context context) {
        return new File(recordingsDir(context), "Zero_" + timestamp() + ".mp4");
    }

    public static File newScreenshot(Context context) {
        return new File(screenshotsDir(context), "Zero_" + timestamp() + ".png");
    }

    public static long usableBytes(Context context) {
        File dir = recordingsDir(context);
        try {
            StatFs stat = new StatFs(dir.getAbsolutePath());
            return stat.getAvailableBytes();
        } catch (Throwable ignored) {
            return dir.getUsableSpace();
        }
    }

    public static boolean hasRoomForRecording(Context context) {
        return usableBytes(context) >= MIN_FREE_BYTES;
    }

    private static File ensure(File dir) {
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    private static String timestamp() {
        return new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
    }
}
