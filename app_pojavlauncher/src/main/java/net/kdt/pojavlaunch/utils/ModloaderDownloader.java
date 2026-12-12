package net.kdt.pojavlaunch.utils;

import net.kdt.pojavlaunch.fragments.NeoForgeInstallFragment;
import net.kdt.pojavlaunch.modloaders.FabricVersion;
import net.kdt.pojavlaunch.modloaders.FabriclikeUtils;
import net.kdt.pojavlaunch.modloaders.ForgeUtils;

import java.io.IOException;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * UI-free facade over the four loader metadata endpoints the app already uses.
 *
 * <p>The fragments keep using their existing DownloadTask classes; this class only
 * resolves the newest launchable version so a "Download Latest" button can reuse
 * that flow unchanged.
 *
 * <p>"Launchable" means the same 26.4+ rule as {@code Tools.launchMinecraft()}.
 * The Forge/NeoForge metadata is not chronologically ordered, so the newest entry
 * is selected by comparing parsed version numbers instead of position.
 */
public final class ModloaderDownloader {
    private ModloaderDownloader() {}

    public static List<String> forgeVersions() throws IOException {
        return ForgeUtils.downloadForgeVersions();
    }

    public static List<String> neoforgeVersions() {
        return NeoForgeInstallFragment.downloadNeoForgeVersions();
    }

    public static FabricVersion[] fabricGameVersions() throws IOException {
        return FabriclikeUtils.FABRIC_UTILS.downloadGameVersions();
    }

    public static FabricVersion[] fabricLoaderVersions(String mcVersion) throws IOException {
        return FabriclikeUtils.FABRIC_UTILS.downloadLoaderVersions(mcVersion);
    }

    public static FabricVersion[] quiltGameVersions() throws IOException {
        return FabriclikeUtils.QUILT_UTILS.downloadGameVersions();
    }

    public static FabricVersion[] quiltLoaderVersions(String mcVersion) throws IOException {
        return FabriclikeUtils.QUILT_UTILS.downloadLoaderVersions(mcVersion);
    }

    /** Newest Forge build whose Minecraft component is not 26.4+. */
    public static String latestForgeVersion(List<String> versions) {
        if (versions == null) return null;
        String best = null;
        int[] bestMc = null;
        int[] bestLoader = null;
        for (String full : versions) {
            if (full == null) continue;
            int dash = full.indexOf('-');
            if (dash <= 0) continue;
            String mc = full.substring(0, dash);
            String loader = full.substring(dash + 1);
            if (isBlockedMinecraftVersion(mc)) continue;
            int[] mcKey = numericParts(mc);
            int[] loaderKey = numericParts(loader);
            if (best == null
                    || compareParts(mcKey, bestMc) > 0
                    || (compareParts(mcKey, bestMc) == 0
                        && compareParts(loaderKey, bestLoader) > 0)) {
                best = full;
                bestMc = mcKey;
                bestLoader = loaderKey;
            }
        }
        return best;
    }

    /** Newest NeoForge build whose Minecraft component is not 26.4+. */
    public static String latestNeoForgeVersion(List<String> versions) {
        if (versions == null) return null;
        String best = null;
        int[] bestMc = null;
        int[] bestLoader = null;
        for (String full : versions) {
            if (full == null) continue;
            String[] parts = full.split("\\.");
            if (parts.length < 2) continue;
            int major;
            int minor;
            try {
                major = Integer.parseInt(parts[0]);
                minor = Integer.parseInt(parts[1]);
            } catch (NumberFormatException ignored) {
                continue;
            }
            // Mirror NeoForgeVersionListAdapter's mapping: 21.1.x -> MC 1.21.1,
            // while modern versions are 26.x and map directly.
            int[] mcKey = major < 25
                    ? new int[]{1, major, minor}
                    : new int[]{major, minor};
            // 26.4+ is detectable in the raw string; ignore loader-only numbers
            // by checking before the MC key is used.
            if (isBlockedMinecraftVersion(full)) continue;
            int[] loaderKey = numericParts(full);
            if (best == null
                    || compareParts(mcKey, bestMc) > 0
                    || (compareParts(mcKey, bestMc) == 0
                        && compareParts(loaderKey, bestLoader) > 0)) {
                best = full;
                bestMc = mcKey;
                bestLoader = loaderKey;
            }
        }
        return best;
    }

    /**
     * Same 26.4+ rule as {@code Tools.launchMinecraft()}.
     *
     * <p>Callers pass either a Minecraft version ("1.21.1", "26.4") or a full
     * NeoForge string ("26.4.0.21"). Never pass a Forge {@code mc-loader} id here,
     * because the loader build (47.x-67.x) would look like a future game version.
     */
    public static boolean isBlockedMinecraftVersion(String version) {
        if (version == null) return false;
        Matcher m = Pattern.compile("(\\d+)\\.(\\d+)").matcher(version);
        while (m.find()) {
            int major = Integer.parseInt(m.group(1));
            int minor = Integer.parseInt(m.group(2));
            if (major >= 26 && major < 30 && (major > 26 || minor >= 4)) return true;
        }
        return false;
    }

    /** Parses the leading dotted numeric components of a version string. */
    private static int[] numericParts(String version) {
        if (version == null) return new int[0];
        String[] raw = version.split("\\.");
        int count = 0;
        for (String part : raw) {
            int end = 0;
            while (end < part.length() && Character.isDigit(part.charAt(end))) end++;
            if (end == 0) break;
            count++;
        }
        int[] out = new int[count];
        for (int i = 0; i < count; i++) {
            String part = raw[i];
            int end = 0;
            while (end < part.length() && Character.isDigit(part.charAt(end))) end++;
            out[i] = Integer.parseInt(part.substring(0, end));
        }
        return out;
    }

    private static int compareParts(int[] a, int[] b) {
        int length = Math.max(a == null ? 0 : a.length, b == null ? 0 : b.length);
        for (int i = 0; i < length; i++) {
            int left = a != null && i < a.length ? a[i] : 0;
            int right = b != null && i < b.length ? b[i] : 0;
            if (left != right) return left < right ? -1 : 1;
        }
        return 0;
    }
}
