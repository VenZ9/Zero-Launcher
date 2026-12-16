package net.kdt.pojavlaunch.launch;

import android.app.Activity;
import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import net.kdt.pojavlaunch.Architecture;
import net.kdt.pojavlaunch.JMinecraftVersionList;
import net.kdt.pojavlaunch.PojavApplication;
import net.kdt.pojavlaunch.R;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.multirt.MultiRTUtils;
import net.kdt.pojavlaunch.multirt.Runtime;
import net.kdt.pojavlaunch.prefs.LauncherPreferences;
import net.kdt.pojavlaunch.utils.GLInfoUtils;
import net.kdt.pojavlaunch.utils.ProfileDetection;
import net.kdt.pojavlaunch.value.launcherprofiles.MinecraftProfile;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pre-launch validation check for Java runtime compatibility and renderer/GPU
 * compatibility. Shows an Obsidian-themed confirmation dialog with a
 * "Launch Anyway" option when mismatches are found.
 */
public final class LaunchFlightCheck {
    private static final Pattern MC_NUMERIC_PATTERN =
            Pattern.compile("(\\d+)\\.(\\d+)(?:\\.(\\d+))?");
    private static final Pattern SNAPSHOT_PATTERN =
            Pattern.compile("^(\\d{2})w(\\d{2})");

    private static volatile boolean sCheckInProgress = false;

    private LaunchFlightCheck() {}

