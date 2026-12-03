package net.kdt.pojavlaunch.zero.diagnostics;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.zero.core.ZeroArchiveSafety;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Offline environment inspector covering Java runtimes, architecture, executable
 * permissions, JVM arguments, renderer capabilities, loaders/mods, required libs,
 * and storage health.
 */
public final class ZeroEnvironmentInspector {

    public enum FindingSeverity {
        OK,
        WARNING,
        ERROR
    }

    public enum CheckArea {
        JAVA_RUNTIME,
        JVM_ARGS,
        RENDERER,
        LOADER_MODS,
        LIBRARIES_NATIVES,
        STORAGE
    }

    public static final class Finding {
        @NonNull public final CheckArea area;
        @NonNull public final FindingSeverity severity;
        @NonNull public final String title;
        @NonNull public final String confirmedEvidence;
        @Nullable public final String suggestedRepairId;

        public Finding(@NonNull CheckArea area,
                       @NonNull FindingSeverity severity,
                       @NonNull String title,
                       @NonNull String confirmedEvidence,
                       @Nullable String suggestedRepairId) {
            this.area = area;
            this.severity = severity;
            this.title = title;
            this.confirmedEvidence = confirmedEvidence;
            this.suggestedRepairId = suggestedRepairId;
        }
    }

    public static final class EnvironmentSnapshot {
        @Nullable public String runtimeName;
        public int runtimeJavaMajor;
        public boolean runtimeBinaryExists;
        public boolean runtimeBinaryExecutable;
        @NonNull public String deviceArch = "arm64";
        @Nullable public String runtimeArch;
        @Nullable public String jvmArgs;
        public int allocatedRamMb;
        public int freeRamMb;
        @Nullable public String rendererId;
        public boolean rendererLibraryAvailable = true;
        @Nullable public String mcVersionId;
        @Nullable public String modLoader;
        @NonNull public List<String> declaredDependencies = new ArrayList<>();
        @NonNull public Set<String> installedModIds = Collections.emptySet();
        @NonNull public List<String> missingLibrariesOrNatives = new ArrayList<>();
        public boolean storageWritable = true;
        public long freeStorageBytes = 512L * 1024L * 1024L;
        @Nullable public String storagePathNote;
    }

    public static final class EnvironmentReport {
        @NonNull public final List<Finding> findings;

        public EnvironmentReport(@NonNull List<Finding> findings) {
            this.findings = Collections.unmodifiableList(new ArrayList<>(findings));
        }

        public int errorCount() {
            int c = 0;
            for (Finding f : findings) if (f.severity == FindingSeverity.ERROR) c++;
            return c;
        }

        public int warningCount() {
            int c = 0;
            for (Finding f : findings) if (f.severity == FindingSeverity.WARNING) c++;
            return c;
        }

        @NonNull
        public String formatSummary() {
            StringBuilder sb = new StringBuilder();
            for (Finding f : findings) {
                sb.append('[').append(f.severity.name()).append("] ")
                        .append(f.area.name()).append(": ").append(f.title)
                        .append("\n   Evidence: ").append(f.confirmedEvidence).append('\n');
            }
            return sb.toString().trim();
        }
    }

    private ZeroEnvironmentInspector() {}

