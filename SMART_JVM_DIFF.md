# Smart JVM & Hardware Performance Tuning — Planned Diff

**Status: NOT applied.** This change set was prepared in a temporary detached worktree from commit `aff6447`. The main working tree in `~/Zero-Launcher` is untouched.

**Files changed:** 2 files, 204 insertions(+), 22 deletions(-)

- `app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/performance/JvmPolicy.java`
- `app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/utils/JREUtils.java`

**Behavior**

- `JREUtils.getSmartJvmArgs(Context)` returns hardware-derived `-Xmx` + GC flags.
- Heap uses `ActivityManager.MemoryInfo.totalMem`:
  - `< 4 GB` → `-Xmx1024M`
  - `4–6 GB` → `-Xmx2048M`
  - `6–8 GB` → `-Xmx3072M`
  - `>= 8 GB` → `-Xmx4096M`
- GC uses API level: `>= 29` → `-XX:+UseG1GC`, otherwise `-XX:+UseSerialGC`.
- A custom `-Xmx` from `MinecraftProfile.javaArgs` is detected before the purge and preserved. Smart heap/GC is only injected when no custom `-Xmx` exists.
- GPU detection uses `GLES20.glGetString(GLES20.GL_RENDERER)` with a `GLInfoUtils` fallback when no GL context is current: Adreno defaults to Zink; Mali defaults to GL4ES/Krypton, then MobileGlues (ANGLE). Global/per-profile explicit renderer choices still win.

> Note: when no custom `-Xmx` is present, the smart heap replaces the previous `PREF_RAM_ALLOCATION` / `PerformancePolicy.maxHeapMb` heap selection. The performance policy still supplies non-GC flags when a custom `-Xmx` is present, but the smart path intentionally owns the GC choice.

**Verification:** `git diff --check` is clean. Gradle compile was not run because this environment has no Android SDK / `local.properties`.