    public static void run(@NonNull Activity activity,
                           @NonNull MinecraftProfile profile,
                           @NonNull String versionId,
                           @Nullable JMinecraftVersionList.Version mcVersion,
                           @NonNull Runnable onProceed) {
        if (sCheckInProgress) return;
        sCheckInProgress = true;
        final Context appContext = activity.getApplicationContext();

        PojavApplication.sExecutorService.execute(() -> {
            List<String> warnings;
            String displayMc;
            try {
                String detectedMc = ProfileDetection.getMcVersion(profile);
                if (detectedMc == null || detectedMc.isEmpty()) {
                    detectedMc = ProfileDetection.extractMcFromVersionId(versionId);
                }
                if (detectedMc == null || detectedMc.isEmpty()) {
                    detectedMc = versionId;
                }
                displayMc = detectedMc;
                warnings = collectWarnings(appContext, profile, versionId, detectedMc, mcVersion);
            } catch (Throwable t) {
                warnings = new ArrayList<>();
                displayMc = versionId;
            }

            final List<String> finalWarnings = warnings;
            final String finalDisplayMc = displayMc;
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) {
                    sCheckInProgress = false;
                    return;
                }
                if (finalWarnings.isEmpty()) {
                    sCheckInProgress = false;
                    onProceed.run();
                    return;
                }

                String profileTitle = (profile.name != null && !profile.name.isEmpty())
                        ? profile.name : versionId;
                StringBuilder msg = new StringBuilder();
                msg.append("Checks for ").append(profileTitle)
                        .append(" (MC ").append(finalDisplayMc).append("):\n\n");
                for (String w : finalWarnings) {
                    msg.append("• ").append(w).append("\n\n");
                }

                AlertDialog dialog = new AlertDialog.Builder(activity, R.style.ZeroAlertDialog)
                        .setTitle("Pre-Launch Flight Check")
                        .setMessage(msg.toString().trim())
                        .setPositiveButton("Launch Anyway", (d, which) -> {
                            sCheckInProgress = false;
                            onProceed.run();
                        })
                        .setNegativeButton(android.R.string.cancel, (d, which) -> sCheckInProgress = false)
                        .setOnCancelListener(d -> sCheckInProgress = false)
                        .create();
                dialog.setOnDismissListener(d -> sCheckInProgress = false);
                dialog.show();
            });
        });
    }

    @NonNull
    static List<String> collectWarnings(@NonNull Context appContext,
                                        @NonNull MinecraftProfile profile,
                                        @NonNull String versionId,
                                        @NonNull String mcVersionString,
                                        @Nullable JMinecraftVersionList.Version mcVersion) {
        List<String> warnings = new ArrayList<>();

        int[] parsed = parseMcVersionNumbers(mcVersionString);
        int jsonJava = extractJavaRequirementFromJson(versionId, mcVersionString, mcVersion);
        int requiredJava = computeMinimumJavaVersion(parsed, mcVersionString, jsonJava);

        // 1. Architecture & Java Runtime verification
        if (Architecture.is32BitsDevice() && parsed != null && parsed[0] >= 26) {
            warnings.add("32-bit Device Unsupported for MC " + mcVersionString
                    + ": Minecraft 26.x+ requires a 64-bit device and runtime (Java "
                    + requiredJava + "+).");
        }
        String selectedRtName = Tools.getSelectedRuntime(profile);
        Runtime selectedRt = selectedRtName != null ? MultiRTUtils.forceReread(selectedRtName) : null;
        if (selectedRt == null || selectedRt.versionString == null || selectedRt.javaVersion <= 0) {
            warnings.add("Selected Java runtime is missing or invalid. Minecraft "
                    + mcVersionString + " requires Java " + requiredJava + "+.");
        } else if (selectedRt.javaVersion < requiredJava) {
            warnings.add("Java Runtime Mismatch: Selected runtime \"" + selectedRt.name
                    + "\" is Java " + selectedRt.javaVersion + ", but Minecraft "
                    + mcVersionString + " requires Java " + requiredJava + "+.");
        }

        // 2. Renderer & GPU compatibility verification
        String renderer = Tools.isValidString(profile.pojavRendererName)
                ? profile.pojavRendererName
                : LauncherPreferences.PREF_DEFAULT_RENDERER;
        if (renderer == null || renderer.isEmpty()) renderer = "auto";

        GLInfoUtils.GLInfo gpu = null;
        try {
            gpu = GLInfoUtils.getGlInfo();
        } catch (Throwable ignored) {}

        String gpuName = (gpu != null && gpu.renderer != null && !gpu.renderer.isEmpty())
                ? gpu.renderer : "this GPU";
        boolean isModernMc = parsed == null || isAtLeast(parsed, 1, 17, 0);
        boolean isModernGpu = isModernGpu(gpu);

        if ("opengles2".equals(renderer)) {
            if (isModernGpu || isModernMc) {
                warnings.add("Renderer Warning (GL4ES): GL4ES (OpenGL ES 2) is poorly suited for "
                        + gpuName + (isModernMc ? " and Minecraft " + mcVersionString : "")
                        + ". Consider MobileGlues or LTW/Zink.");
            }
        } else if ("opengles_mobileglues".equals(renderer) && parsed != null && !isModernMc) {
            warnings.add("Renderer Mismatch (MobileGlues): MobileGlues targets Minecraft 1.17+, "
                    + "but this profile uses " + mcVersionString + ". GL4ES is safer for legacy versions.");
        } else if (!"auto".equals(renderer) && !Tools.checkRendererCompatible(appContext, renderer)) {
            warnings.add("Incompatible Renderer: \"" + renderer + "\" is not supported on "
                    + gpuName + " or this device ABI.");
        } else if ((renderer.contains("ltw") || renderer.contains("opengles3"))
                && gpu != null && gpu.glesMajorVersion > 0 && gpu.glesMajorVersion < 3) {
            warnings.add("OpenGL ES 3 Required: \"" + renderer + "\" needs OpenGL ES 3.0+, "
                    + "but device reported OpenGL ES " + gpu.glesMajorVersion + ".");
        }

        // 3. Mod-set sanity. Filename heuristics only - cheap enough for launch,
        // and honest about being a guess in the wording.
        try {
            File gameDir = Tools.getGameDirPath(profile);
            File modsDir = gameDir == null ? null : new File(gameDir, "mods");
            File[] jars = modsDir == null ? null : modsDir.listFiles(
                    (d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".jar"));
            if (jars != null && jars.length > 0) {
                boolean fabricApi = false, hasSodium = false, hasIris = false;
                boolean hasFabricMod = false, hasForgeMod = false, hasNeoForgeMod = false;
                for (File jar : jars) {
                    String n = jar.getName().toLowerCase(Locale.ROOT);
                    if (n.contains("fabric-api") || n.contains("fabric_api")) fabricApi = true;
                    if (n.contains("sodium")) hasSodium = true;
                    if (n.contains("iris")) hasIris = true;
                    if (n.contains("neoforge")) hasNeoForgeMod = true;
                    else if (n.contains("forge")) hasForgeMod = true;
                    if (n.contains("fabric") || n.contains("quilt")) hasFabricMod = true;
                }
                if (hasFabricMod && (hasForgeMod || hasNeoForgeMod)) {
                    warnings.add("Mixed mod loaders: the mods folder looks like it contains both Fabric/Quilt "
                            + "and Forge/NeoForge mods. Only one loader family can be active - remove the others.");
                }
                if (hasFabricMod && !fabricApi) {
                    warnings.add("Fabric API is not installed. Most Fabric mods fail to start without it - "
                            + "install Fabric API for this Minecraft version.");
                }
                if ((hasSodium || hasIris) && renderer.startsWith("opengles")
                        && !renderer.contains("mobileglues")) {
                    warnings.add("Sodium/Iris detected with \"" + renderer + "\". They need a modern OpenGL "
                            + "renderer - use MobileGlues or Zink instead of GL4ES/LTW.");
                }
            }
        } catch (Throwable ignored) {}

        return warnings;
    }

    private static int extractJavaRequirementFromJson(@NonNull String versionId,
                                                      @NonNull String mcVersionString,
                                                      @Nullable JMinecraftVersionList.Version mcVersion) {
        int fromListed = readJavaField(mcVersion);
        if (fromListed > 0) return fromListed;
        try {
            JMinecraftVersionList.Version local = Tools.getVersionInfo(versionId);
            int v = readJavaField(local);
            if (v > 0) return v;
            if (local != null && local.inheritsFrom != null && !local.inheritsFrom.isEmpty()) {
                int baseV = readJavaField(Tools.getVersionInfo(local.inheritsFrom));
                if (baseV > 0) return baseV;
            }
        } catch (Throwable ignored) {}
        try {
            if (!mcVersionString.equals(versionId)) {
                int mcV = readJavaField(Tools.getVersionInfo(mcVersionString));
                if (mcV > 0) return mcV;
            }
        } catch (Throwable ignored) {}
        return 0;
    }

    private static int readJavaField(@Nullable JMinecraftVersionList.Version v) {
        if (v == null || v.javaVersion == null) return 0;
        return Math.max(v.javaVersion.majorVersion, v.javaVersion.version);
    }

    static int computeMinimumJavaVersion(@Nullable int[] mcNums,
                                         @NonNull String rawMc,
                                         int jsonJavaRequirement) {
        int minFromMc = 8;
        if (mcNums != null) {
            int major = mcNums[0];
            int minor = mcNums[1];
            int patch = mcNums[2];
            if (major >= 26) {
                minFromMc = 21;
            } else if (major == 1) {
                if (minor > 20 || (minor == 20 && patch >= 5)) {
                    minFromMc = 21;
                } else if (minor >= 18) {
                    minFromMc = 17;
                } else if (minor == 17) {
                    minFromMc = 16;
                } else {
                    minFromMc = 8;
                }
            }
        } else {
            Matcher snap = SNAPSHOT_PATTERN.matcher(rawMc.trim().toLowerCase(Locale.ROOT));
            if (snap.find()) {
                try {
                    int yr = Integer.parseInt(snap.group(1));
                    int wk = Integer.parseInt(snap.group(2));
                    if (yr > 24 || (yr == 24 && wk >= 14)) minFromMc = 21;
                    else if (yr >= 22 || (yr == 21 && wk >= 44)) minFromMc = 17;
                    else if (yr == 21 && wk >= 19) minFromMc = 16;
                } catch (NumberFormatException ignored) {}
            }
        }
        return Math.max(minFromMc, jsonJavaRequirement);
    }

    @Nullable
    private static int[] parseMcVersionNumbers(@Nullable String mc) {
        if (mc == null) return null;
        Matcher m = MC_NUMERIC_PATTERN.matcher(mc);
        if (!m.find()) return null;
        try {
            int major = Integer.parseInt(m.group(1));
            int minor = Integer.parseInt(m.group(2));
            int patch = m.group(3) != null ? Integer.parseInt(m.group(3)) : 0;
            return new int[]{major, minor, patch};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static boolean isAtLeast(@NonNull int[] ver, int major, int minor, int patch) {
        if (ver[0] != major) return ver[0] > major;
        if (ver[1] != minor) return ver[1] > minor;
        return ver[2] >= patch;
    }

    private static boolean isModernGpu(@Nullable GLInfoUtils.GLInfo gpu) {
        if (gpu == null) return false;
        if (gpu.glesMajorVersion >= 3 || gpu.isAdreno()) return true;
        if (gpu.renderer == null) return false;
        String r = gpu.renderer.toLowerCase(Locale.ROOT);
        return r.contains("mali") || r.contains("immortalis")
                || r.contains("xclipse") || r.contains("powervr") || r.contains("vulkan");
    }
}