    @NonNull
    public static EnvironmentReport inspect(@NonNull EnvironmentSnapshot s) {
        List<Finding> findings = new ArrayList<>();

        // 1. Java runtime & architecture & executable check
        if (s.runtimeName == null || s.runtimeName.trim().isEmpty()) {
            findings.add(new Finding(CheckArea.JAVA_RUNTIME, FindingSeverity.ERROR,
                    "No Java runtime configured", "runtimeName is empty or unset",
                    ZeroRepairCenter.REPAIR_POINT_RUNTIME));
        } else if (!s.runtimeBinaryExists) {
            findings.add(new Finding(CheckArea.JAVA_RUNTIME, FindingSeverity.ERROR,
                    "Java runtime binary missing", "Executable not found for runtime: " + s.runtimeName,
                    ZeroRepairCenter.REPAIR_POINT_RUNTIME));
        } else if (!s.runtimeBinaryExecutable) {
            findings.add(new Finding(CheckArea.JAVA_RUNTIME, FindingSeverity.ERROR,
                    "Java executable lacks execute permission", "java binary is not executable on disk",
                    ZeroRepairCenter.REPAIR_POINT_RUNTIME));
        } else if (s.runtimeArch != null && !s.deviceArch.equalsIgnoreCase(s.runtimeArch)) {
            findings.add(new Finding(CheckArea.JAVA_RUNTIME, FindingSeverity.ERROR,
                    "Java runtime architecture mismatch",
                    "Device is " + s.deviceArch + " but runtime reports " + s.runtimeArch,
                    ZeroRepairCenter.REPAIR_POINT_RUNTIME));
        } else {
            findings.add(new Finding(CheckArea.JAVA_RUNTIME, FindingSeverity.OK,
                    "Java runtime verified",
                    s.runtimeName + " (Java " + s.runtimeJavaMajor + ", " + s.deviceArch + ")", null));
        }

        // 2. JVM arguments & RAM headroom check
        if (s.jvmArgs != null && hasMultipleGcFlags(s.jvmArgs)) {
            findings.add(new Finding(CheckArea.JVM_ARGS, FindingSeverity.ERROR,
                    "Conflicting JVM Garbage Collector flags",
                    "Multiple GC flags present in jvmArgs: " + s.jvmArgs,
                    ZeroRepairCenter.REPAIR_CLEAN_JVM_ARGS));
        } else if (s.freeRamMb > 0 && s.allocatedRamMb > s.freeRamMb) {
            findings.add(new Finding(CheckArea.JVM_ARGS, FindingSeverity.WARNING,
                    "Allocated heap exceeds available free RAM",
                    "Requested -Xmx" + s.allocatedRamMb + "M while free device memory is " + s.freeRamMb + "M",
                    null));
        }

        // 3. Renderer readiness
        if (s.rendererId != null && !s.rendererId.trim().isEmpty() && !s.rendererLibraryAvailable) {
            findings.add(new Finding(CheckArea.RENDERER, FindingSeverity.ERROR,
                    "Renderer backend unavailable",
                    "Native renderer library missing or unsupported: " + s.rendererId,
                    ZeroRepairCenter.REPAIR_SWITCH_SAFE_RENDERER));
        } else if (s.rendererId != null) {
            findings.add(new Finding(CheckArea.RENDERER, FindingSeverity.OK,
                    "Renderer configured", "Renderer backend ready: " + s.rendererId, null));
        }

        // 4. Loader/mod mismatches & missing dependencies
        if (s.modLoader != null && s.mcVersionId != null) {
            String loader = s.modLoader.toLowerCase(Locale.ROOT);
            String mc = s.mcVersionId.toLowerCase(Locale.ROOT);
            for (String other : new String[]{"fabric", "forge", "neoforge", "quilt"}) {
                if (!other.equals(loader) && mc.contains(other)) {
                    findings.add(new Finding(CheckArea.LOADER_MODS, FindingSeverity.ERROR,
                            "Loader/version mismatch detected",
                            "Profile loader '" + s.modLoader + "' mismatches version '" + s.mcVersionId + "'",
                            null));
                }
            }
        }
        for (String dep : s.declaredDependencies) {
            if (dep == null || dep.trim().isEmpty()) continue;
            if (!s.installedModIds.contains(dep.toLowerCase(Locale.ROOT))) {
                findings.add(new Finding(CheckArea.LOADER_MODS, FindingSeverity.WARNING,
                        "Declared mod dependency missing",
                        "Expected mod not found in mods directory: " + dep, null));
            }
        }

        // 5. Required libraries & native files
        if (!s.missingLibrariesOrNatives.isEmpty()) {
            findings.add(new Finding(CheckArea.LIBRARIES_NATIVES, FindingSeverity.ERROR,
                    "Missing required libraries or native binaries",
                    "Missing files: " + joinComma(s.missingLibrariesOrNatives),
                    ZeroRepairCenter.REPAIR_CLEAR_STAGING));
        }

        // 6. Storage checks
        if (!s.storageWritable) {
            findings.add(new Finding(CheckArea.STORAGE, FindingSeverity.ERROR,
                    "Game storage directory is not writable",
                    s.storagePathNote != null ? s.storagePathNote : "Storage root read-only or unavailable",
                    null));
        } else if (s.freeStorageBytes < 100L * 1024L * 1024L) {
            findings.add(new Finding(CheckArea.STORAGE, FindingSeverity.WARNING,
                    "Low available storage",
                    "Only " + (s.freeStorageBytes / (1024 * 1024)) + " MB free (< 100 MB recommended)",
                    ZeroRepairCenter.REPAIR_CLEAR_STAGING));
        } else {
            findings.add(new Finding(CheckArea.STORAGE, FindingSeverity.OK,
                    "Storage healthy",
                    (s.freeStorageBytes / (1024 * 1024)) + " MB free and writable", null));
        }

        return new EnvironmentReport(findings);
    }

    private static boolean hasMultipleGcFlags(@NonNull String args) {
        int count = 0;
        String lower = args.toLowerCase(Locale.ROOT);
        if (lower.contains("useg1gc")) count++;
        if (lower.contains("usezgc")) count++;
        if (lower.contains("useparallelgc")) count++;
        if (lower.contains("useserialgc")) count++;
        return count > 1;
    }

    @NonNull
    private static String joinComma(@NonNull List<String> items) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(items.get(i));
        }
        return sb.toString();
    }
}
