package net.kdt.pojavlaunch.zero.extensions;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.zero.core.ZeroError;
import net.kdt.pojavlaunch.zero.core.ZeroId;
import net.kdt.pojavlaunch.zero.core.ZeroResult;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Checks launcher/SDK compatibility bounds and resolves dependency graphs
 * with explicit cycle and missing/outdated dependency detection.
 */
public final class ZeroExtensionResolver {

    private static final String COMP = "zero.extensions.resolver";

    private ZeroExtensionResolver() {}

    @NonNull
    public static ZeroResult<Void> checkCompatibility(@NonNull ZeroExtensionModels.ZexManifest manifest,
                                                      int currentLauncherVersionCode,
                                                      int currentSdkApiVersion) {
        if (currentLauncherVersionCode < manifest.minLauncherVersionCode
                || currentLauncherVersionCode > manifest.maxLauncherVersionCode) {
            return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP,
                    "Extension " + manifest.extensionId + " requires launcher versionCode ["
                            + manifest.minLauncherVersionCode + ".." + manifest.maxLauncherVersionCode
                            + "], current=" + currentLauncherVersionCode);
        }
        if (currentSdkApiVersion < manifest.minExtensionApiVersion
                || currentSdkApiVersion > manifest.maxExtensionApiVersion) {
            return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP,
                    "Extension " + manifest.extensionId + " requires SDK API ["
                            + manifest.minExtensionApiVersion + ".." + manifest.maxExtensionApiVersion
                            + "], current=" + currentSdkApiVersion);
        }
        return ZeroResult.ok(null);
    }

    @NonNull
    public static ZeroResult<Void> verifyDependencies(
            @NonNull ZeroExtensionModels.ZexManifest candidate,
            @NonNull Map<String, ZeroExtensionModels.InstalledExtension> installedMap) {
        Map<String, List<ZeroExtensionModels.DependencySpec>> graph = new HashMap<>();
        for (ZeroExtensionModels.InstalledExtension ext : installedMap.values()) {
            if (ext.manifest != null && ext.manifest.dependencies != null) {
                graph.put(ext.extensionId, ext.manifest.dependencies);
            }
        }
        graph.put(candidate.extensionId, candidate.dependencies);

        // Cycle check first
        Set<String> visiting = new HashSet<>();
        Set<String> visited = new HashSet<>();
        if (hasCycle(candidate.extensionId, graph, visiting, visited)) {
            return ZeroResult.fail(ZeroError.Code.CONFLICT, COMP,
                    "Circular dependency detected involving extension: " + candidate.extensionId);
        }

        // Presence + SemVer constraint check
        if (candidate.dependencies != null) {
            for (ZeroExtensionModels.DependencySpec dep : candidate.dependencies) {
                if (dep == null || dep.extensionId == null) continue;
                ZeroExtensionModels.InstalledExtension present = installedMap.get(dep.extensionId);
                if (present == null) {
                    return ZeroResult.fail(ZeroError.Code.NOT_FOUND, COMP,
                            "Missing required extension dependency: " + dep.extensionId);
                }
                if (dep.minVersion != null && !dep.minVersion.trim().isEmpty()) {
                    if (ZeroId.compareSemVer(present.activeVersion, dep.minVersion) < 0) {
                        return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP,
                                "Dependency " + dep.extensionId + " requires >= " + dep.minVersion
                                        + " (installed: " + present.activeVersion + ")");
                    }
                }
            }
        }
        return ZeroResult.ok(null);
    }

    private static boolean hasCycle(@NonNull String node,
                                    @NonNull Map<String, List<ZeroExtensionModels.DependencySpec>> graph,
                                    @NonNull Set<String> visiting,
                                    @NonNull Set<String> visited) {
        if (visiting.contains(node)) return true;
        if (visited.contains(node)) return false;
        visiting.add(node);
        List<ZeroExtensionModels.DependencySpec> deps = graph.get(node);
        if (deps != null) {
            for (ZeroExtensionModels.DependencySpec dep : deps) {
                if (dep != null && dep.extensionId != null
                        && hasCycle(dep.extensionId, graph, visiting, visited)) {
                    return true;
                }
            }
        }
        visiting.remove(node);
        visited.add(node);
        return false;
    }
}
