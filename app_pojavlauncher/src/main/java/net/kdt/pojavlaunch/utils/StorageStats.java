package net.kdt.pojavlaunch.utils;

import java.io.File;
import java.io.IOException;
import java.util.HashSet;
import java.util.Set;

/**
 * Recursive size / delete helpers used by the storage analyzer and the
 * per-profile size chip. Symlink-safe: directory walks track canonical paths
 * so a link loop cannot hang the background thread, and deletion never
 * recurses through a symlinked directory.
 */
public final class StorageStats {

    private StorageStats() {}

    /** Total size of a file or directory tree, in bytes. Never throws. */
    public static long sizeOf(File file) {
        return sizeOf(file, new HashSet<>());
    }

    private static long sizeOf(File file, Set<String> visitedDirs) {
        if (file == null || !file.exists()) return 0;
        try {
            if (file.isFile()) return file.length();
            String canonical = file.getCanonicalPath();
            if (!visitedDirs.add(canonical)) return 0; // symlink loop / duplicate
            File[] children = file.listFiles();
            if (children == null) return 0;
            long total = 0;
            for (File child : children) {
                if (child == null) continue;
                if (child.isDirectory()) total += sizeOf(child, visitedDirs);
                else total += child.length();
            }
            return total;
        } catch (IOException e) {
            return file.isFile() ? file.length() : 0;
        }
    }

    /**
     * Delete a file or directory tree. Returns true when everything is gone.
     * Does not follow symlinked directories.
     */
    public static boolean deleteRecursive(File file) {
        if (file == null || !file.exists()) return true;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    if (child == null) continue;
                    boolean realDir;
                    try {
                        realDir = child.isDirectory()
                                && child.getCanonicalPath().startsWith(file.getCanonicalPath() + File.separator);
                    } catch (IOException e) {
                        realDir = false;
                    }
                    if (realDir) deleteRecursive(child);
                    else child.delete(); // plain file or symlink: remove the link itself
                }
            }
        }
        return file.delete();
    }

    /** Delete only the children of a directory, keeping the directory itself. */
    public static void clearDirectory(File dir) {
        if (dir == null || !dir.isDirectory()) return;
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (child != null) deleteRecursive(child);
        }
    }
}
