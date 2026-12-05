package net.kdt.pojavlaunch.utils;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.appcompat.app.AppCompatActivity;

import net.kdt.pojavlaunch.R;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.lifecycle.LifecycleAwareAlertDialog;
import net.kdt.pojavlaunch.prefs.LauncherPreferences;
import net.kdt.pojavlaunch.value.launcherprofiles.LauncherProfiles;
import net.kdt.pojavlaunch.value.launcherprofiles.MinecraftProfile;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Renderer Safe Mode.
 *
 * <p>Tracks how many consecutive launches a profile has attempted with a given
 * renderer. The counter is written <em>before</em> the JVM starts, so a native
 * crash that never returns to Java is still counted. A clean game exit (or a
 * deliberate renderer change in the profile editor) clears the streak.
 *
 * <p>Once a renderer has two strikes, the next launch asks the player whether
 * to switch to a renderer the device reports as compatible.
 */
public final class RendererSafety {
    private static final String TAG = "RendererSafety";
    private static final int CRASH_THRESHOLD = 2;
    private static final String KEY_COUNT_PREFIX = "renderer_crash_count_";

    private RendererSafety() {}

    /** Stable profile key the launcher is currently using. */
    public static String currentProfileKey() {
        SharedPreferences prefs = LauncherPreferences.DEFAULT_PREF;
        String key = prefs == null ? null
                : prefs.getString(LauncherPreferences.PREF_KEY_CURRENT_PROFILE, null);
        return (key == null || key.isEmpty()) ? "default" : key;
    }

    private static String countKey(String profileKey, String renderer) {
        return KEY_COUNT_PREFIX + profileKey + "_" + renderer;
    }

    public static int getCrashCount(String profileKey, String renderer) {
        SharedPreferences prefs = LauncherPreferences.DEFAULT_PREF;
        if (prefs == null || renderer == null) return 0;
        return prefs.getInt(countKey(profileKey, renderer), 0);
    }

    /** Record one launch attempt. Uses commit() so a native crash cannot lose it. */
    public static void recordLaunchAttempt(String renderer) {
        SharedPreferences prefs = LauncherPreferences.DEFAULT_PREF;
        if (prefs == null || renderer == null) return;
        String key = countKey(currentProfileKey(), renderer);
        prefs.edit().putInt(key, prefs.getInt(key, 0) + 1).commit();
    }

    public static void resetCrashCount(String renderer) {
        SharedPreferences prefs = LauncherPreferences.DEFAULT_PREF;
        if (prefs == null || renderer == null) return;
        prefs.edit().remove(countKey(currentProfileKey(), renderer)).apply();
    }

    /** Clear every renderer streak for a profile (manual renderer change). */
    public static void resetAllForProfile(String profileKey) {
        SharedPreferences prefs = LauncherPreferences.DEFAULT_PREF;
        if (prefs == null || profileKey == null) return;
        String prefix = KEY_COUNT_PREFIX + profileKey + "_";
        SharedPreferences.Editor editor = prefs.edit();
        for (String key : prefs.getAll().keySet()) {
            if (key.startsWith(prefix)) editor.remove(key);
        }
        editor.apply();
    }

    public static boolean shouldOfferSafeMode(String renderer) {
        return getCrashCount(currentProfileKey(), renderer) >= CRASH_THRESHOLD;
    }

    /** Pick the most conservative renderer the device can actually initialise. */
    public static String safeRenderer(Context context, String current) {
        List<String> ids = Tools.getCompatibleRenderers(context).rendererIds;
        if (ids.isEmpty()) return "opengles2";
        String[] preferred = {"opengles2", "opengles3_KW", "opengles3_ltw", "opengles_mobileglues"};
        for (String id : preferred) {
            if (ids.contains(id) && !id.equals(current)) return id;
        }
        for (String id : ids) {
            if (!id.equals(current)) return id;
        }
        return ids.get(0);
    }

