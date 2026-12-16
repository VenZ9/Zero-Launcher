package net.kdt.pojavlaunch.utils;

import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.io.IOException;
import java.util.Locale;

/**
 * Preflight storage check for installs and large downloads.
 *
 * <p>Running out of space half-way through a Minecraft install leaves a
 * half-written version directory that fails in confusing ways later, so the
 * big operations ask first and fail with a readable message instead.</p>
 */
public final class DiskSpaceGuard {

    /** Headroom kept free on top of the requested size (temp copies, logs, savings). */
    private static final long SAFETY_MARGIN_BYTES = 192L * 1024 * 1024;

    private DiskSpaceGuard() {}

    /**
     * Throws when {@code targetDir} does not have room for {@code requiredBytes}.
     * The directory is created when missing so free space is measured on the
     * volume that will actually hold the files.
     */
    public static void ensureFreeSpace(@Nullable File targetDir, long requiredBytes,
                                       @NonNull String what) throws IOException {
        if (targetDir == null) return;
        try {
            if (!targetDir.exists() && !targetDir.mkdirs() && !targetDir.isDirectory()) {
                throw new IOException("Cannot create " + targetDir.getAbsolutePath());
            }
        } catch (SecurityException e) {
            throw new IOException("Cannot access " + targetDir.getAbsolutePath(), e);
        }
        long free = targetDir.getUsableSpace();
        long needed = Math.max(0, requiredBytes) + SAFETY_MARGIN_BYTES;
        if (free > 0 && free < needed) {
            String message = String.format(Locale.ROOT,
                    "Not enough storage to install %s: about %s needed, only %s free. "
                            + "Free up space and try again.",
                    what, humanBytes(needed), humanBytes(free));
            Log.w("DiskSpaceGuard", message);
            throw new IOException(message);
        }
    }

    public static String humanBytes(long bytes) {
        if (bytes >= 1024L * 1024 * 1024) {
            return String.format(Locale.ROOT, "%.1f GB", bytes / (1024.0 * 1024 * 1024));
        }
        if (bytes >= 1024L * 1024) {
            return String.format(Locale.ROOT, "%.0f MB", bytes / (1024.0 * 1024));
        }
        return String.format(Locale.ROOT, "%.0f KB", bytes / 1024.0);
    }
}
