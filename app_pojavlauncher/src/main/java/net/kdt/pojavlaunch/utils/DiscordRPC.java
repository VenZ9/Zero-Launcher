package net.kdt.pojavlaunch.utils;

import android.app.Activity;
import android.util.Log;

import net.kdt.pojavlaunch.discord.DiscordSdkBridge;
import net.kdt.pojavlaunch.lifecycle.ContextExecutor;
import net.kdt.pojavlaunch.value.launcherprofiles.MinecraftProfile;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Small public facade over {@link DiscordSdkBridge}.
 *
 * <p>Rich presence is best effort: every entry point swallows failures so a device
 * without the Discord Android app (the RPC transport) still launches Minecraft
 * normally. Presence is delivered through the Discord app's bound RPC service, never
 * through a local socket.</p>
 */
public final class DiscordRPC {

    private static final String TAG = "DiscordRPC";

    /** Discord application id used for the Zero Launcher X presence. */
    public static final String DEFAULT_APP_ID = "1578668840529956935";
    public static final String APP_NAME = "Zero Launcher X";

    /** Presence buttons. Discord shows a button only when both label and https url are set. */
    public static final String BUTTON1_LABEL = "Join Discord";
    public static final String BUTTON1_URL = "https://discord.gg/RHQRwHUCsv";
    public static final String BUTTON2_LABEL = "YouTube";
    public static final String BUTTON2_URL = "https://youtube.com/@zerolauncher-t3s?si=rZByGtS3kLIQRxh_";

    private static volatile boolean sInitialized = false;
    private static volatile String sState;
    private static volatile String sDetails;
    private static volatile String sLargeImageKey;
    private static volatile String sLargeImageText;
    private static volatile long sStartTimestampMs;

    private static ScheduledExecutorService sPresenceTicker;

    static {
        // DiscordSdkBridge loads these as well; System.loadLibrary is idempotent.
        try {
            System.loadLibrary("discord_partner_sdk");
            System.loadLibrary("discord_bridge");
        } catch (Throwable ignored) {}
    }

    private DiscordRPC() {}

    /** Initializes presence against the current activity, if one is available. */
    public static boolean init(String appId) {
        return init(ContextExecutor.peekActivity(), appId);
    }

    /** Initializes presence against an explicit activity. Safe to call more than once. */
    public static boolean init(Activity activity, String appId) {
        if (activity == null || appId == null) return false;
        if (!DiscordSdkBridge.isLibraryLoaded()) {
            Log.i(TAG, "Discord native libraries are unavailable; skipping presence");
            return false;
        }
        if (!DiscordSdkBridge.isDiscordAppInstalled(activity)) {
            Log.i(TAG, "Discord app is not installed; skipping presence");
            return false;
        }
        try {
            long id = Long.parseLong(appId.trim());
            sInitialized = DiscordSdkBridge.initialize(activity, id);
            return sInitialized;
        } catch (Throwable t) {
            Log.w(TAG, "Discord presence init failed", t);
            sInitialized = false;
            return false;
        }
    }

    /**
     * Updates the presence lines. {@code details} is the first line under the app
     * name, {@code state} the second one.
     *
     * @param details        primary activity line
     * @param state          secondary activity line
     * @param largeImageKey  art-asset key, or {@code null} for no large image
     * @param largeImageText hover text for the large image, may be {@code null}
     */
    public static void updatePresence(String details, String state,
                                      String largeImageKey, String largeImageText) {
        sDetails = details;
        sState = state;
        sLargeImageKey = largeImageKey;
        sLargeImageText = largeImageText;
        if (sStartTimestampMs == 0) {
            sStartTimestampMs = System.currentTimeMillis();
        }
        if (!sInitialized || !DiscordSdkBridge.isInitialized()) {
            // The Activity may not have been ready when init() first ran.
            init(DEFAULT_APP_ID);
        }
        if (!sInitialized || !DiscordSdkBridge.isInitialized()) return;
        startTicker();
    }

    /**
     * Turns a profile's {@code lastVersionId} into a short display version, e.g.
     * {@code "fabric-loader-0.15.11-1.21.11"} becomes {@code "1.21.11"}.
     *
     * @return the extracted Minecraft version, or the pinned default when the id
     *         is missing or is a "latest" alias.
     */
    public static String versionLabel(String lastVersionId) {
        if (lastVersionId == null) return MinecraftProfile.DEFAULT_VERSION;
        String id = lastVersionId.trim();
        if (id.isEmpty()
                || MinecraftProfile.LATEST_RELEASE.equalsIgnoreCase(id)
                || MinecraftProfile.LATEST_SNAPSHOT.equalsIgnoreCase(id)) {
            return MinecraftProfile.DEFAULT_VERSION;
        }
        for (String part : id.split("[-_+ ]")) {
            // Loader versions look like "0.15.11" or "47.2.0"; Minecraft releases
            // are 1.x / 2.x, so the first such token is the game version.
            if (part.matches("\\d+\\.\\d+(\\.\\d+)?")
                    && (part.startsWith("1.") || part.startsWith("2."))) {
                return part;
            }
        }
        return id;
    }

    private static synchronized void startTicker() {
        if (sPresenceTicker != null && !sPresenceTicker.isShutdown()) return;
        sPresenceTicker = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "DiscordRPC-Presence");
            t.setDaemon(true);
            return t;
        });
        // The Discord app connection is asynchronous: retry early, then keep the
        // activity fresh once per minute for the whole game session.
        sPresenceTicker.scheduleWithFixedDelay(DiscordRPC::pushLatest, 0, 60, TimeUnit.SECONDS);
        sPresenceTicker.schedule(DiscordRPC::pushLatest, 1500, TimeUnit.MILLISECONDS);
        sPresenceTicker.schedule(DiscordRPC::pushLatest, 4000, TimeUnit.MILLISECONDS);
    }

    private static void pushLatest() {
        if (!sInitialized || !DiscordSdkBridge.isInitialized()) return;
        try {
            DiscordSdkBridge.updateRichPresence(
                    APP_NAME,
                    sDetails,
                    sState,
                    sLargeImageKey, sLargeImageText,  // largeImage, largeText
                    null, null,                       // smallImage, smallText (must stay null)
                    sStartTimestampMs,
                    DiscordSdkBridge.DISPLAY_NAME,
                    null, null,                       // largeUrl, detailsUrl
                    BUTTON1_LABEL, BUTTON1_URL,       // jButton1Label, jButton1Url
                    BUTTON2_LABEL, BUTTON2_URL);      // jButton2Label, jButton2Url
        } catch (Throwable t) {
            Log.w(TAG, "Discord presence update failed", t);
        }
    }

    /** Clears the presence and releases the native client. */
    public static void clear() {
        synchronized (DiscordRPC.class) {
            if (sPresenceTicker != null) {
                sPresenceTicker.shutdownNow();
                sPresenceTicker = null;
            }
        }
        sInitialized = false;
        sState = null;
        sDetails = null;
        sLargeImageKey = null;
        sLargeImageText = null;
        sStartTimestampMs = 0;
        try {
            DiscordSdkBridge.clearRichPresence();
        } catch (Throwable ignored) {}
        try {
            DiscordSdkBridge.shutdown();
        } catch (Throwable ignored) {}
    }
}
