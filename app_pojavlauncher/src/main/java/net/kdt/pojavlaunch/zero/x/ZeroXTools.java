package net.kdt.pojavlaunch.zero.x;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;

import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.multirt.MultiRTUtils;
import net.kdt.pojavlaunch.multirt.Runtime;
import net.kdt.pojavlaunch.prefs.LauncherPreferences;
import net.kdt.pojavlaunch.utils.JREUtils;
import net.kdt.pojavlaunch.value.launcherprofiles.LauncherProfiles;
import net.kdt.pojavlaunch.value.launcherprofiles.MinecraftProfile;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Self-contained utilities behind the Zero X toolkit: diagnostics, backups,
 * exports and cleanups. Every method is callable off the UI thread and never
 * touches global ProgressLayout state, so a failed tool cannot wedge a launch.
 */
public final class ZeroXTools {
    private ZeroXTools() {}

    public static final String SETTINGS_PREFS = "zero_launcher_settings";
    private static final String BACKUP_DIR_NAME = "zero-x-backups";

    /** User-facing release notes for the X edition. */
    public static final String CHANGELOG =
            "Zero Launcher X 2.0.0\n\n"
            + "NEW\n"
            + "• New Zero X identity: the Zero gateway mark with an Electric Violet X\n"
            + "• Screenshot modes: game F2, clean frame, or full screen with controls\n"
            + "• Crash screen can disable the suspected mod in one tap\n"
            + "• Flight Check now warns about mixed mod loaders, missing Fabric API\n"
            + "  and Sodium/Iris on GL4ES or LTW\n"
            + "• Zero X Toolkit: device report, renderer and runtime health checks,\n"
            + "  crash bundles, world and profile backups, settings export/import,\n"
            + "  mods list export and old-log cleanup\n\n"
            + "FIXED\n"
            + "• Zero Sync pairing PIN could be skipped; plaintext responses were trusted\n"
            + "• Zip-slip in world and modpack extraction\n"
            + "• Several native memory-safety crashes (ring buffer, nsbypass, stdio)\n"
            + "• Download resume corruption and swallowed download errors\n"
            + "• Screen recording could lose its opening frames or crash on stop\n"
            + "• Profile, settings and icon-cache edge cases across processes\n";

    // ─────────────────────────── basics ───────────────────────────

    @NonNull
    public static File backupsDir() {
        File dir = new File(Tools.DIR_GAME_HOME, BACKUP_DIR_NAME);
        //noinspection ResultOfMethodCallIgnored
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    @NonNull
    private static String stamp() {
        return new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
    }

    private static void copy(@NonNull File src, @NonNull File dst) throws IOException {
        File parent = dst.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory()) {
            throw new IOException("Cannot create " + parent);
        }
        try (InputStream in = new FileInputStream(src);
             OutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        }
    }

