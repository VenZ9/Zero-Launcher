package net.kdt.pojavlaunch.zero.profiles;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.multirt.MultiRTUtils;
import net.kdt.pojavlaunch.multirt.Runtime;
import net.kdt.pojavlaunch.prefs.LauncherPreferences;
import net.kdt.pojavlaunch.utils.ProfileDetection;
import net.kdt.pojavlaunch.value.launcherprofiles.LauncherProfiles;
import net.kdt.pojavlaunch.value.launcherprofiles.MinecraftProfile;
import net.kdt.pojavlaunch.zero.core.ZeroError;
import net.kdt.pojavlaunch.zero.core.ZeroResult;
import net.kdt.pojavlaunch.zero.core.ZeroStorageRoots;
import net.kdt.pojavlaunch.zero.core.contracts.ProfileContracts;
import net.kdt.pojavlaunch.zero.core.contracts.ZeroSystemServices;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Android adapter connecting Zero Profiles to {@link LauncherProfiles},
 * {@link MultiRTUtils}, {@link Tools}, and instance {@code options.txt}.
 */
public final class AndroidProfileBridge {

    private static volatile ZeroProfileManager sManager;

    private AndroidProfileBridge() {}

    @NonNull
    public static synchronized ZeroProfileManager getManager(@NonNull Context context) {
        if (sManager == null) {
            sManager = new ZeroProfileManager(ZeroStorageRoots.fromContext(context));
            ZeroSystemServices.Registry.registerProfiles(sManager);
        }
        return sManager;
    }

    @NonNull
    public static ZeroProfileValidator.EnvironmentProbe createProbe(@NonNull Context context) {
        final Context appCtx = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        return new ZeroProfileValidator.EnvironmentProbe() {
            @Override
            public boolean isRuntimeInstalled(@NonNull String runtimeName) {
                String clean = runtimeName.startsWith(Tools.LAUNCHERPROFILES_RTPREFIX)
                        ? runtimeName.substring(Tools.LAUNCHERPROFILES_RTPREFIX.length())
                        : runtimeName;
                try {
                    List<Runtime> list = MultiRTUtils.getInstalledRuntimes();
                    for (Runtime rt : list) {
                        if (rt != null && rt.name != null && rt.name.equals(clean)) {
                            return true;
                        }
                    }
                } catch (Throwable ignored) {}
                return false;
            }

            @Override
            public boolean isVersionInstalled(@NonNull String mcVersionId) {
                if (Tools.DIR_HOME_VERSION == null) return true;
                File vDir = new File(Tools.DIR_HOME_VERSION, mcVersionId);
                return vDir.isDirectory();
            }

            @Override
            public boolean isRendererSupported(@NonNull String rendererId) {
                try {
                    Tools.RenderersList list = Tools.getCompatibleRenderers(appCtx);
                    if (list != null && list.rendererIds != null) {
                        for (String id : list.rendererIds) {
                            if (rendererId.equals(id)) return true;
                        }
                        return false;
                    }
                } catch (Throwable ignored) {}
                return true;
            }

            @NonNull
            @Override
            public Set<String> getInstalledModIds(@Nullable String instanceGameDir) {
                Set<String> out = new HashSet<>();
                if (instanceGameDir == null) return out;
                File modsDir = new File(instanceGameDir, "mods");
                File[] files = modsDir.listFiles((d, name) -> name.toLowerCase(Locale.ROOT).endsWith(".jar"));
                if (files != null) {
                    for (File f : files) {
                        String n = f.getName().toLowerCase(Locale.ROOT);
                        out.add(n);
                        int dash = n.indexOf('-');
                        if (dash > 0) out.add(n.substring(0, dash));
                    }
                }
                return out;
            }

            @Override
            public boolean instanceExists(@NonNull String instanceKey) {
                LauncherProfiles.load();
                return LauncherProfiles.mainProfileJson != null
                        && LauncherProfiles.mainProfileJson.profiles != null
                        && LauncherProfiles.mainProfileJson.profiles.containsKey(instanceKey);
            }
        };
    }

