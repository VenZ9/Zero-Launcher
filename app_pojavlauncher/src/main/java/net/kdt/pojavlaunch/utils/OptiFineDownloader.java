package net.kdt.pojavlaunch.utils;

import net.kdt.pojavlaunch.modloaders.OptiFineUtils;

import java.io.IOException;
import java.util.List;

/**
 * OptiFine version discovery. Downloading is intentionally left to the existing
 * OptiFineDownloadTask: it follows the adloadx interstitial to the tokenised
 * downloadx URL and validates the zip magic, which a plain GET cannot do.
 */
public final class OptiFineDownloader {
    private OptiFineDownloader() {}

    public static OptiFineUtils.OptiFineVersions fetchVersions() throws IOException {
        // Reuses the existing optifine.net scraper (with https normalisation).
        return OptiFineUtils.downloadOptiFineVersions();
    }

    /** Newest OptiFine build for a launchable Minecraft version. */
    public static OptiFineUtils.OptiFineVersion latest(
            OptiFineUtils.OptiFineVersions versions) {
        if (versions == null || versions.optifineVersions == null) return null;
        for (List<OptiFineUtils.OptiFineVersion> group : versions.optifineVersions) {
            if (group == null) continue;
            for (OptiFineUtils.OptiFineVersion v : group) {
                if (v == null || v.downloadUrl == null) continue;
                if (ModloaderDownloader.isBlockedMinecraftVersion(v.minecraftVersion)) continue;
                return v;
            }
        }
        return null;
    }
}
