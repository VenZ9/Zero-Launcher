package net.kdt.pojavlaunch.utils;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;

import net.kdt.pojavlaunch.PojavApplication;
import net.kdt.pojavlaunch.prefs.LauncherPreferences;

/**
 * Queue-wide download pacing: optional Wi-Fi-only mode and a global bandwidth
 * cap shared by every download thread.
 *
 * <p>Per-download pause/resume already lives in {@link DownloadControl}; this
 * adds the two knobs that apply to the whole queue.</p>
 */
public final class DownloadThrottle {

    /** Wait for an unmetered connection before downloading (default off). */
    public static final String PREF_WIFI_ONLY = "wifi_only_downloads";
    /** Global cap in MB/s as a string; "0" = unlimited (default). */
    public static final String PREF_SPEED_LIMIT = "download_speed_limit";

    private static long sTokens = -1;
    private static long sLastRefillMs;

    private DownloadThrottle() {}

    /**
     * Blocks while Wi-Fi-only is enabled and the active network is metered.
     * Re-checks every couple of seconds so toggling the setting or connecting
     * Wi-Fi resumes immediately; never blocks forever on a missing network.
     */
    public static void awaitWifiIfRequired() {
        SharedPreferences prefs = LauncherPreferences.DEFAULT_PREF;
        if (prefs == null || !prefs.getBoolean(PREF_WIFI_ONLY, false)) return;
        Context ctx = PojavApplication.getInstance();
        if (ctx == null) return;
        ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
        boolean announced = false;
        while (prefs.getBoolean(PREF_WIFI_ONLY, false) && isMetered(cm)) {
            if (!announced) {
                announced = true;
                Log.i("DownloadThrottle", "Waiting for Wi-Fi (Wi-Fi-only downloads enabled)");
            }
            try {
                Thread.sleep(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private static boolean isMetered(ConnectivityManager cm) {
        if (cm == null) return false;
        try {
            if (Build.VERSION.SDK_INT >= 23) {
                Network network = cm.getActiveNetwork();
                if (network == null) return true; // nothing connected: keep waiting
                NetworkCapabilities caps = cm.getNetworkCapabilities(network);
                if (caps == null) return true;
                return !(caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                        || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET));
            }
        } catch (Throwable ignored) {}
        return false;
    }

    /**
     * Consumes {@code bytes} from the shared token bucket. When the cap is
     * reached the calling download thread sleeps instead of reading ahead.
     */
    public static void acquire(int bytes) {
        SharedPreferences prefs = LauncherPreferences.DEFAULT_PREF;
        if (prefs == null || bytes <= 0) return;
        long rate = parseMegabytesPerSecond(prefs.getString(PREF_SPEED_LIMIT, "0"));
        if (rate <= 0) return;
        long waitMs;
        synchronized (DownloadThrottle.class) {
            long now = SystemClock.elapsedRealtime();
            if (sTokens < 0) {
                sTokens = rate;
                sLastRefillMs = now;
            }
            sTokens = Math.min(rate, sTokens + (now - sLastRefillMs) * rate / 1000);
            sLastRefillMs = now;
            sTokens -= bytes;
            waitMs = sTokens < 0 ? (-sTokens * 1000) / rate : 0;
        }
        if (waitMs > 0) {
            try {
                Thread.sleep(Math.min(waitMs, 500));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static long parseMegabytesPerSecond(String value) {
        try {
            return Long.parseLong(value) * 1024L * 1024L;
        } catch (Throwable t) {
            return 0;
        }
    }
}