```diff
diff --git a/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/performance/JvmPolicy.java b/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/performance/JvmPolicy.java
index 1eaeb21..9526301 100644
--- a/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/performance/JvmPolicy.java
+++ b/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/performance/JvmPolicy.java
@@ -1,5 +1,9 @@
 package net.kdt.pojavlaunch.performance;
 
+import android.app.ActivityManager;
+import android.content.Context;
+import android.os.Build;
+
 import java.util.ArrayList;
 import java.util.Collections;
 import java.util.List;
@@ -9,8 +13,59 @@ import java.util.List;
  */
 public final class JvmPolicy {
 
+    private static final long GB = 1024L * 1024L * 1024L;
+
     private JvmPolicy() {}
 
+    /**
+     * Hardware-derived heap ceiling used only when the profile did not provide its own -Xmx.
+     * <pre>
+     *   &lt; 4 GB  -&gt; 1024 MB
+     *   4-6 GB   -&gt; 2048 MB
+     *   6-8 GB   -&gt; 3072 MB
+     *   &gt;= 8 GB -&gt; 4096 MB
+     * </pre>
+     */
+    public static int smartHeapMb(long totalMemBytes) {
+        if (totalMemBytes < 4L * GB) return 1024;
+        if (totalMemBytes < 6L * GB) return 2048;
+        if (totalMemBytes < 8L * GB) return 3072;
+        return 4096;
+    }
+
+    public static int smartHeapMb(Context context) {
+        return smartHeapMb(totalMemoryBytes(context));
+    }
+
+    /** G1 on Android 10+ (API 29); SerialGC on older devices. */
+    public static String smartGcFlag(int sdkInt) {
+        return sdkInt >= 29 ? "-XX:+UseG1GC" : "-XX:+UseSerialGC";
+    }
+
+    /**
+     * Smart heap + GC defaults for devices that did not provide a custom -Xmx.
+     * Returned as a list so the launch path can append it exactly like user args.
+     */
+    public static List<String> smartFlags(Context context) {
+        List<String> out = new ArrayList<>(2);
+        out.add("-Xmx" + smartHeapMb(context) + "M");
+        out.add(smartGcFlag(Build.VERSION.SDK_INT));
+        return Collections.unmodifiableList(out);
+    }
+
+    private static long totalMemoryBytes(Context context) {
+        if (context == null) return 0L;
+        try {
+            ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
+            if (am == null) return 0L;
+            ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
+            am.getMemoryInfo(info);
+            return info.totalMem;
+        } catch (Throwable ignored) {
+            return 0L;
+        }
+    }
+
     public static List<String> flagsFor(PerformancePolicy policy) {
         if (policy == null) return Collections.emptyList();
         List<String> out = new ArrayList<>();
diff --git a/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/utils/JREUtils.java b/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/utils/JREUtils.java
index c7dcd72..a3ee6ec 100644
--- a/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/utils/JREUtils.java
+++ b/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/utils/JREUtils.java
@@ -13,6 +13,7 @@ import static net.kdt.pojavlaunch.prefs.LauncherPreferences.PREF_ZINK_PREFER_SYS
 
 import android.app.*;
 import android.content.*;
+import android.opengl.GLES20;
 import android.os.Build;
 import android.system.*;
 import android.util.*;
@@ -26,6 +27,8 @@ import java.io.*;
 import java.util.*;
 import net.kdt.pojavlaunch.*;
 import net.kdt.pojavlaunch.value.MinecraftAccount;
+import net.kdt.pojavlaunch.value.launcherprofiles.LauncherProfiles;
+import net.kdt.pojavlaunch.value.launcherprofiles.MinecraftProfile;
 import net.kdt.pojavlaunch.extra.ExtraConstants;
 import net.kdt.pojavlaunch.extra.ExtraCore;
 import net.kdt.pojavlaunch.lifecycle.LifecycleAwareAlertDialog;
@@ -467,13 +470,20 @@ public class JREUtils {
         // Resolve/fallback the renderer before exporting renderer-specific
         // environment variables. Previously a failed Zink/Gallium dlopen left
         // its Mesa variables active even after falling back to Krypton.
+        // GPU-aware default: Adreno -> Zink, Mali -> GL4ES/ANGLE, unless the
+        // user explicitly chose a global or per-profile renderer.
+        applySmartRendererDefault(activity);
         final String graphicsLib = loadGraphicsLibrary();
         setJavaEnvironment(activity, runtimeHome);
         List<String> userArgs = getJavaArgs(activity, runtimeHome, userArgsString);
 
+        // A -Xmx supplied by the profile/user is authoritative. Detect it before the
+        // purge below so the smart hardware heap never overwrites an explicit choice.
+        boolean hasCustomXmx = hasArgPrefix(userArgs, "-Xmx");
+
         //Remove arguments that can interfere with the good working of the launcher
         purgeArg(userArgs,"-Xms");
-        purgeArg(userArgs,"-Xmx");
+        if (!hasCustomXmx) purgeArg(userArgs,"-Xmx");
         purgeArg(userArgs,"-d32");
         purgeArg(userArgs,"-d64");
         purgeArg(userArgs, "-Xint");
@@ -487,35 +497,35 @@ public class JREUtils {
         purgeArg(userArgs, "-XX:ActiveProcessorCount");
 
         //Add automatically generated args
-        // Per-profile RAM was removed (Phase 5) — the global launcher setting rules.
         net.kdt.pojavlaunch.performance.PerformancePolicy perfPolicy =
                 net.kdt.pojavlaunch.performance.PerformancePolicy.current();
-        int effectiveRam = LauncherPreferences.PREF_RAM_ALLOCATION;
-        if (effectiveRam < 256) {
-            throw new IllegalArgumentException("Selected Minecraft RAM is invalid: " + effectiveRam + " MB");
+
+        // Smart hardware defaults are only a fallback: a profile/user -Xmx always wins.
+        List<String> smartJvmArgs = getSmartJvmArgs(activity);
+        int smartHeapMb = parseXmxMb(smartJvmArgs, 1024);
+        String smartGc = firstGcFlag(smartJvmArgs);
+
+        int heapForInitialRam;
+        if (hasCustomXmx) {
+            heapForInitialRam = parseXmxMb(userArgs, 1024);
+            Log.i("ProfileLaunch", "Custom -Xmx found; preserving it and skipping smart JVM heap/GC");
+        } else {
+            heapForInitialRam = smartHeapMb;
+            Log.i("ProfileLaunch", "Smart JVM heap: -Xmx" + smartHeapMb
+                    + "M from device total memory");
         }
-        // Exact user selection: warnings happen before launch, never by silently
-        // clamping the final JVM heap behind the user's back.
         // Do not commit the whole Xmx heap at startup. On Android, Xms=Xmx plus
         // AlwaysPreTouch competes with the GPU/OS and can trigger LMK or long
         // first-frame stalls. Grow from a modest, aligned initial heap instead.
-        if (perfPolicy != null && perfPolicy.heapBiasPercent > 0) {
-            // A performance profile may only ever hand out MORE heap than the user asked for, and
-            // only up to the launcher's own safety ceiling. It never takes heap away.
-            int ceiling = Tools.getMaximumRamAllocation(activity);
-            int biased = Math.min(perfPolicy.maxHeapMb, ceiling);
-            if (biased > effectiveRam) {
-                Log.i("ProfileLaunch", "Performance policy " + perfPolicy.mode.key
-                        + " raised the heap to " + biased + " MB (user asked for " + effectiveRam + ")");
-                effectiveRam = biased;
-            }
-        }
-        int initialRam = Math.max(256, Math.min(1024, effectiveRam / 2));
+        int initialRam = Math.max(256, Math.min(1024, heapForInitialRam / 2));
         initialRam = Math.max(256, (initialRam / 128) * 128);
         userArgs.add("-Xms" + initialRam + "M");
-        userArgs.add("-Xmx" + effectiveRam + "M");
+        if (!hasCustomXmx) {
+            userArgs.add("-Xmx" + smartHeapMb + "M");
+        }
         Log.i("ProfileLaunch", "Effective JVM RAM: -Xms" + initialRam
-                + "M -Xmx" + effectiveRam + "M (mobile adaptive heap)");
+                + "M -Xmx" + (hasCustomXmx ? "custom (" + heapForInitialRam + "M)" : smartHeapMb + "M")
+                + " (smart hardware heap)");
 
         // ── CS PERFORMANCE ENGINE ──
         // Every argument comes from the one resolved policy, and the purge of the managed prefixes
@@ -524,7 +534,13 @@ public class JREUtils {
         // documented escape hatch — it means "let the JVM decide" and is now actually honoured.
         String gcVariant = LauncherPreferences.DEFAULT_PREF.getString("developer_gc_variant", "current_cs");
         for (String prefix : MANAGED_JVM_PREFIXES) purgeArg(userArgs, prefix);
-        if (perfPolicy == null) {
+        if (!hasCustomXmx) {
+            // Hardware-smart GC: G1 on Android 10+ (API 29), SerialGC on older devices.
+            // Added after the purge so the smart choice wins over any stale user flag.
+            userArgs.add(smartGc);
+            userArgs.add("-XX:+PerfDisableSharedMem");
+            Log.i("ProfileLaunch", "Smart JVM GC: " + smartGc + " (API " + Build.VERSION.SDK_INT + ")");
+        } else if (perfPolicy == null) {
             userArgs.add("-XX:+UseG1GC");
             userArgs.add("-XX:MaxGCPauseMillis=100");
             userArgs.add("-XX:+PerfDisableSharedMem");
@@ -756,6 +772,117 @@ public class JREUtils {
         return parsedArguments;
     }
 
+    /**
+     * Smart JVM defaults for devices that did not provide a custom -Xmx.
+     * Heap comes from ActivityManager.MemoryInfo.totalMem; GC comes from the API level.
+     */
+    public static List<String> getSmartJvmArgs(Context context) {
+        return net.kdt.pojavlaunch.performance.JvmPolicy.smartFlags(context);
+    }
+
+    /** Raw GL_RENDERER string, or null when no GL context is available yet. */
+    public static String getGpuRendererString() {
+        try {
+            String renderer = GLES20.glGetString(GLES20.GL_RENDERER);
+            if (renderer != null) return renderer;
+        } catch (Throwable ignored) {}
+        // No current context: GLInfoUtils creates a short-lived EGL context.
+        try {
+            GLInfoUtils.GLInfo info = GLInfoUtils.getGlInfo();
+            return info != null ? info.renderer : null;
+        } catch (Throwable ignored) {
+            return null;
+        }
+    }
+
+    /**
+     * Hardware-aware renderer default: Adreno -> Zink, Mali -> GL4ES/Krypton or
+     * MobileGlues (ANGLE). Returns null for unknown GPUs or when nothing is compatible.
+     */
+    public static String getSmartRendererForGpu(Context context) {
+        String gpu = getGpuRendererString();
+        if (gpu == null) return null;
+        String lower = gpu.toLowerCase(Locale.ROOT);
+        if (lower.contains("adreno")) {
+            return firstCompatibleRenderer(context,
+                    "opengles3_desktopgl_zink_kopper", "opengles3_KW", "opengles_mobileglues");
+        }
+        if (lower.contains("mali")) {
+            return firstCompatibleRenderer(context,
+                    "opengles3_KW", "opengles_mobileglues", "opengles2");
+        }
+        return null;
+    }
+
+    private static String firstCompatibleRenderer(Context context, String... candidates) {
+        if (context == null) return null;
+        for (String candidate : candidates) {
+            if (Tools.checkRendererCompatible(context, candidate)) return candidate;
+        }
+        return null;
+    }
+
+    /**
+     * Only overrides the renderer when the user left it on "auto" and the current
+     * profile does not carry an explicit renderer choice.
+     */
+    private static void applySmartRendererDefault(Context context) {
+        if (context == null) return;
+        if (!"auto".equals(LauncherPreferences.PREF_DEFAULT_RENDERER)) return;
+        try {
+            MinecraftProfile profile = LauncherProfiles.getCurrentProfile();
+            if (profile != null && Tools.isValidString(profile.pojavRendererName)) return;
+        } catch (Throwable ignored) {}
+        String smart = getSmartRendererForGpu(context);
+        if (smart != null) {
+            LOCAL_RENDERER = smart;
+            Log.i("RENDER_LIBRARY", "GPU-aware renderer default: " + smart
+                    + " (" + getGpuRendererString() + ")");
+        }
+    }
+
+    private static boolean hasArgPrefix(List<String> argList, String argStart) {
+        for (String arg : argList) {
+            if (arg.startsWith(argStart)) return true;
+        }
+        return false;
+    }
+
+    private static int parseXmxMb(List<String> args, int fallback) {
+        for (String arg : args) {
+            if (arg.startsWith("-Xmx")) return parseXmxMb(arg, fallback);
+        }
+        return fallback;
+    }
+
+    private static int parseXmxMb(String arg, int fallback) {
+        if (arg == null || !arg.startsWith("-Xmx")) return fallback;
+        String value = arg.substring(4).trim();
+        if (value.isEmpty()) return fallback;
+        char suffix = value.charAt(value.length() - 1);
+        try {
+            if (suffix == 'G' || suffix == 'g') {
+                return (int) (Long.parseLong(value.substring(0, value.length() - 1)) * 1024L);
+            }
+            if (suffix == 'M' || suffix == 'm') {
+                return Integer.parseInt(value.substring(0, value.length() - 1));
+            }
+            if (suffix == 'K' || suffix == 'k') {
+                return Math.max(1, Integer.parseInt(value.substring(0, value.length() - 1)) / 1024);
+            }
+            return Math.max(1, (int) (Long.parseLong(value) / (1024L * 1024L)));
+        } catch (NumberFormatException ignored) {
+            return fallback;
+        }
+    }
+
+    private static String firstGcFlag(List<String> args) {
+        for (String arg : args) {
+            if (arg.startsWith("-XX:+Use") && arg.endsWith("GC")) return arg;
+        }
+        return "-XX:+UseG1GC";
+    }
+
     /**
      * Open the render library in accordance to the settings.
      * It will fallback if it fails to load the library.
```

## Next step

Apply this exact change set to `~/Zero-Launcher`, then compile with an Android SDK available:

```bash
cd ~/Zero-Launcher
./gradlew :app_pojavlauncher:compileDebugJavaWithJavac
```
