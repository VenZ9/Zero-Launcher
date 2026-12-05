# Renderer Crash Fallback (Safe Mode) — Proposed Diff

**Status:** proposed — **NOT applied**. Source files are untouched.
**Base:** `948b08d` (`main` / `origin/main`)

## Behavior

- **Counter key:** `renderer_crash_count_<profileKey>_<renderer>`
  - The profile key is included because two profiles can use different renderers.
  - Persisted with `commit()` **before** the JVM starts, so a native-only crash still counts.
- **Increment:** in `Tools.launchMinecraft(...)`, immediately before `JREUtils.launchJavaVM(...)`.
- **Prompt:** in `MainActivity.runCraft(...)`, after renderer resolution, before launch:
  - If the count is `>= 2` → alert: “Minecraft crashed twice with `[Renderer Name]`. …”
  - **Yes** → writes the safe renderer to `MinecraftProfile.pojavRendererName`, resets the streak, launches with it.
  - **No** → keeps the renderer, resets the counter, launches.
- **Reset:** clean JVM exit (`exitCode == 0`) and whenever the user changes the renderer in the Profile Editor.
- **Safe renderer:** picked from `Tools.getCompatibleRenderers(...)`, preferring
  `opengles2` → `opengles3_KW` → `opengles3_ltw` → `opengles_mobileglues`.
- **Native fallback:** catches `Throwable` around `JREUtils.setupBridgeWindow(...)` and
  `VMLauncher.launchJVM(...)`; records the strike, switches the profile to a compatible
  renderer, and tells the user to reopen instead of dying silently.

> **Limitation:** “reaches the main menu” is approximated by *clean exit* + *manual renderer
> change*, which the request explicitly allowed. A true menu-marker reset can be added by
> listening for the existing `Sound engine started` log line if desired.

---

## New file — `app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/utils/RendererSafety.java`