    @NonNull
    public static ZeroProfileLinkService.InstanceStore createInstanceStore() {
        return new ZeroProfileLinkService.InstanceStore() {
            @Nullable
            @Override
            public ZeroProfileLinkService.InstanceDescriptor findInstance(@NonNull String instanceKey) {
                LauncherProfiles.load();
                if (LauncherProfiles.mainProfileJson == null || LauncherProfiles.mainProfileJson.profiles == null) {
                    return null;
                }
                MinecraftProfile p = LauncherProfiles.mainProfileJson.profiles.get(instanceKey);
                return p == null ? null : toDescriptor(instanceKey, p);
            }

            @NonNull
            @Override
            public List<ZeroProfileLinkService.InstanceDescriptor> listInstances() {
                LauncherProfiles.load();
                List<ZeroProfileLinkService.InstanceDescriptor> out = new ArrayList<>();
                for (Map.Entry<String, MinecraftProfile> entry : LauncherProfiles.getOrderedEntries()) {
                    if (entry.getKey() != null && entry.getValue() != null) {
                        out.add(toDescriptor(entry.getKey(), entry.getValue()));
                    }
                }
                return out;
            }

            @NonNull
            @Override
            public ZeroResult<ZeroProfileLinkService.InstanceDescriptor> createCompatibleInstance(
                    @NonNull ZeroProfileData.ProfileRecord profile) {
                try {
                    LauncherProfiles.load();
                    MinecraftProfile mp = MinecraftProfile.createTemplate();
                    mp.name = profile.name != null ? profile.name : "Zero Instance";
                    mp.lastVersionId = profile.mcVersionId != null
                            ? profile.mcVersionId : MinecraftProfile.DEFAULT_VERSION;
                    String key = LauncherProfiles.getFreeProfileKey();
                    String safeFolder = net.kdt.pojavlaunch.zero.core.ZeroId.sanitizeSlug(mp.name, "instance")
                            + "_" + key.substring(0, Math.min(6, key.length()));
                    mp.gameDir = "./custom_instances/" + safeFolder;
                    if (profile.runtimeName != null && !profile.runtimeName.isEmpty()) {
                        mp.javaDir = Tools.LAUNCHERPROFILES_RTPREFIX + stripRtPrefix(profile.runtimeName);
                    }
                    mp.javaArgs = profile.jvmArgs;
                    mp.pojavRendererName = profile.rendererId;
                    mp.controlFile = profile.controlFileName;
                    LauncherProfiles.mainProfileJson.profiles.put(key, mp);
                    LauncherProfiles.write();
                    return ZeroResult.ok(toDescriptor(key, mp));
                } catch (Throwable t) {
                    return ZeroResult.fail(ZeroError.fromException(
                            ZeroError.Code.IO_ERROR, "zero.profiles.bridge",
                            "Failed creating compatible instance", t));
                }
            }

            @NonNull
            @Override
            public ZeroResult<Void> updateInstanceFields(@NonNull ZeroProfileLinkService.InstanceDescriptor updated) {
                try {
                    LauncherProfiles.load();
                    MinecraftProfile mp = LauncherProfiles.mainProfileJson.profiles.get(updated.instanceKey);
                    if (mp == null) {
                        return ZeroResult.fail(ZeroError.Code.NOT_FOUND, "zero.profiles.bridge",
                                "Instance disappeared: " + updated.instanceKey);
                    }
                    if (updated.lastVersionId != null) mp.lastVersionId = updated.lastVersionId;
                    if (updated.javaDir != null) {
                        mp.javaDir = updated.javaDir.startsWith(Tools.LAUNCHERPROFILES_RTPREFIX)
                                ? updated.javaDir
                                : Tools.LAUNCHERPROFILES_RTPREFIX + updated.javaDir;
                    }
                    mp.javaArgs = updated.javaArgs;
                    mp.pojavRendererName = updated.rendererName;
                    mp.controlFile = updated.controlFile;
                    LauncherProfiles.write();

                    if (updated.gameDirPath != null && updated.optionsSnapshot != null && !updated.optionsSnapshot.isEmpty()) {
                        writeOptionsMerge(new File(updated.gameDirPath, "options.txt"), updated.optionsSnapshot);
                    }
                    return ZeroResult.ok(null);
                } catch (Throwable t) {
                    return ZeroResult.fail(ZeroError.fromException(
                            ZeroError.Code.IO_ERROR, "zero.profiles.bridge",
                            "Failed updating instance settings", t));
                }
            }
        };
    }