    /** Human-readable label for a renderer id, falling back to the id itself. */
    public static String rendererLabel(Context context, String renderer) {
        try {
            Tools.RenderersList list = Tools.getCompatibleRenderers(context);
            int index = list.rendererIds.indexOf(renderer);
            if (index >= 0 && index < list.rendererDisplayNames.length) {
                return list.rendererDisplayNames[index];
            }
        } catch (Throwable ignored) {}
        return renderer == null ? "unknown renderer" : renderer;
    }

    /**
     * Called from the launch path before the JVM starts. If this profile already
     * failed twice with {@code renderer}, asks the player before switching.
     *
     * @return the renderer the launch should use
     */
    public static String maybeSwitchRenderer(AppCompatActivity activity,
                                             MinecraftProfile profile,
                                             String renderer) throws InterruptedException {
        if (renderer == null || profile == null || !shouldOfferSafeMode(renderer)) return renderer;

        final String safe = safeRenderer(activity, renderer);
        if (safe.equals(renderer)) {
            // Nothing else is compatible; give the player a fresh pair of tries.
            resetCrashCount(renderer);
            return renderer;
        }

        final AtomicBoolean switchToSafe = new AtomicBoolean(false);
        String message = activity.getString(R.string.renderer_safe_mode_message,
                rendererLabel(activity, renderer), rendererLabel(activity, safe));
        boolean lifecycleEnded = LifecycleAwareAlertDialog.haltOnDialog(
                activity.getLifecycle(), activity,
                (dialog, builder) -> builder
                        .setTitle(R.string.renderer_safe_mode_title)
                        .setMessage(message)
                        .setCancelable(false)
                        .setPositiveButton(R.string.renderer_safe_mode_switch,
                                (d, w) -> switchToSafe.set(true))
                        .setNegativeButton(R.string.renderer_safe_mode_keep,
                                (d, w) -> {}));

        if (!lifecycleEnded && switchToSafe.get()) {
            profile.pojavRendererName = safe;
            LauncherProfiles.write();
            resetAllForProfile(currentProfileKey());
            Tools.releaseRenderersCache();
            Tools.LOCAL_RENDERER = safe;
            Log.i(TAG, "Safe Mode: switched " + renderer + " -> " + safe);
            return safe;
        }

        // "No" keeps the renderer for this attempt but clears the two strikes.
        resetCrashCount(renderer);
        return renderer;
    }

    /**
     * Last-resort native fallback: the surface/EGL bridge or the JVM bootstrap
     * threw before Minecraft could render. Switch the profile to a safe renderer
     * and tell the player to reopen the game instead of letting the process die.
     */
    public static void handleNativeFailure(Activity activity, Throwable error) {
        Log.e(TAG, "Native renderer initialisation failed", error);
        String renderer = Tools.LOCAL_RENDERER;
        if (renderer != null) {
            // The attempt was already recorded at launch; add one more strike so
            // a native failure is treated like any other crash.
            recordLaunchAttempt(renderer);
        }
        if (activity == null) return;

        String safe;
        try {
            safe = renderer == null ? "opengles2" : safeRenderer(activity, renderer);
        } catch (Throwable ignored) {
            safe = "opengles2";
        }

        try {
            if (LauncherProfiles.mainProfileJson == null) LauncherProfiles.load();
            MinecraftProfile profile = LauncherProfiles.getCurrentProfile();
            profile.pojavRendererName = safe;
            LauncherProfiles.write();
            resetAllForProfile(currentProfileKey());
            Tools.releaseRenderersCache();
            Tools.LOCAL_RENDERER = safe;
            Log.i(TAG, "Native fallback: switched " + renderer + " -> " + safe);
        } catch (Throwable ignored) {}

        final String safeLabel = rendererLabel(activity, safe);
        activity.runOnUiThread(() -> {
            if (activity.isFinishing()) return;
            new android.app.AlertDialog.Builder(activity)
                    .setTitle(R.string.renderer_safe_mode_title)
                    .setMessage(activity.getString(R.string.renderer_native_fallback_message, safeLabel))
                    .setCancelable(false)
                    .setPositiveButton(android.R.string.ok, (d, w) -> activity.finish())
                    .show();
        });
    }
}