```diff
--- /dev/null
+++ b/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/utils/RendererSafety.java
@@ -0,0 +1,203 @@
+package net.kdt.pojavlaunch.utils;
+
+import android.app.Activity;
+import android.content.Context;
+import android.content.SharedPreferences;
+import android.util.Log;
+
+import androidx.appcompat.app.AppCompatActivity;
+
+import net.kdt.pojavlaunch.R;
+import net.kdt.pojavlaunch.Tools;
+import net.kdt.pojavlaunch.lifecycle.LifecycleAwareAlertDialog;
+import net.kdt.pojavlaunch.prefs.LauncherPreferences;
+import net.kdt.pojavlaunch.value.launcherprofiles.LauncherProfiles;
+import net.kdt.pojavlaunch.value.launcherprofiles.MinecraftProfile;
+
+import java.util.List;
+import java.util.concurrent.atomic.AtomicBoolean;
+
+/**
+ * Renderer Safe Mode.
+ *
+ * <p>Tracks how many consecutive launches a profile has attempted with a given
+ * renderer. The counter is written <em>before</em> the JVM starts, so a native
+ * crash that never returns to Java is still counted. A clean game exit (or a
+ * deliberate renderer change in the profile editor) clears the streak.
+ *
+ * <p>Once a renderer has two strikes, the next launch asks the player whether
+ * to switch to a renderer the device reports as compatible.
+ */
+public final class RendererSafety {
+    private static final String TAG = "RendererSafety";
+    private static final int CRASH_THRESHOLD = 2;
+    private static final String KEY_COUNT_PREFIX = "renderer_crash_count_";
+
+    private RendererSafety() {}
+
+    /** Stable profile key the launcher is currently using. */
+    public static String currentProfileKey() {
+        SharedPreferences prefs = LauncherPreferences.DEFAULT_PREF;
+        String key = prefs == null ? null
+                : prefs.getString(LauncherPreferences.PREF_KEY_CURRENT_PROFILE, null);
+        return (key == null || key.isEmpty()) ? "default" : key;
+    }
+
+    private static String countKey(String profileKey, String renderer) {
+        return KEY_COUNT_PREFIX + profileKey + "_" + renderer;
+    }
+
+    public static int getCrashCount(String profileKey, String renderer) {
+        SharedPreferences prefs = LauncherPreferences.DEFAULT_PREF;
+        if (prefs == null || renderer == null) return 0;
+        return prefs.getInt(countKey(profileKey, renderer), 0);
+    }
+
+    /** Record one launch attempt. Uses commit() so a native crash cannot lose it. */
+    public static void recordLaunchAttempt(String renderer) {
+        SharedPreferences prefs = LauncherPreferences.DEFAULT_PREF;
+        if (prefs == null || renderer == null) return;
+        String key = countKey(currentProfileKey(), renderer);
+        prefs.edit().putInt(key, prefs.getInt(key, 0) + 1).commit();
+    }
+
+    public static void resetCrashCount(String renderer) {
+        SharedPreferences prefs = LauncherPreferences.DEFAULT_PREF;
+        if (prefs == null || renderer == null) return;
+        prefs.edit().remove(countKey(currentProfileKey(), renderer)).apply();
+    }
+
+    /** Clear every renderer streak for a profile (manual renderer change). */
+    public static void resetAllForProfile(String profileKey) {
+        SharedPreferences prefs = LauncherPreferences.DEFAULT_PREF;
+        if (prefs == null || profileKey == null) return;
+        String prefix = KEY_COUNT_PREFIX + profileKey + "_";
+        SharedPreferences.Editor editor = prefs.edit();
+        for (String key : prefs.getAll().keySet()) {
+            if (key.startsWith(prefix)) editor.remove(key);
+        }
+        editor.apply();
+    }
+
+    public static boolean shouldOfferSafeMode(String renderer) {
+        return getCrashCount(currentProfileKey(), renderer) >= CRASH_THRESHOLD;
+    }
+
+    /** Pick the most conservative renderer the device can actually initialise. */
+    public static String safeRenderer(Context context, String current) {
+        List<String> ids = Tools.getCompatibleRenderers(context).rendererIds;
+        if (ids.isEmpty()) return "opengles2";
+        String[] preferred = {"opengles2", "opengles3_KW", "opengles3_ltw", "opengles_mobileglues"};
+        for (String id : preferred) {
+            if (ids.contains(id) && !id.equals(current)) return id;
+        }
+        for (String id : ids) {
+            if (!id.equals(current)) return id;
+        }
+        return ids.get(0);
+    }
+
+    /** Human-readable label for a renderer id, falling back to the id itself. */
+    public static String rendererLabel(Context context, String renderer) {
+        try {
+            Tools.RenderersList list = Tools.getCompatibleRenderers(context);
+            int index = list.rendererIds.indexOf(renderer);
+            if (index >= 0 && index < list.rendererDisplayNames.length) {
+                return list.rendererDisplayNames[index];
+            }
+        } catch (Throwable ignored) {}
+        return renderer == null ? "unknown renderer" : renderer;
+    }
+
+    /**
+     * Called from the launch path before the JVM starts. If this profile already
+     * failed twice with {@code renderer}, asks the player before switching.
+     *
+     * @return the renderer the launch should use
+     */
+    public static String maybeSwitchRenderer(AppCompatActivity activity,
+                                             MinecraftProfile profile,
+                                             String renderer) throws InterruptedException {
+        if (renderer == null || profile == null || !shouldOfferSafeMode(renderer)) return renderer;
+
+        final String safe = safeRenderer(activity, renderer);
+        if (safe.equals(renderer)) {
+            // Nothing else is compatible; give the player a fresh pair of tries.
+            resetCrashCount(renderer);
+            return renderer;
+        }
+
+        final AtomicBoolean switchToSafe = new AtomicBoolean(false);
+        String message = activity.getString(R.string.renderer_safe_mode_message,
+                rendererLabel(activity, renderer), rendererLabel(activity, safe));
+        boolean lifecycleEnded = LifecycleAwareAlertDialog.haltOnDialog(
+                activity.getLifecycle(), activity,
+                (dialog, builder) -> builder
+                        .setTitle(R.string.renderer_safe_mode_title)
+                        .setMessage(message)
+                        .setCancelable(false)
+                        .setPositiveButton(R.string.renderer_safe_mode_switch,
+                                (d, w) -> switchToSafe.set(true))
+                        .setNegativeButton(R.string.renderer_safe_mode_keep,
+                                (d, w) -> {}));
+
+        if (!lifecycleEnded && switchToSafe.get()) {
+            profile.pojavRendererName = safe;
+            LauncherProfiles.write();
+            resetAllForProfile(currentProfileKey());
+            Tools.releaseRenderersCache();
+            Tools.LOCAL_RENDERER = safe;
+            Log.i(TAG, "Safe Mode: switched " + renderer + " -> " + safe);
+            return safe;
+        }
+
+        // "No" keeps the renderer for this attempt but clears the two strikes.
+        resetCrashCount(renderer);
+        return renderer;
+    }
+
+    /**
+     * Last-resort native fallback: the surface/EGL bridge or the JVM bootstrap
+     * threw before Minecraft could render. Switch the profile to a safe renderer
+     * and tell the player to reopen the game instead of letting the process die.
+     */
+    public static void handleNativeFailure(Activity activity, Throwable error) {
+        Log.e(TAG, "Native renderer initialisation failed", error);
+        String renderer = Tools.LOCAL_RENDERER;
+        if (renderer != null) {
+            // The attempt was already recorded at launch; add one more strike so
+            // a native failure is treated like any other crash.
+            recordLaunchAttempt(renderer);
+        }
+        if (activity == null) return;
+
+        String safe;
+        try {
+            safe = renderer == null ? "opengles2" : safeRenderer(activity, renderer);
+        } catch (Throwable ignored) {
+            safe = "opengles2";
+        }
+
+        try {
+            if (LauncherProfiles.mainProfileJson == null) LauncherProfiles.load();
+            MinecraftProfile profile = LauncherProfiles.getCurrentProfile();
+            profile.pojavRendererName = safe;
+            LauncherProfiles.write();
+            resetAllForProfile(currentProfileKey());
+            Tools.releaseRenderersCache();
+            Tools.LOCAL_RENDERER = safe;
+            Log.i(TAG, "Native fallback: switched " + renderer + " -> " + safe);
+        } catch (Throwable ignored) {}
+
+        final String safeLabel = rendererLabel(activity, safe);
+        activity.runOnUiThread(() -> {
+            if (activity.isFinishing()) return;
+            new android.app.AlertDialog.Builder(activity)
+                    .setTitle(R.string.renderer_safe_mode_title)
+                    .setMessage(activity.getString(R.string.renderer_native_fallback_message, safeLabel))
+                    .setCancelable(false)
+                    .setPositiveButton(android.R.string.ok, (d, w) -> activity.finish())
+                    .show();
+        });
+    }
+}
```

