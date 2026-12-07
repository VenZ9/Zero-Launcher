package net.kdt.pojavlaunch.utils;

import android.app.Activity;
import android.util.Log;

import net.kdt.pojavlaunch.discord.DiscordSdkBridge;
import net.kdt.pojavlaunch.lifecycle.ContextExecutor;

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

    /** Discord application id used for the Zero Launcher presence. */
    public static final String DEFAULT_APP_ID = "1578668840529956935";
    public static final String APP_NAME = "Zero Launcher";

    /**
     * Art assets uploaded to the Discord application
     * (Developer Portal -> Rich Presence -> Art Assets).
     */
    public static final String LARGE_IMAGE_KEY = "zero_logo";
    public static final String LARGE_IMAGE_TEXT = "Zero Launcher";
    public static final String SMALL_IMAGE_KEY = "zero_logo";
    public static final String SMALL_IMAGE_TEXT = "";

    private static volatile boolean sInitialized = false;
    private static volatile String sState;
    private static volatile String sDetails;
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
     * Updates the presence lines in Discord's C++ blueprint order:
     * {@code details} is the primary line, {@code state} the secondary line.
     */
    public static void updatePresence(String details, String state) {
        sDetails = details;
        sState = state;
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
                    APP_NAME,                       // jName: "Playing <name>" line
                    sDetails,                       // 1. Details
                    sState,                         // 2. State
                    LARGE_IMAGE_KEY,                // 3. Large image key
                    LARGE_IMAGE_TEXT,               // 4. Large image text
                    SMALL_IMAGE_KEY,                // 5. Small image key
                    SMALL_IMAGE_TEXT,               // 6. Small image text
                    sStartTimestampMs,
                    DiscordSdkBridge.DISPLAY_NAME,  // statusDisplayType (0 = app name)
                    null, null,
                    null, null,
                    null, null);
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
        sStartTimestampMs = 0;
        try {
            DiscordSdkBridge.clearRichPresence();
        } catch (Throwable ignored) {}
        try {
            DiscordSdkBridge.shutdown();
        } catch (Throwable ignored) {}
    }
}
