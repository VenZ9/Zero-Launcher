package net.kdt.pojavlaunch.zero.core;

import androidx.annotation.NonNull;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Consolidated Android API-21-safe & JVM-safe file I/O helpers (avoids {@code java.nio.file.Files}
 * API 26+ requirement while remaining uniform across all Zero modules).
 */
public final class ZeroIo {

    private ZeroIo() {}

    @NonNull
    public static byte[] readAllBytes(@NonNull File file) throws IOException {
        try (FileInputStream in = new FileInputStream(file);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        }
    }

    @NonNull
    public static String readUtf8(@NonNull File file) throws IOException {
        return new String(readAllBytes(file), StandardCharsets.UTF_8);
    }

    public static void writeUtf8(@NonNull File file, @NonNull String content) throws IOException {
        ensureParent(file);
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        }
    }

    public static void copyFile(@NonNull File src, @NonNull File dst) throws IOException {
        ensureParent(dst);
        try (FileInputStream in = new FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
        }
    }

    public static void moveReplacing(@NonNull File src, @NonNull File dst) throws IOException {
        ensureParent(dst);
        if (dst.exists() && !dst.delete()) {
            throw new IOException("Cannot replace existing target file: " + dst);
        }
        if (src.renameTo(dst)) return;
        copyFile(src, dst);
        //noinspection ResultOfMethodCallIgnored
        src.delete();
    }

    public static void copyDirectory(@NonNull File src, @NonNull File dst) throws IOException {
        if (!src.isDirectory()) return;
        if (!dst.exists() && !dst.mkdirs() && !dst.isDirectory()) {
            throw new IOException("Cannot create destination directory: " + dst);
        }
        File[] children = src.listFiles();
        if (children == null) return;
        for (File child : children) {
            File target = new File(dst, child.getName());
            if (child.isDirectory()) copyDirectory(child, target);
            else if (child.isFile()) copyFile(child, target);
        }
    }

    public static void deleteRecursive(@NonNull File target) {
        if (target.isDirectory()) {
            File[] children = target.listFiles();
            if (children != null) {
                for (File child : children) deleteRecursive(child);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        target.delete();
    }

    private static void ensureParent(@NonNull File file) throws IOException {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory()) {
            throw new IOException("Unable to create parent directory: " + parent);
        }
    }
}