---

## `app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/MainActivity.java`

```diff
--- a/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/MainActivity.java
+++ b/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/MainActivity.java
@@ -995,6 +995,11 @@
             Tools.releaseRenderersCache();
         }
 
+        // Safe Mode: two consecutive crashes with the same renderer trigger a
+        // one-tap switch before the JVM is allowed to start again.
+        Tools.LOCAL_RENDERER = net.kdt.pojavlaunch.utils.RendererSafety
+                .maybeSwitchRenderer(this, minecraftProfile, Tools.LOCAL_RENDERER);
+
         // MCL-3732 Mitigation
         // I don't trust the bug tracker. 'server-resource-pack" was removed in 1.20.3-pre3
         // so we use 12 to detect that. We still generate till 1.20.5 else we don't cover
```

---

## `app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/Tools.java`

```diff
--- a/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/Tools.java
+++ b/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/Tools.java
@@ -554,6 +554,9 @@
         String args = LauncherPreferences.PREF_CUSTOM_JAVA_ARGS;
         if(Tools.isValidString(minecraftProfile.javaArgs)) args = minecraftProfile.javaArgs;
         FFmpegPlugin.discover(activity);
+        // Safe Mode bookkeeping: persist this attempt before the JVM starts so
+        // even a native-only crash is still counted on the next launch.
+        net.kdt.pojavlaunch.utils.RendererSafety.recordLaunchAttempt(Tools.LOCAL_RENDERER);
         try {
             JREUtils.launchJavaVM(activity, runtime, gamedir, javaArgList, args, minecraftAccount);
         } finally {
```

---

## `app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/utils/JREUtils.java`