    @NonNull
    public static String readText(@NonNull File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            byte[] buf = new byte[(int) Math.max(0, Math.min(file.length(), 8 * 1024 * 1024))];
            int off = 0, n;
            while (off < buf.length && (n = in.read(buf, off, buf.length - off)) > 0) off += n;
            return new String(buf, 0, off, StandardCharsets.UTF_8);
        }
    }

    public static void writeText(@NonNull File file, @NonNull String text) throws IOException {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory()) {
            throw new IOException("Cannot create " + parent);
        }
        try (OutputStream out = new FileOutputStream(file)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    /** Saves text as a file in the backup dir and returns it. */
    @NonNull
    public static File exportText(@NonNull String prefix, @NonNull String extension,
                                  @NonNull String text) throws IOException {
        File out = new File(backupsDir(), prefix + "-" + stamp() + extension);
        writeText(out, text);
        return out;
    }

    @NonNull
    public static List<File> listBackups(@NonNull String prefix, @NonNull String extension) {
        File[] files = backupsDir().listFiles((d, n) -> n.startsWith(prefix) && n.endsWith(extension));
        List<File> out = files == null ? new ArrayList<>() : new ArrayList<>(Arrays.asList(files));
        Collections.sort(out, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        return out;
    }

    // ─────────────────────── launcher profiles ───────────────────────

    @NonNull
    public static File backupLauncherProfiles() throws IOException {
        File src = new File(Tools.DIR_GAME_NEW, "launcher_profiles.json");
        if (!src.isFile()) throw new IOException("launcher_profiles.json not found");
        File dst = new File(backupsDir(), "launcher_profiles-" + stamp() + ".json");
        copy(src, dst);
        return dst;
    }

    /** Restores a backup and keeps a safety copy of the file it replaces. */
    public static void restoreLauncherProfiles(@NonNull File backup) throws IOException {
        if (!backup.isFile()) throw new IOException("Backup file no longer exists");
        File dst = new File(Tools.DIR_GAME_NEW, "launcher_profiles.json");
        if (dst.isFile()) {
            copy(dst, new File(backupsDir(), "launcher_profiles-before-restore-" + stamp() + ".json"));
        }
        copy(backup, dst);
        LauncherProfiles.load();
    }

    // ───────────────────────── launcher settings ─────────────────────────

    @NonNull
    public static File exportSettings(@NonNull Context ctx) throws Exception {
        SharedPreferences prefs = ctx.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE);
        JSONObject json = new JSONObject();
        for (Map.Entry<String, ?> e : prefs.getAll().entrySet()) {
            Object v = e.getValue();
            if (v instanceof Set) {
                org.json.JSONArray arr = new org.json.JSONArray();
                for (Object o : (Set<?>) v) arr.put(o);
                json.put(e.getKey(), arr);
            } else {
                json.put(e.getKey(), v);
            }
        }
        return exportText("settings", ".json", json.toString(2));
    }

    /** @return number of settings applied. */
    public static int importSettings(@NonNull Context ctx, @NonNull File file) throws Exception {
        JSONObject json = new JSONObject(readText(file));
        SharedPreferences.Editor editor = ctx.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE).edit();
        int applied = 0;
        Iterator<String> keys = json.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            Object value = json.get(key);
            if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
            else if (value instanceof Integer) editor.putInt(key, (Integer) value);
            else if (value instanceof Long) editor.putLong(key, (Long) value);
            else if (value instanceof Double) editor.putFloat(key, (float) (double) (Double) value);
            else if (value instanceof String) editor.putString(key, (String) value);
            else if (value instanceof org.json.JSONArray) {
                org.json.JSONArray arr = (org.json.JSONArray) value;
                Set<String> set = new java.util.HashSet<>();
                for (int i = 0; i < arr.length(); i++) set.add(arr.getString(i));
                editor.putStringSet(key, set);
            } else continue;
            applied++;
        }
        editor.commit();
        LauncherPreferences.loadPreferences(ctx);
        return applied;
    }

    // ───────────────────────── diagnostics ─────────────────────────

    @NonNull
    public static String deviceReport(@NonNull Context ctx) {
        StringBuilder sb = new StringBuilder();
        sb.append("Zero Launcher X ").append(net.kdt.pojavlaunch.BuildConfig.VERSION_NAME).append('\n');
        sb.append("Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n');
        sb.append("Android: ").append(Build.VERSION.RELEASE)
                .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
        sb.append("ABI: ").append(android.os.Build.SUPPORTED_ABIS.length > 0
                ? android.os.Build.SUPPORTED_ABIS[0] : "unknown").append('\n');
        sb.append("RAM: ").append(Tools.getTotalDeviceMemory(ctx)).append(" MB total, ")
                .append(Tools.getFreeDeviceMemory(ctx)).append(" MB available\n");
        try {
            StatFs stat = new StatFs(Tools.DIR_GAME_HOME);
            long free = stat.getAvailableBytes();
            long total = stat.getTotalBytes();
            sb.append("Storage: ").append(mb(free)).append(" MB free of ")
                    .append(mb(total)).append(" MB\n");
        } catch (Throwable ignored) {
        }
        try {
            String renderer = JREUtils.getGpuRendererString();
            sb.append("GPU: ").append(renderer == null ? "unavailable" : renderer).append('\n');
        } catch (Throwable ignored) {
        }
        sb.append("Renderer setting: ").append(LauncherPreferences.PREF_DEFAULT_RENDERER).append('\n');
        sb.append("Game dir: ").append(Tools.DIR_GAME_NEW).append('\n');
        return sb.toString();
    }

    private static long mb(long bytes) {
        return bytes / (1024L * 1024L);
    }

    @NonNull
    public static String rendererReport(@NonNull Context ctx) {
        StringBuilder sb = new StringBuilder();
        String renderer = LauncherPreferences.PREF_DEFAULT_RENDERER;
        sb.append("Configured renderer: ").append(renderer).append('\n');
        try {
            String gpu = JREUtils.getGpuRendererString();
            sb.append("Detected GPU: ").append(gpu == null ? "unavailable" : gpu).append('\n');
        } catch (Throwable ignored) {
        }
        try {
            sb.append("Device compatible: ")
                    .append(Tools.checkRendererCompatible(ctx, renderer) ? "yes" : "NO")
                    .append('\n');
        } catch (Throwable t) {
            sb.append("Compatibility probe failed: ").append(t.getMessage()).append('\n');
        }
        sb.append("Vulkan hardware: ").append(Tools.checkVulkanSupport(ctx.getPackageManager()) ? "yes" : "no").append('\n');
        sb.append("\nTip: MobileGlues is the safest choice for Adreno/Mali; Zink needs Vulkan.\n");
        return sb.toString();
    }

    @NonNull
    public static String runtimeReport() {
        StringBuilder sb = new StringBuilder();
        List<Runtime> runtimes = MultiRTUtils.getInstalledRuntimes();
        if (runtimes.isEmpty()) return "No Java runtimes installed.\n";
        for (Runtime r : runtimes) {
            if (r == null) continue;
            boolean healthy = false;
            try {
                File dir = new File(Tools.MULTIRT_HOME, r.name);
                File java = dir == null ? null : new File(dir, "bin/java");
                healthy = java != null && java.isFile();
            } catch (Throwable ignored) {
            }
            sb.append(r.name)
                    .append("  ·  Java ").append(r.javaVersion)
                    .append("  ·  ").append(r.arch == null ? "" : r.arch)
                    .append(healthy ? "  ·  OK" : "  ·  BROKEN (missing bin/java)")
                    .append('\n');
        }
        return sb.toString();
    }

    @NonNull
    public static String modsListReport(@NonNull Context ctx) {
        StringBuilder sb = new StringBuilder();
        LauncherProfiles.load();
        if (LauncherProfiles.mainProfileJson == null || LauncherProfiles.mainProfileJson.profiles == null) {
            return "No profiles.";
        }
        for (Map.Entry<String, MinecraftProfile> e : LauncherProfiles.mainProfileJson.profiles.entrySet()) {
            MinecraftProfile p = e.getValue();
            if (p == null) continue;
            sb.append("== ").append(p.name == null ? e.getKey() : p.name).append(" ==").append('\n');
            File gameDir = null;
            try {
                gameDir = Tools.getGameDirPath(p);
            } catch (Throwable ignored) {
            }
            File modsDir = gameDir == null ? null : new File(gameDir, "mods");
            File[] jars = modsDir == null ? null : modsDir.listFiles(
                    (d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".jar")
                            || n.toLowerCase(Locale.ROOT).endsWith(".jar.disabled"));
            if (jars == null || jars.length == 0) {
                sb.append("  (no mods)\n");
            } else {
                Arrays.sort(jars, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
                for (File jar : jars) sb.append("  ").append(jar.getName()).append('\n');
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    // ───────────────────────── cleanup ─────────────────────────

    /** Deletes logs and crash reports older than the given age. @return files deleted. */
    public static int deleteOldLogs(long olderThanMs) {
        long cutoff = System.currentTimeMillis() - olderThanMs;
        int deleted = 0;
        List<File> roots = new ArrayList<>();
        roots.add(new File(Tools.DIR_GAME_HOME, "logs"));
        roots.add(new File(Tools.DIR_GAME_HOME, "crash-reports"));
        roots.add(new File(Tools.DIR_GAME_NEW, "logs"));
        roots.add(new File(Tools.DIR_GAME_NEW, "crash-reports"));
        for (File root : roots) {
            deleted += deleteOldFiles(root, cutoff, 0);
        }
        for (String name : new String[]{Tools.LATEST_LOG_NAME, Tools.LAST_CRASH_LOG_NAME}) {
            File f = new File(Tools.DIR_GAME_HOME, name);
            if (f.isFile() && f.lastModified() < cutoff) {
                //noinspection ResultOfMethodCallIgnored
                if (f.delete()) deleted++;
            }
        }
        return deleted;
    }

    private static int deleteOldFiles(@NonNull File f, long cutoff, int depth) {
        if (depth > 32) return 0;
        if (f.isFile()) {
            if (f.lastModified() < cutoff) {
                //noinspection ResultOfMethodCallIgnored
                return f.delete() ? 1 : 0;
            }
            return 0;
        }
        File[] kids = f.listFiles();
        if (kids == null) return 0;
        int deleted = 0;
        for (File kid : kids) deleted += deleteOldFiles(kid, cutoff, depth + 1);
        return deleted;
    }

    // ─────────────────────── profile & controls ───────────────────────

    /** Disables every mod jar in the active instance (Safe Mode). @return jars disabled. */
    public static int disableAllMods(@Nullable MinecraftProfile profile) {
        if (profile == null) return 0;
        try {
            File gameDir = Tools.getGameDirPath(profile);
            File modsDir = new File(gameDir, "mods");
            File[] jars = modsDir.listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".jar"));
            if (jars == null) return 0;
            int disabled = 0;
            for (File jar : jars) {
                if (jar.renameTo(new File(jar.getParentFile(), jar.getName() + ".disabled"))) disabled++;
            }
            return disabled;
        } catch (Throwable t) {
            return 0;
        }
    }

    /** Re-enables every previously disabled mod jar. @return jars enabled. */
    public static int enableAllMods(@Nullable MinecraftProfile profile) {
        if (profile == null) return 0;
        try {
            File gameDir = Tools.getGameDirPath(profile);
            File modsDir = new File(gameDir, "mods");
            File[] jars = modsDir.listFiles(
                    (d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".jar.disabled"));
            if (jars == null) return 0;
            int enabled = 0;
            for (File jar : jars) {
                String name = jar.getName();
                File target = new File(jar.getParentFile(), name.substring(0, name.length() - ".disabled".length()));
                if (!target.exists() && jar.renameTo(target)) enabled++;
            }
            return enabled;
        } catch (Throwable t) {
            return 0;
        }
    }

    /**
     * Applies one of the two shipped control layouts. The current
     * default layout is backed up first, so users can go back.
     *
     * @param bedrock true for Minecraft Bedrock-style touch controls,
     *                false for the stock MJ launcher controls
     */
    @NonNull
    public static String applyControlPreset(@NonNull Context ctx, boolean bedrock) throws Exception {
        File current = new File(Tools.CTRLMAP_PATH, "default.json");
        if (current.isFile()) {
            copy(current, new File(backupsDir(), "default-controls-" + stamp() + ".json"));
        }
        Tools.copyAssetFile(ctx, bedrock ? "bedrock.json" : "default.json",
                Tools.CTRLMAP_PATH, true);
        return "Applied " + (bedrock
                ? "Minecraft Bedrock touch controls"
                : "MJ launcher controls")
                + ".\n\nReopen the game to reload the layout.\nThe previous layout is in "
                + backupsDir().getName() + "/.";
    }

    @NonNull
    public static String resetControlLayout(@NonNull Context ctx) throws Exception {
        Tools.copyAssetFile(ctx, "default.json", Tools.CTRLMAP_PATH, true);
        return "Default control layout restored.\nReopen the game to reload it.";
    }

    @NonNull
    public static String duplicateActiveProfile(@NonNull Context ctx) throws Exception {
        LauncherProfiles.load();
        if (LauncherProfiles.mainProfileJson == null || LauncherProfiles.mainProfileJson.profiles == null) {
            throw new Exception("No profiles loaded");
        }
        String key = LauncherPreferences.DEFAULT_PREF == null ? null
                : LauncherPreferences.DEFAULT_PREF.getString(LauncherPreferences.PREF_KEY_CURRENT_PROFILE, null);
        MinecraftProfile original = key == null ? null : LauncherProfiles.mainProfileJson.profiles.get(key);
        if (original == null) throw new Exception("No active profile");
        MinecraftProfile copy = new MinecraftProfile(original);
        copy.name = (original.name == null ? "Profile" : original.name) + " Copy";
        String newKey = java.util.UUID.randomUUID().toString();
        LauncherProfiles.mainProfileJson.profiles.put(newKey, copy);
        LauncherProfiles.write();
        return "Created \"" + copy.name + "\".\nIt shares the game folder until you change it in the editor.";
    }

    @NonNull
    public static String repairLauncherProfiles(@NonNull Context ctx) {
        try {
            LauncherProfiles.load();
            LauncherProfiles.write();
            int count = LauncherProfiles.mainProfileJson == null
                    || LauncherProfiles.mainProfileJson.profiles == null
                    ? 0 : LauncherProfiles.mainProfileJson.profiles.size();
            return "Profiles file parsed, invalid entries dropped and rewritten.\n"
                    + count + " valid profile(s) remain.";
        } catch (Throwable t) {
            return "Repair failed: " + t.getMessage();
        }
    }

    @NonNull
    public static String serversReport(@NonNull Context ctx) {
        String key = LauncherPreferences.DEFAULT_PREF == null ? null
                : LauncherPreferences.DEFAULT_PREF.getString(LauncherPreferences.PREF_KEY_CURRENT_PROFILE, null);
        List<net.kdt.pojavlaunch.servers.ServerEntry> servers =
                net.kdt.pojavlaunch.servers.ServerStore.load(ctx, key);
        if (servers.isEmpty()) return "No servers saved for this profile.";
        StringBuilder sb = new StringBuilder();
        for (net.kdt.pojavlaunch.servers.ServerEntry server : servers) {
            if (server == null) continue;
            sb.append(server.name == null ? server.address : server.name)
                    .append("  ·  ").append(server.address).append('\n');
        }
        return sb.toString().trim();
    }

    @NonNull
    public static String resetTutorial(@NonNull Context ctx) {
        ctx.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE).edit()
                .remove("tutorial.home.completed").commit();
        return "Home tutorial reset - it will show again on the next Home visit.";
    }

    @NonNull
    public static String clearDismissedAnnouncements(@NonNull Context ctx) {
        ctx.getSharedPreferences("firebase_sync", Context.MODE_PRIVATE).edit()
                .remove("seen_announcements")
                .remove("seen_notifications")
                .apply();
        return "Dismissed announcements and notifications cleared.\nRestart the launcher to see them again.";
    }

    /** Posts a real notification so the user can verify the permission/channel setup. */
    @NonNull
    public static String testNotification(@NonNull Context ctx) {
        try {
            if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(
                    android.Manifest.permission.POST_NOTIFICATIONS)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                return "Notification permission is not granted.\nGrant it in Android settings first.";
            }
            android.app.NotificationManager nm =
                    (android.app.NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return "Notification service unavailable";
            String channelId = "zero_x_checks";
            if (Build.VERSION.SDK_INT >= 26) {
                android.app.NotificationChannel channel = new android.app.NotificationChannel(
                        channelId, "Zero X checks", android.app.NotificationManager.IMPORTANCE_DEFAULT);
                nm.createNotificationChannel(channel);
            }
            android.app.Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                    ? new android.app.Notification.Builder(ctx, channelId)
                    : new android.app.Notification.Builder(ctx);
            builder.setSmallIcon(net.kdt.pojavlaunch.R.drawable.ic_zero_launcher_monochrome)
                    .setContentTitle("Zero Launcher X")
                    .setContentText("Notifications are working on this device.")
                    .setAutoCancel(true);
            nm.notify(4242, builder.build());
            return "Test notification posted.";
        } catch (Throwable t) {
            return "Could not post a notification: " + t.getMessage();
        }
    }

    // ───────────────────────── bundles ─────────────────────────

    /**
     * One shareable zip with the logs, device report, mods list and redacted
     * settings - everything needed to triage a crash without a back-and-forth.
     */
    @NonNull
    public static File buildCrashBundle(@NonNull Context ctx) throws Exception {
        File out = new File(backupsDir(), "crash-bundle-" + stamp() + ".zip");
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(out))) {
            addFileToZip(zos, new File(Tools.DIR_GAME_HOME, Tools.LATEST_LOG_NAME), "latestlog.txt", true);
            addFileToZip(zos, new File(Tools.DIR_GAME_HOME, Tools.LAST_CRASH_LOG_NAME), "crash-log.txt", true);
            addTextToZip(zos, "device.txt", deviceReport(ctx));
            addTextToZip(zos, "mods.txt", modsListReport(ctx));
            addTextToZip(zos, "renderer.txt", rendererReport(ctx));
            addTextToZip(zos, "runtimes.txt", runtimeReport());
            try {
                File settings = exportSettings(ctx);
                addFileToZip(zos, settings, "settings.json", false);
                //noinspection ResultOfMethodCallIgnored
                settings.delete();
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    private static void addTextToZip(@NonNull ZipOutputStream zos, @NonNull String name,
                                     @NonNull String text) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(text.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }

    private static void addFileToZip(@NonNull ZipOutputStream zos, @Nullable File file,
                                     @NonNull String name, boolean redact) throws IOException {
        if (file == null || !file.isFile()) return;
        zos.putNextEntry(new ZipEntry(name));
        if (redact) {
            String text = readText(file);
            zos.write(net.kdt.pojavlaunch.zero.core.ZeroSecretRedactor.redact(text)
                    .getBytes(StandardCharsets.UTF_8));
        } else {
            try (InputStream in = new FileInputStream(file)) {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) != -1) zos.write(buf, 0, n);
            }
        }
        zos.closeEntry();
    }

    /** @return the active profile's game directory, falling back to the shared one. */
    @NonNull
    public static File activeGameDir() {
        try {
            LauncherProfiles.load();
            String key = LauncherPreferences.DEFAULT_PREF == null ? null
                    : LauncherPreferences.DEFAULT_PREF.getString(LauncherPreferences.PREF_KEY_CURRENT_PROFILE, null);
            if (key != null && LauncherProfiles.mainProfileJson != null
                    && LauncherProfiles.mainProfileJson.profiles != null) {
                MinecraftProfile p = LauncherProfiles.mainProfileJson.profiles.get(key);
                if (p != null) {
                    File dir = Tools.getGameDirPath(p);
                    if (dir != null) return dir;
                }
            }
        } catch (Throwable ignored) {
        }
        return new File(Tools.DIR_GAME_NEW);
    }

    /** Zips the active instance's mods/ folder (enabled and disabled jars). */
    @NonNull
    public static File backupMods() throws IOException {
        File mods = new File(activeGameDir(), "mods");
        if (!mods.isDirectory()) throw new IOException("No mods folder in this instance");
        File out = new File(backupsDir(), "mods-" + stamp() + ".zip");
        int[] count = {0};
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(out))) {
            zipTree(zos, mods, "mods/", count, 0);
        }
        if (count[0] == 0) {
            //noinspection ResultOfMethodCallIgnored
            out.delete();
            throw new IOException("No mods installed");
        }
        return out;
    }

    /** Zips every control layout so a custom setup survives a reset. */
    @NonNull
    public static File backupControls() throws IOException {
        File out = new File(backupsDir(), "controls-" + stamp() + ".zip");
        int[] count = {0};
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(out))) {
            zipTree(zos, new File(Tools.CTRLMAP_PATH), "controlmap/", count, 0);
        }
        if (count[0] == 0) {
            //noinspection ResultOfMethodCallIgnored
            out.delete();
            throw new IOException("No control layouts found");
        }
        return out;
    }

    /** Copies the active instance's options.txt (video, keybinds, FOV...). */
    @NonNull
    public static File backupGameOptions() throws IOException {
        File options = new File(activeGameDir(), "options.txt");
        if (!options.isFile()) throw new IOException("options.txt not found - launch the game once first");
        File out = new File(backupsDir(), "options-" + stamp() + ".txt");
        copy(options, out);
        return out;
    }

    /** Zips the active profile's saves/ folder. */
    @NonNull
    public static File backupWorlds(@NonNull Context ctx) throws Exception {
        return backupWorldsFor(activeGameDir());
    }

    /** Zips {@code gameDir/saves} and keeps only the newest few world backups. */
    @NonNull
    public static File backupWorldsFor(@NonNull File gameDir) throws Exception {
        File saves = new File(gameDir, "saves");
        if (!saves.isDirectory()) throw new IOException("No saves/ folder in this instance");
        File out = new File(backupsDir(), "worlds-" + stamp() + ".zip");
        int[] count = {0};
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(out))) {
            zipTree(zos, saves, "saves/", count, 0);
        }
        if (count[0] == 0) {
            //noinspection ResultOfMethodCallIgnored
            out.delete();
            throw new IOException("No world files found");
        }
        pruneWorldBackups(5);
        return out;
    }

    /** Deletes all but the newest {@code keep} world backups. @return files deleted. */
    public static int pruneWorldBackups(int keep) {
        List<File> backups = listBackups("worlds-", ".zip");
        int deleted = 0;
        for (int i = keep; i < backups.size(); i++) {
            //noinspection ResultOfMethodCallIgnored
            if (backups.get(i).delete()) deleted++;
        }
        return deleted;
    }

    private static void zipTree(@NonNull ZipOutputStream zos, @NonNull File f,
                                @NonNull String prefix, int[] count, int depth) throws IOException {
        if (depth > 64) return;
        if (java.nio.file.Files.isSymbolicLink(f.toPath())) return;
        if (f.isFile()) {
            zos.putNextEntry(new ZipEntry(prefix + f.getName()));
            try (InputStream in = new FileInputStream(f)) {
                byte[] buf = new byte[64 * 1024];
                int n;
                while ((n = in.read(buf)) != -1) zos.write(buf, 0, n);
            }
            zos.closeEntry();
            count[0]++;
            return;
        }
        File[] kids = f.listFiles();
        if (kids == null) return;
        Arrays.sort(kids, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        for (File kid : kids) zipTree(zos, kid, prefix + f.getName() + "/", count, depth + 1);
    }

    /** Free space on the game and app-data volumes, in a short readable form. */
    @NonNull
    public static String freeSpaceReport() {
        StringBuilder sb = new StringBuilder();
        try {
            StatFs game = new StatFs(Tools.DIR_GAME_HOME);
            sb.append("Game storage: ").append(mb(game.getAvailableBytes()))
                    .append(" MB free of ").append(mb(game.getTotalBytes())).append(" MB\n");
        } catch (Throwable t) {
            sb.append("Game storage: unavailable\n");
        }
        try {
            StatFs data = new StatFs(Tools.DIR_DATA);
            sb.append("App data: ").append(mb(data.getAvailableBytes()))
                    .append(" MB free of ").append(mb(data.getTotalBytes())).append(" MB\n");
        } catch (Throwable t) {
            sb.append("App data: unavailable\n");
        }
        return sb.toString().trim();
    }

    public static void openAppSettings(@NonNull Context ctx) {
        try {
            Intent intent = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + ctx.getPackageName()));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(intent);
        } catch (Throwable t) {
            Tools.showError(ctx, t);
        }
    }

    public static void openNotificationSettings(@NonNull Context ctx) {
        try {
            Intent intent = new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.getPackageName())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(intent);
        } catch (Throwable t) {
            openAppSettings(ctx);
        }
    }

    public static void openBatterySettings(@NonNull Context ctx) {
        try {
            Intent intent = new Intent(
                    android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(intent);
        } catch (Throwable t) {
            openAppSettings(ctx);
        }
    }

    /** Restores a worlds-*.zip into the active instance's saves/ (existing files are kept). */
    @NonNull
    public static String restoreWorldBackup(@NonNull File zipFile) throws Exception {
        File saves = new File(activeGameDir(), "saves");
        String root = saves.getCanonicalPath() + File.separator;
        int restored = 0;
        try (java.util.zip.ZipInputStream zis =
                     new java.util.zip.ZipInputStream(new FileInputStream(zipFile))) {
            java.util.zip.ZipEntry entry;
            byte[] buf = new byte[64 * 1024];
            while ((entry = zis.getNextEntry()) != null) {
                String name = entry.getName();
                if (!name.startsWith("saves/")) continue;
                String rel = name.substring("saves/".length());
                if (rel.isEmpty() || !net.kdt.pojavlaunch.zero.core.ZeroArchiveSafety.isSafeRelativePath(rel)) continue;
                File out = new File(saves, rel).getCanonicalFile();
                if (!out.getPath().startsWith(root)) continue; // zip-slip guard
                if (entry.isDirectory()) {
                    //noinspection ResultOfMethodCallIgnored
                    out.mkdirs();
                    continue;
                }
                File parent = out.getParentFile();
                //noinspection ResultOfMethodCallIgnored
                if (parent != null) parent.mkdirs();
                try (OutputStream os = new FileOutputStream(out)) {
                    int n;
                    while ((n = zis.read(buf)) != -1) os.write(buf, 0, n);
                }
                restored++;
            }
        }
        return restored + " world file(s) restored into\n" + saves;
    }

    /** Reachability + latency of the services a launch talks to. */
    @NonNull
    public static String sourceLatencyReport() {
        String[][] sources = {
                {"Mojang", "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"},
                {"Modrinth", "https://api.modrinth.com/v2/tag/game_version"},
                {"Fabric", "https://meta.fabricmc.net/v2/versions"},
                {"CurseForge", "https://api.curseforge.com/v1/games"},
        };
        StringBuilder sb = new StringBuilder();
        for (String[] source : sources) {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new java.net.URL(source[1]).openConnection();
                conn.setConnectTimeout(4000);
                conn.setReadTimeout(6000);
                conn.setRequestProperty("User-Agent", "ZeroLauncherX/health");
                long start = android.os.SystemClock.elapsedRealtime();
                int code = conn.getResponseCode();
                long ms = android.os.SystemClock.elapsedRealtime() - start;
                sb.append(source[0]).append(": HTTP ").append(code)
                        .append("  ·  ").append(ms).append(" ms").append('\n');
            } catch (Throwable t) {
                sb.append(source[0]).append(": unreachable (")
                        .append(t.getClass().getSimpleName()).append(')').append('\n');
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        return sb.toString().trim();
    }

    /**
     * Profiles that point at the same explicit instance folder. (Profiles
     * without an explicit gameDir all share the global folder on purpose and
     * are not reported.)
     */
    @NonNull
    public static String instanceDuplicationReport(@NonNull Context ctx) {
        LauncherProfiles.load();
        if (LauncherProfiles.mainProfileJson == null
                || LauncherProfiles.mainProfileJson.profiles == null) {
            return "No profiles loaded.";
        }
        Map<String, List<String>> byDir = new java.util.LinkedHashMap<>();
        for (Map.Entry<String, MinecraftProfile> e : LauncherProfiles.mainProfileJson.profiles.entrySet()) {
            MinecraftProfile p = e.getValue();
            if (p == null || p.gameDir == null || p.gameDir.trim().isEmpty()) continue;
            String key;
            try {
                key = new File(p.gameDir).getCanonicalPath();
            } catch (Throwable t) {
                key = p.gameDir;
            }
            List<String> names = byDir.get(key);
            if (names == null) {
                names = new ArrayList<>();
                byDir.put(key, names);
            }
            names.add(p.name == null ? e.getKey() : p.name);
        }
        StringBuilder sb = new StringBuilder();
        int groups = 0;
        for (Map.Entry<String, List<String>> e : byDir.entrySet()) {
            if (e.getValue().size() < 2) continue;
            groups++;
            sb.append(e.getValue().size()).append(" profiles share:\n  ")
                    .append(e.getKey()).append('\n');
            for (String name : e.getValue()) sb.append("    · ").append(name).append('\n');
            sb.append('\n');
        }
        if (groups == 0) return "No duplicated instances - every explicit game folder belongs to one profile.";
        sb.append("Tip: give each profile its own folder in the profile editor to isolate mods and worlds.");
        return sb.toString().trim();
    }

    /**
     * Size-grouped SHA-256 scan for identical files. Bounded so a huge game
     * folder cannot run forever; it only reports, never deletes.
     */
    @NonNull
    public static String duplicateFileReport(@NonNull File root) {
        final int maxFiles = 5000;
        final long maxHashBytes = 512L * 1024 * 1024;
        Map<Long, List<File>> bySize = new java.util.HashMap<>();
        int[] scanned = {0};
        collectFilesForDuplicates(root, bySize, scanned, maxFiles, 0);
        StringBuilder sb = new StringBuilder();
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (Exception e) {
            return "SHA-256 unavailable on this device.";
        }
        Map<String, List<File>> byHash = new java.util.HashMap<>();
        long hashed = 0;
        for (Map.Entry<Long, List<File>> group : bySize.entrySet()) {
            if (group.getValue().size() < 2 || group.getKey() == 0L) continue;
            if (hashed > maxHashBytes) break;
            for (File f : group.getValue()) {
                if (hashed > maxHashBytes) break;
                try {
                    String hash = hashFile(f, digest);
                    hashed += f.length();
                    if (hash == null) continue;
                    List<File> same = byHash.get(hash);
                    if (same == null) {
                        same = new ArrayList<>();
                        byHash.put(hash, same);
                    }
                    same.add(f);
                } catch (Throwable ignored) {
                }
            }
        }
        long wasted = 0;
        int groups = 0;
        for (List<File> same : byHash.values()) {
            if (same.size() < 2) continue;
            groups++;
            wasted += same.get(0).length() * (same.size() - 1);
            sb.append(formatBytes(same.get(0).length())).append(" × ").append(same.size())
                    .append('\n');
            for (File f : same) sb.append("  ").append(f.getAbsolutePath()).append('\n');
            sb.append('\n');
        }
        if (groups == 0) {
            return "No duplicate files found in\n" + root.getAbsolutePath()
                    + "\n\n(" + scanned[0] + " files scanned)";
        }
        return groups + " duplicate group(s), about " + formatBytes(wasted)
                + " wasted\n\n" + sb + "(" + scanned[0] + " files scanned; report only, nothing was deleted)";
    }

    private static void collectFilesForDuplicates(@NonNull File f, @NonNull Map<Long, List<File>> bySize,
                                                  @NonNull int[] scanned, int maxFiles, int depth) {
        if (depth > 32 || scanned[0] >= maxFiles) return;
        if (java.nio.file.Files.isSymbolicLink(f.toPath())) return;
        if (f.isFile()) {
            scanned[0]++;
            List<File> list = bySize.get(f.length());
            if (list == null) {
                list = new ArrayList<>();
                bySize.put(f.length(), list);
            }
            list.add(f);
            return;
        }
        File[] kids = f.listFiles();
        if (kids == null) return;
        for (File kid : kids) collectFilesForDuplicates(kid, bySize, scanned, maxFiles, depth + 1);
    }

    @Nullable
    private static String hashFile(@NonNull File f, @NonNull MessageDigest digest) {
        try (InputStream in = new FileInputStream(f)) {
            digest.reset();
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) != -1) digest.update(buf, 0, n);
            byte[] hash = digest.digest();
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte b : hash) hex.append(String.format(Locale.US, "%02x", b));
            return hex.toString();
        } catch (Throwable t) {
            return null;
        }
    }

    @NonNull
    private static String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return (bytes / 1024) + " KB";
        if (bytes < 1024L * 1024 * 1024) return (bytes / (1024 * 1024)) + " MB";
        return (bytes / (1024L * 1024 * 1024)) + " GB";
    }

    // ───────────────────────── sharing ─────────────────────────

    public static void shareFile(@NonNull Context ctx, @NonNull File file,
                                 @NonNull String mime, @NonNull String title) {
        try {
            Uri uri = FileProvider.getUriForFile(ctx, ctx.getPackageName() + ".provider", file);
            Intent send = new Intent(Intent.ACTION_SEND)
                    .setType(mime)
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            ctx.startActivity(Intent.createChooser(send, title));
        } catch (Throwable t) {
            Tools.showError(ctx, t);
        }
    }

    public static void shareText(@NonNull Context ctx, @NonNull String text, @NonNull String title) {
        Intent send = new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, text);
        ctx.startActivity(Intent.createChooser(send, title));
    }
}
