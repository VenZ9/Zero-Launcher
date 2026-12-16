package net.kdt.pojavlaunch.zero.x;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.Tools;

import org.json.JSONObject;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.channels.FileLock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

/**
 * Per-profile playtime, shared between the launcher process (session start)
 * and the game process (session end). File-backed with an OS file lock so the
 * two processes can never lose an update to a concurrent read-modify-write.
 */
public final class PlaytimeStore {
    private static final String FILE_NAME = "zero-x-playtime.json";
    private static final long MAX_SESSION_MS = 24L * 60 * 60 * 1000;

    private PlaytimeStore() {}

    @NonNull
    private static File storeFile() {
        return new File(Tools.DIR_GAME_HOME, FILE_NAME);
    }

    private interface Mutation<T> { T apply(JSONObject root) throws Exception; }

    private static <T> T mutate(@Nullable Context ctx, @NonNull Mutation<T> mutation, T fallback) {
        RandomAccessFile raf = null;
        FileLock lock = null;
        try {
            File file = storeFile();
            File parent = file.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory()) return fallback;
            raf = new RandomAccessFile(file, "rw");
            lock = raf.getChannel().lock();
            long len = raf.length();
            byte[] raw = new byte[(int) Math.min(len, 4 * 1024 * 1024)];
            raf.seek(0);
            raf.readFully(raw);
            JSONObject root = raw.length == 0 ? new JSONObject() : new JSONObject(new String(raw, "UTF-8"));
            T result = mutation.apply(root);
            byte[] out = root.toString(2).getBytes("UTF-8");
            raf.seek(0);
            raf.setLength(0);
            raf.write(out);
            invalidateCache();
            return result;
        } catch (Throwable t) {
            return fallback;
        } finally {
            try {
                if (lock != null) lock.release();
            } catch (Throwable ignored) {}
            try {
                if (raf != null) raf.close();
            } catch (Throwable ignored) {}
        }
    }

    /** Records the start of a session, closing any stale one first. */
    public static void markLaunch(@Nullable Context ctx, @Nullable String profileKey,
                                  @Nullable String displayName) {
        if (profileKey == null || profileKey.isEmpty()) return;
        mutate(ctx, root -> {
            closeSession(root);
            JSONObject session = new JSONObject();
            session.put("profile", profileKey);
            session.put("name", displayName == null ? profileKey : displayName);
            session.put("startMs", System.currentTimeMillis());
            root.put("session", session);
            return null;
        }, null);
    }

    /** Adds the running session (capped at 24 h) to the profile's total. */
    public static void markExit(@Nullable Context ctx) {
        mutate(ctx, root -> {
            closeSession(root);
            return null;
        }, null);
    }

    private static void closeSession(@NonNull JSONObject root) throws Exception {
        JSONObject session = root.optJSONObject("session");
        if (session == null) return;
        String key = session.optString("profile", "");
        long start = session.optLong("startMs", 0L);
        if (!key.isEmpty() && start > 0L) {
            long elapsed = Math.min(Math.max(0L, System.currentTimeMillis() - start), MAX_SESSION_MS);
            JSONObject profiles = root.optJSONObject("profiles");
            if (profiles == null) profiles = new JSONObject();
            JSONObject entry = profiles.optJSONObject(key);
            if (entry == null) entry = new JSONObject();
            entry.put("ms", entry.optLong("ms", 0L) + elapsed);
            entry.put("name", session.optString("name", key));
            entry.put("lastMs", elapsed);
            entry.put("lastEndMs", System.currentTimeMillis());
            profiles.put(key, entry);
            root.put("profiles", profiles);
        }
        root.remove("session");
    }

    /** @return total milliseconds for one profile, 0 when unknown. */
    public static long totalMs(@Nullable Context ctx, @Nullable String profileKey) {
        if (profileKey == null) return 0L;
        JSONObject root = cachedRoot();
        if (root == null) return 0L;
        JSONObject profiles = root.optJSONObject("profiles");
        JSONObject entry = profiles == null ? null : profiles.optJSONObject(profileKey);
        return entry == null ? 0L : entry.optLong("ms", 0L);
    }

    // Home cards ask for playtime on every bind: cache the parsed file and only
    // re-read when its mtime changes (another process wrote it).
    @Nullable private static JSONObject sCachedRoot;
    private static long sCachedStamp = -1L;

    @Nullable
    private static synchronized JSONObject cachedRoot() {
        try {
            File file = storeFile();
            long stamp = file.lastModified();
            if (sCachedRoot != null && stamp == sCachedStamp) return sCachedRoot;
            if (!file.isFile()) {
                sCachedRoot = new JSONObject();
                sCachedStamp = stamp;
                return sCachedRoot;
            }
            byte[] raw = new byte[(int) Math.min(file.length(), 4 * 1024 * 1024)];
            try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(file, "r")) {
                raf.readFully(raw);
            }
            sCachedRoot = new JSONObject(new String(raw, "UTF-8"));
            sCachedStamp = stamp;
            return sCachedRoot;
        } catch (Throwable t) {
            return null;
        }
    }

    private static synchronized void invalidateCache() {
        sCachedStamp = -1L;
    }

    @NonNull
    public static String summary(@Nullable Context ctx) {
        return mutate(ctx, root -> {
            JSONObject profiles = root.optJSONObject("profiles");
            if (profiles == null || profiles.length() == 0) return "No playtime recorded yet.";
            final JSONObject entries = profiles;
            List<String> keys = new ArrayList<>();
            Iterator<String> it = entries.keys();
            while (it.hasNext()) keys.add(it.next());
            Collections.sort(keys, (a, b) -> Long.compare(
                    entries.optJSONObject(b) == null ? 0 : entries.optJSONObject(b).optLong("ms", 0),
                    entries.optJSONObject(a) == null ? 0 : entries.optJSONObject(a).optLong("ms", 0)));
            StringBuilder sb = new StringBuilder();
            for (String key : keys) {
                JSONObject entry = entries.optJSONObject(key);
                if (entry == null) continue;
                sb.append(entry.optString("name", key))
                        .append("  ·  ").append(formatDuration(entry.optLong("ms", 0)))
                        .append('\n');
            }
            JSONObject session = root.optJSONObject("session");
            if (session != null) {
                sb.append("\nIn progress: ").append(session.optString("name", ""));
            }
            return sb.toString().trim();
        }, "No playtime recorded yet.");
    }

    @NonNull
    public static String formatDuration(long ms) {
        if (ms < 60_000L) return Math.max(1, ms / 1000L) + "s";
        long minutes = ms / 60_000L;
        if (minutes < 60) return minutes + "m";
        long hours = minutes / 60;
        long rest = minutes % 60;
        if (hours < 24) return String.format(Locale.US, "%dh %02dm", hours, rest);
        long days = hours / 24;
        return String.format(Locale.US, "%dd %02dh", days, hours % 24);
    }
}
