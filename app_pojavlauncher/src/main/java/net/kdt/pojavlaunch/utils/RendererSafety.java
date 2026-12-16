package net.kdt.pojavlaunch.utils;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.Log;

import androidx.appcompat.app.AppCompatActivity;

import net.kdt.pojavlaunch.LauncherActivity;
import net.kdt.pojavlaunch.R;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.lifecycle.ContextExecutor;
import net.kdt.pojavlaunch.lifecycle.LifecycleAwareAlertDialog;
import net.kdt.pojavlaunch.prefs.CrossProcessState;
import net.kdt.pojavlaunch.prefs.LauncherPreferences;
import net.kdt.pojavlaunch.profiles.ProfileLogStore;
import net.kdt.pojavlaunch.shortcuts.ShortcutActivity;
import net.kdt.pojavlaunch.shortcuts.ShortcutType;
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
        String activeKey = ProfileLogStore.getActiveProfileKey();
        if (activeKey != null && !activeKey.isEmpty()) return activeKey;
        SharedPreferences prefs = LauncherPreferences.DEFAULT_PREF;
        String key = prefs == null ? null
                : prefs.getString(LauncherPreferences.PREF_KEY_CURRENT_PROFILE, null);
        return (key == null || key.isEmpty()) ? "default" : key;
    }

    private static Context appContext() {
        Activity a = ContextExecutor.peekActivity();
        return a != null ? a.getApplicationContext() : ContextExecutor.peekApplication();
    }

    private static String countKey(String profileKey, String renderer) {
        return KEY_COUNT_PREFIX + profileKey + "_" + renderer;
    }

    public static int getCrashCount(String profileKey, String renderer) {
        SharedPreferences prefs = LauncherPreferences.DEFAULT_PREF;
        if (renderer == null) return 0;
        String key = countKey(profileKey, renderer);
        Context ctx = appContext();
        if (ctx != null && CrossProcessState.contains(ctx, key)) {
            return CrossProcessState.getInt(ctx, key, 0);
        }
        return prefs != null ? prefs.getInt(key, 0) : 0;
    }

    /** Record one launch attempt. Uses commit() so a native crash cannot lose it. */
    public static void recordLaunchAttempt(String renderer) {
        SharedPreferences prefs = LauncherPreferences.DEFAULT_PREF;
        if (renderer == null) return;
        String key = countKey(currentProfileKey(), renderer);
        int next = getCrashCount(currentProfileKey(), renderer) + 1;
        if (prefs != null) prefs.edit().putInt(key, next).commit();
        Context ctx = appContext();
        if (ctx != null) CrossProcessState.put(ctx, key, next);
    }

    public static void resetCrashCount(String renderer) {
        SharedPreferences prefs = LauncherPreferences.DEFAULT_PREF;
        if (renderer == null) return;
        String key = countKey(currentProfileKey(), renderer);
        if (prefs != null) prefs.edit().remove(key).commit();
        Context ctx = appContext();
        if (ctx != null) CrossProcessState.remove(ctx, key);
    }

    /** Clear every renderer streak for a profile (manual renderer change). */
    public static void resetAllForProfile(String profileKey) {
        SharedPreferences prefs = LauncherPreferences.DEFAULT_PREF;
        if (profileKey == null) return;
        String prefix = KEY_COUNT_PREFIX + profileKey + "_";
        if (prefs != null) {
            SharedPreferences.Editor editor = prefs.edit();
            for (String key : prefs.getAll().keySet()) {
                if (key.startsWith(prefix)) editor.remove(key);
            }
            editor.commit();
        }
        Context ctx = appContext();
        if (ctx != null) {
            org.json.JSONObject state = CrossProcessState.readAll(ctx);
            org.json.JSONObject removals = new org.json.JSONObject();
            try {
                for (java.util.Iterator<String> it = state.keys(); it.hasNext(); ) {
                    String key = it.next();
                    if (key.startsWith(prefix)) removals.put(key, org.json.JSONObject.NULL);
                }
            } catch (Exception ignored) {}
            if (removals.length() > 0) CrossProcessState.merge(ctx, removals);
        }
    }

    public static boolean shouldOfferSafeMode(String renderer) {
        return getCrashCount(currentProfileKey(), renderer) >= CRASH_THRESHOLD;
    }

    private static boolean isGl4esRenderer(String rendererId) {
        return "opengles2".equals(rendererId)
                || "opengles2_5".equals(rendererId)
                || "opengles3".equals(rendererId)
                || "opengles3_KW".equals(rendererId);
    }

    /** Pick the most conservative renderer the device can actually initialise. */
    public static String safeRenderer(Context context, String current) {
        return safeRenderer(context, current, false);
    }

    /** Pick a compatible fallback renderer, excluding GL4ES for SDL3 (26.x+) versions. */
    public static String safeRenderer(Context context, String current, boolean isSdlVersion) {
        List<String> ids = Tools.getCompatibleRenderers(context).rendererIds;
        if (ids.isEmpty()) return isSdlVersion ? "opengles_mobileglues" : "opengles2";
        String[] preferred = isSdlVersion
                ? new String[]{"opengles_mobileglues", "opengles3_ltw"}
                : new String[]{"opengles2", "opengles3_KW", "opengles3_ltw", "opengles_mobileglues"};
        for (String id : preferred) {
            if (ids.contains(id) && !id.equals(current)) return id;
        }
        for (String id : ids) {
            if (isSdlVersion && isGl4esRenderer(id)) continue;
            if (!id.equals(current)) return id;
        }
        if (isSdlVersion) {
            for (String id : ids) {
                if (!isGl4esRenderer(id)) return id;
            }
            return current != null ? current : "opengles_mobileglues";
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
        return maybeSwitchRenderer(activity, profile, renderer, null);
    }

    public static String maybeSwitchRenderer(AppCompatActivity activity,
                                             MinecraftProfile profile,
                                             String renderer,
                                             String versionId) throws InterruptedException {
        if (renderer == null || profile == null || !shouldOfferSafeMode(renderer)) return renderer;

        final String profileKey = currentProfileKey();
        final boolean isSdl = Tools.isSdlVersion(versionId != null ? versionId : profile.lastVersionId);
        final String safe = safeRenderer(activity, renderer, isSdl);
        if (safe.equals(renderer)) {
            // Nothing else is compatible; give the player a fresh pair of tries.
            resetAllForProfile(profileKey);
            return renderer;
        }

        final AtomicBoolean switchToSafe = new AtomicBoolean(false);
        final AtomicBoolean openSettings = new AtomicBoolean(false);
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
                        .setNeutralButton(R.string.renderer_safe_mode_settings,
                                (d, w) -> openSettings.set(true))
                        .setNegativeButton(R.string.renderer_safe_mode_keep,
                                (d, w) -> resetAllForProfile(profileKey)));

        resetAllForProfile(profileKey);
        if (!lifecycleEnded && openSettings.get()) {
            openProfileEditor(activity, profileKey);
            return null;
        }
        if (!lifecycleEnded && switchToSafe.get()) {
            profile.pojavRendererName = safe;
            LauncherProfiles.write();
            Tools.releaseRenderersCache();
            Tools.LOCAL_RENDERER = safe;
            Log.i(TAG, "Safe Mode: switched " + renderer + " -> " + safe);
            return safe;
        }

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
        if (activity == null) return;

        final String profileKey = currentProfileKey();
        MinecraftProfile profile = null;
        boolean isSdl = false;
        try {
            if (LauncherProfiles.mainProfileJson == null) LauncherProfiles.load();
            profile = LauncherProfiles.mainProfileJson != null
                    && LauncherProfiles.mainProfileJson.profiles != null
                    ? LauncherProfiles.mainProfileJson.profiles.get(profileKey)
                    : null;
            if (profile == null) profile = LauncherProfiles.getCurrentProfile();
            String verId = Tools.getActiveLaunchVersionId();
            if (verId == null && profile != null) verId = profile.lastVersionId;
            isSdl = Tools.isSdlVersion(verId);
        } catch (Throwable ignored) {}

        String safe;
        try {
            safe = safeRenderer(activity, renderer, isSdl);
        } catch (Throwable ignored) {
            safe = isSdl ? "opengles_mobileglues" : "opengles2";
        }

        final boolean switched = safe != null && !safe.equals(renderer);
        try {
            if (switched && profile != null) {
                profile.pojavRendererName = safe;
                LauncherProfiles.write();
                Tools.LOCAL_RENDERER = safe;
                Log.i(TAG, "Native fallback: switched " + renderer + " -> " + safe);
            }
            Tools.releaseRenderersCache();
        } catch (Throwable ignored) {}
        resetAllForProfile(profileKey);
        resetCrashCount(renderer);
        resetCrashCount(safe);

        final String safeLabel = rendererLabel(activity, switched ? safe : renderer);
        final String finalSafe = safe;
        activity.runOnUiThread(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) return;
            String msg = switched
                    ? activity.getString(R.string.renderer_native_fallback_message, safeLabel)
                    : activity.getString(R.string.renderer_native_fallback_no_alt_message, safeLabel);
            new android.app.AlertDialog.Builder(activity)
                    .setTitle(R.string.renderer_safe_mode_title)
                    .setMessage(msg)
                    .setCancelable(false)
                    .setPositiveButton(android.R.string.ok, (d, w) -> {
                        resetAllForProfile(profileKey);
                        resetCrashCount(renderer);
                        resetCrashCount(finalSafe);
                        activity.finish();
                    })
                    .setNeutralButton(R.string.renderer_safe_mode_settings, (d, w) -> {
                        resetAllForProfile(profileKey);
                        resetCrashCount(renderer);
                        resetCrashCount(finalSafe);
                        openProfileEditor(activity, profileKey);
                        activity.finish();
                    })
                    .show();
        });
    }

    private static void openProfileEditor(Activity activity, String profileKey) {
        try {
            Intent intent = new Intent(activity, LauncherActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            intent.putExtra(ShortcutActivity.EXTRA_PROFILE_KEY, profileKey);
            intent.putExtra(ShortcutActivity.EXTRA_ACTION, ShortcutType.EDIT.getId());
            activity.startActivity(intent);
        } catch (Throwable t) {
            Log.w(TAG, "Failed to open Profile Editor", t);
        }
    }
}