```diff
--- a/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/utils/JREUtils.java
+++ b/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/utils/JREUtils.java
@@ -656,7 +656,15 @@
             }
             Logger.appendToLog("=== END JVM ARGS ===");
 
-            final int exitCode = VMLauncher.launchJVM(userArgs.toArray(new String[0]));
+            final int exitCode;
+            try {
+                exitCode = VMLauncher.launchJVM(userArgs.toArray(new String[0]));
+            } catch (Throwable nativeFailure) {
+                // JNI/native GL bootstrap failed before the JVM could run:
+                // record it and let the Safe Mode fallback update the profile.
+                RendererSafety.handleNativeFailure(activity, nativeFailure);
+                return;
+            }
             Logger.appendToLog("Java Exit code: " + exitCode);
             if (exitCode != 0) {
                 net.kdt.pojavlaunch.Tools.captureCrashLog();
@@ -665,6 +673,8 @@
                 // enough time to display the dedicated crash-analysis activity.
                 return;
             }
+            // Clean exit: the renderer worked, so clear its crash streak.
+            RendererSafety.resetCrashCount(Tools.LOCAL_RENDERER);
         } finally {
             if (shouldStopLocalSkinServerAfterLaunch && net.kdt.pojavlaunch.yggdrasil.LocalYggdrasilServer.getPort() > 0) {
                 net.kdt.pojavlaunch.yggdrasil.LocalYggdrasilServer.stop();
```

---

## `app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/MinecraftGLSurface.java`

```diff
--- a/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/MinecraftGLSurface.java
+++ b/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/MinecraftGLSurface.java
@@ -43,6 +43,7 @@
 import net.kdt.pojavlaunch.prefs.LauncherPreferences;
 import net.kdt.pojavlaunch.utils.JREUtils;
 import net.kdt.pojavlaunch.utils.MCOptionUtils;
+import net.kdt.pojavlaunch.utils.RendererSafety;
 import net.kdt.pojavlaunch.utils.TouchControllerUtils;
 
 import org.libsdl.app.SDL;
@@ -548,7 +549,17 @@
         MCOptionUtils.save();
         getMcScale();
 
-        JREUtils.setupBridgeWindow(surface);
+        try {
+            JREUtils.setupBridgeWindow(surface);
+        } catch (Throwable nativeFailure) {
+            // The surface/EGL bridge failed before the JVM started. Switch the
+            // profile to a safe renderer and stop here instead of hard-crashing.
+            Context context = getContext();
+            if (context instanceof Activity) {
+                RendererSafety.handleNativeFailure((Activity) context, nativeFailure);
+            }
+            return;
+        }
 
         new Thread(() -> {
             try {
```

---

## `app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/fragments/ProfileEditorFragment.java`

```diff
--- a/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/fragments/ProfileEditorFragment.java
+++ b/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/fragments/ProfileEditorFragment.java
@@ -298,7 +298,14 @@
         mSaveButton.setOnClickListener(v -> {
             if (mTempProfile == null) return;
             // 1) Read inputs on the main thread (touching UI state)
+            String previousRenderer = mTempProfile.pojavRendererName;
             readInputsFromUi();
+            // A deliberate renderer change clears the Safe Mode crash streak.
+            if (!java.util.Objects.equals(previousRenderer, mTempProfile.pojavRendererName)) {
+                net.kdt.pojavlaunch.utils.RendererSafety.resetAllForProfile(
+                        mProfileKey != null ? mProfileKey
+                                : net.kdt.pojavlaunch.utils.RendererSafety.currentProfileKey());
+            }
             // Apply pending background image from async encoding (race condition fix)
             String pendingBg = mEncodedBackgroundUri;
             if (pendingBg != null && mTempProfile != null) {
```

---

## `app_pojavlauncher/src/main/res/values/strings.xml`

```diff
--- a/app_pojavlauncher/src/main/res/values/strings.xml
+++ b/app_pojavlauncher/src/main/res/values/strings.xml
@@ -258,6 +258,11 @@
     <string name="allocated_ram">Allocated RAM</string>
     <string name="pedit_java_runtime">Java Runtime</string>
     <string name="pedit_renderer">Renderer</string>
+    <string name="renderer_safe_mode_title">Switch to a safe renderer?</string>
+    <string name="renderer_safe_mode_message">Minecraft crashed twice with %1$s. Switch this profile to %2$s? Your profile will be updated.</string>
+    <string name="renderer_safe_mode_switch">Yes, switch</string>
+    <string name="renderer_safe_mode_keep">No, keep it</string>
+    <string name="renderer_native_fallback_message">The graphics renderer failed to start. Zero Launcher switched this profile to %1$s — reopen the game to try again.</string>
     <string name="arc_capes_title">Cosmetica Capes</string>
     <string name="arc_capes_desc">Enables capes from Cosmetica (previously Arc). For more information please visit https://cosmetica.cc. Requires OptiFine.</string>
     <string name="color_default_hex" translatable="false">FFFF0000</string>
```
