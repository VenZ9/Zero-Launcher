package net.kdt.pojavlaunch.profiles;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.prefs.LauncherPreferences;
import net.kdt.pojavlaunch.utils.StorageStats;
import net.kdt.pojavlaunch.value.launcherprofiles.MinecraftProfile;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * View ordering for the Home instance list.
 *
 * <p>This never rewrites the persisted drag-and-drop order: it sorts the list
 * that Home displays, favorites still come first, and "Custom order" keeps the
 * classic behavior. Play counts are written at launch time.</p>
 */
public enum ProfileSortMode {
    CUSTOM("custom", "Custom order"),
    RECENT("recent", "Recently played"),
    MOST_PLAYED("most_played", "Most played"),
    LARGEST("largest", "Largest first"),
    NAME("name", "Name (A-Z)");

    public static final String PREF_KEY = "home_sort_mode";
    private static final String PLAY_COUNT_PREFIX = "play_count_";
    /** Session cache of instance sizes, keyed by profile key. */
    private static final Map<String, Long> sSizeCache = new ConcurrentHashMap<>();

    public final String id;
    public final String label;

    ProfileSortMode(String id, String label) {
        this.id = id;
        this.label = label;
    }

    @NonNull
    public static ProfileSortMode fromId(@Nullable String id) {
        if (id != null) {
            for (ProfileSortMode mode : values()) {
                if (mode.id.equals(id)) return mode;
            }
        }
        return CUSTOM;
    }

    @NonNull
    public static ProfileSortMode current() {
        SharedPreferences prefs = LauncherPreferences.DEFAULT_PREF;
        return prefs == null ? CUSTOM : fromId(prefs.getString(PREF_KEY, CUSTOM.id));
    }

    /** Bump the launch counter for a profile (called right before the JVM starts). */
    public static void recordLaunch(@Nullable Context context, @Nullable String profileKey) {
        if (context == null || profileKey == null || profileKey.isEmpty()) return;
        try {
            SharedPreferences prefs = LauncherPreferences.getPrefs(context);
            int count = prefs.getInt(PLAY_COUNT_PREFIX + profileKey, 0);
            // commit(): the launcher process is killed right after a launch.
            prefs.edit().putInt(PLAY_COUNT_PREFIX + profileKey, count + 1).commit();
        } catch (Throwable ignored) {}
    }

    private static int playCount(@Nullable Context context, String profileKey) {
        if (context == null) return 0;
        try {
            return LauncherPreferences.getPrefs(context).getInt(PLAY_COUNT_PREFIX + profileKey, 0);
        } catch (Throwable t) {
            return 0;
        }
    }

    /**
     * Sort the parallel key/profile lists in place. Runs off the UI thread (the
     * size walk is only performed for LARGEST and is cached afterwards).
     */
    public static void apply(@Nullable Context context, @NonNull List<String> keys,
                             @NonNull List<MinecraftProfile> profiles) {
        ProfileSortMode mode = current();
        if (mode == CUSTOM || keys.size() < 2) return;

        final int n = keys.size();
        final boolean[] favorite = new boolean[n];
        final long[] weight = new long[n];
        for (int i = 0; i < n; i++) {
            String key = keys.get(i);
            MinecraftProfile p = profiles.get(i);
            favorite[i] = p != null && p.favorite;
            switch (mode) {
                case RECENT:
                    weight[i] = parseLastUsed(p == null ? null : p.lastUsed);
                    break;
                case MOST_PLAYED:
                    weight[i] = playCount(context, key);
                    break;
                case LARGEST:
                    weight[i] = sizeOfProfile(context, key, p);
                    break;
                case NAME:
                default:
                    weight[i] = 0;
                    break;
            }
        }

        // Java has no comparator with parallel-array swaps, so sort index pairs.
        List<int[]> index = new ArrayList<>(n);
        for (int i = 0; i < n; i++) index.add(new int[]{i});
        index.sort((a, b) -> {
            int ia = a[0], ib = b[0];
            if (favorite[ia] != favorite[ib]) return favorite[ia] ? -1 : 1;
            if (mode == NAME) {
                String na = profiles.get(ia).name == null ? "" : profiles.get(ia).name;
                String nb = profiles.get(ib).name == null ? "" : profiles.get(ib).name;
                return na.compareToIgnoreCase(nb);
            }
            int cmp = Long.compare(weight[ib], weight[ia]); // descending
            return cmp != 0 ? cmp : Integer.compare(ia, ib); // stable
        });

        List<String> sortedKeys = new ArrayList<>(n);
        List<MinecraftProfile> sortedProfiles = new ArrayList<>(n);
        for (int[] idx : index) {
            sortedKeys.add(keys.get(idx[0]));
            sortedProfiles.add(profiles.get(idx[0]));
        }
        keys.clear(); keys.addAll(sortedKeys);
        profiles.clear(); profiles.addAll(sortedProfiles);
    }

    private static long parseLastUsed(@Nullable String lastUsed) {
        if (lastUsed == null) return 0;
        try {
            // ISO-ish timestamps sort correctly as strings; degrade to 0 when odd.
            return Long.parseLong(lastUsed.replaceAll("[^0-9]", ""));
        } catch (Throwable t) {
            return lastUsed.hashCode() & 0xffffffffL;
        }
    }

    private static long sizeOfProfile(@Nullable Context context, String key, @Nullable MinecraftProfile profile) {
        Long cached = sSizeCache.get(key);
        if (cached != null) return cached;
        // Never walk multi-GB instance trees on the main thread; use what is
        // cached and let the next background bind fill it in.
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) return 0;
        long size = 0;
        try {
            if (profile != null) {
                File dir = Tools.getGameDirPath(profile);
                size = StorageStats.sizeOf(dir);
            }
        } catch (Throwable ignored) {}
        sSizeCache.put(key, size);
        return size;
    }

    /** Drop cached sizes so the next Home bind recomputes them. */
    public static void invalidateSizes() {
        sSizeCache.clear();
    }
}