    @NonNull
    public static ZeroProfileData.ProfileRecord captureFromInstance(@NonNull String instanceKey,
                                                                    @NonNull MinecraftProfile mp,
                                                                    @NonNull ProfileContracts.BundleType type) {
        ZeroProfileData.ProfileRecord r = new ZeroProfileData.ProfileRecord();
        long now = System.currentTimeMillis();
        r.name = (mp.name == null || mp.name.trim().isEmpty()) ? "Captured Profile" : mp.name.trim();
        r.description = "Captured from instance (" + instanceKey + ")";
        r.bundleType = type;
        r.mcVersionId = (mp.lastVersionId == null || mp.lastVersionId.isEmpty())
                ? MinecraftProfile.DEFAULT_VERSION : mp.lastVersionId;
        r.modLoader = detectLoaderName(mp);
        r.runtimeName = mp.javaDir != null ? stripRtPrefix(mp.javaDir) : "auto";
        r.jvmArgs = mp.javaArgs;
        r.memoryMb = LauncherPreferences.PREF_RAM_ALLOCATION;
        r.rendererId = mp.pojavRendererName != null ? mp.pojavRendererName : LauncherPreferences.PREF_DEFAULT_RENDERER;
        r.controlFileName = mp.controlFile;
        r.linkedInstanceKey = instanceKey;
        r.createdAtEpochMs = now;
        r.updatedAtEpochMs = now;

        File gameDir = Tools.getGameDirPath(mp);
        if (gameDir != null) {
            r.graphicsSettings.putAll(readOptionsSubset(new File(gameDir, "options.txt")));
            File modsDir = new File(gameDir, "mods");
            File[] jars = modsDir.listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".jar"));
            if (jars != null) {
                for (File jar : jars) {
                    r.modReferences.add(new ZeroProfileData.ModRef(stripJarSuffix(jar.getName()), null, jar.getName(), false));
                }
            }
            collectNames(new File(gameDir, "resourcepacks"), r.resourcePackRefs);
            collectNames(new File(gameDir, "shaderpacks"), r.shaderPackRefs);
            r.storageEstimateBytes = estimateDirBytes(gameDir, 2);
        }
        return r;
    }

    @NonNull
    public static List<String> collectExportRelativeFiles(@NonNull File gameDir,
                                                          @NonNull ZProfileArchiveService.ExportMode mode) {
        List<String> files = new ArrayList<>();
        if (new File(gameDir, "options.txt").isFile()) files.add("options.txt");
        if (mode == ZProfileArchiveService.ExportMode.FULL) {
            collectRelativeSubtree(gameDir, "mods", files, 200);
            collectRelativeSubtree(gameDir, "config", files, 250);
            collectRelativeSubtree(gameDir, "resourcepacks", files, 50);
            collectRelativeSubtree(gameDir, "shaderpacks", files, 50);
        } else {
            collectRelativeSubtree(gameDir, "config", files, 150);
        }
        return files;
    }

    @NonNull
    private static ZeroProfileLinkService.InstanceDescriptor toDescriptor(@NonNull String key, @NonNull MinecraftProfile mp) {
        ZeroProfileLinkService.InstanceDescriptor d = new ZeroProfileLinkService.InstanceDescriptor();
        d.instanceKey = key;
        d.name = mp.name;
        d.lastVersionId = mp.lastVersionId;
        d.javaDir = mp.javaDir;
        d.javaArgs = mp.javaArgs;
        d.rendererName = mp.pojavRendererName;
        d.controlFile = mp.controlFile;
        File dir = Tools.getGameDirPath(mp);
        if (dir != null) {
            d.gameDirPath = dir.getAbsolutePath();
            d.optionsSnapshot.putAll(readOptionsSubset(new File(dir, "options.txt")));
        }
        return d;
    }

    @Nullable
    private static String detectLoaderName(@NonNull MinecraftProfile mp) {
        for (String loader : new String[]{"neoforge", "forge", "fabric", "quilt", "optifine"}) {
            if (ProfileDetection.hasLoader(mp, loader)) return loader;
        }
        return "vanilla";
    }

    @NonNull
    private static String stripRtPrefix(@NonNull String raw) {
        return raw.startsWith(Tools.LAUNCHERPROFILES_RTPREFIX)
                ? raw.substring(Tools.LAUNCHERPROFILES_RTPREFIX.length())
                : raw;
    }

    @NonNull
    private static String stripJarSuffix(@NonNull String name) {
        return name.toLowerCase(Locale.ROOT).endsWith(".jar") ? name.substring(0, name.length() - 4) : name;
    }

    private static void collectNames(@NonNull File dir, @NonNull List<String> out) {
        File[] list = dir.listFiles();
        if (list == null) return;
        for (File f : list) {
            if (f.isFile() || f.isDirectory()) out.add(f.getName());
        }
    }

    private static void collectRelativeSubtree(@NonNull File root, @NonNull String sub, @NonNull List<String> out, int cap) {
        File base = new File(root, sub);
        if (!base.isDirectory()) return;
        File[] list = base.listFiles();
        if (list == null) return;
        for (File f : list) {
            if (out.size() >= cap) return;
            if (f.isFile()) {
                out.add(sub + "/" + f.getName());
            }
        }
    }

    private static long estimateDirBytes(@NonNull File dir, int maxDepth) {
        if (!dir.exists() || maxDepth < 0) return 0L;
        if (dir.isFile()) return dir.length();
        File[] children = dir.listFiles();
        if (children == null) return 0L;
        long total = 0L;
        for (File child : children) {
            total += child.isFile() ? child.length() : estimateDirBytes(child, maxDepth - 1);
        }
        return total;
    }

    @NonNull
    private static Map<String, String> readOptionsSubset(@NonNull File optionsFile) {
        Map<String, String> map = new LinkedHashMap<>();
        if (!optionsFile.isFile()) return map;
        try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(optionsFile), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                int idx = line.indexOf(':');
                if (idx <= 0) continue;
                String k = line.substring(0, idx).trim();
                String v = line.substring(idx + 1).trim();
                if (k.startsWith("key_") || "renderDistance".equals(k) || "simulationDistance".equals(k)
                        || "maxFps".equals(k) || "fov".equals(k) || "enableVsync".equals(k) || "gamma".equals(k)) {
                    map.put(k, v);
                }
            }
        } catch (Throwable ignored) {}
        return map;
    }

    private static void writeOptionsMerge(@NonNull File optionsFile, @NonNull Map<String, String> overrides) {
        Map<String, String> merged = new LinkedHashMap<>();
        if (optionsFile.isFile()) {
            try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(optionsFile), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    int idx = line.indexOf(':');
                    if (idx > 0) merged.put(line.substring(0, idx), line.substring(idx + 1));
                }
            } catch (Throwable ignored) {}
        }
        merged.putAll(overrides);
        File parent = optionsFile.getParentFile();
        if (parent != null && !parent.exists()) //noinspection ResultOfMethodCallIgnored
            parent.mkdirs();
        try (BufferedWriter bw = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(optionsFile), StandardCharsets.UTF_8))) {
            for (Map.Entry<String, String> e : merged.entrySet()) {
                bw.write(e.getKey());
                bw.write(':');
                bw.write(e.getValue() == null ? "" : e.getValue());
                bw.newLine();
            }
        } catch (Throwable ignored) {}
    }
}
