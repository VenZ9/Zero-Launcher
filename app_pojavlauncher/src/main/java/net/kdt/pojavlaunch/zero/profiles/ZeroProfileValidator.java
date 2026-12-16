package net.kdt.pojavlaunch.zero.profiles;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.zero.core.ZeroArchiveSafety;
import net.kdt.pojavlaunch.zero.core.ZeroId;
import net.kdt.pojavlaunch.zero.core.ZeroSecretRedactor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Validates Zero Profile records prior to persistence or application against an
 * environment probe (runtimes, installed MC versions, renderers, installed mods).
 */
public final class ZeroProfileValidator {

    public enum IssueSeverity {
        WARNING,
        ERROR
    }

    public enum IssueCategory {
        METADATA,
        RUNTIME,
        VERSION,
        RENDERER,
        DEPENDENCY,
        ENVIRONMENT,
        SETTING,
        SECURITY
    }

    public static final class ValidationIssue {
        @NonNull public final IssueSeverity severity;
        @NonNull public final IssueCategory category;
        @NonNull public final String message;

        public ValidationIssue(@NonNull IssueSeverity severity,
                               @NonNull IssueCategory category,
                               @NonNull String message) {
            this.severity = severity;
            this.category = category;
            this.message = message;
        }
    }

    public static final class ValidationReport {
        @NonNull public final List<ValidationIssue> issues;

        public ValidationReport(@NonNull List<ValidationIssue> issues) {
            this.issues = Collections.unmodifiableList(new ArrayList<>(issues));
        }

        public boolean hasErrors() {
            for (ValidationIssue i : issues) {
                if (i.severity == IssueSeverity.ERROR) return true;
            }
            return false;
        }

        public boolean canApply() {
            return !hasErrors();
        }

        @NonNull
        public String formatSummary() {
            if (issues.isEmpty()) return "All compatibility and safety checks passed.";
            StringBuilder sb = new StringBuilder();
            for (ValidationIssue i : issues) {
                sb.append('[').append(i.severity.name()).append("] ")
                        .append(i.category.name()).append(": ").append(i.message).append('\n');
            }
            return sb.toString().trim();
        }
    }

    /** Environment abstraction decouples validation from Android singletons for JVM unit tests. */
    public interface EnvironmentProbe {
        boolean isRuntimeInstalled(@NonNull String runtimeName);
        boolean isVersionInstalled(@NonNull String mcVersionId);
        boolean isRendererSupported(@NonNull String rendererId);
        @NonNull Set<String> getInstalledModIds(@Nullable String instanceGameDir);
        boolean instanceExists(@NonNull String instanceKey);
    }

    private ZeroProfileValidator() {}

    @NonNull
    public static ValidationReport validate(@Nullable ZeroProfileData.ProfileRecord record,
                                            @Nullable EnvironmentProbe probe,
                                            @Nullable String targetInstanceGameDir,
                                            boolean strictApply) {
        List<ValidationIssue> issues = new ArrayList<>();
        if (record == null) {
            issues.add(new ValidationIssue(IssueSeverity.ERROR, IssueCategory.METADATA, "Profile record is missing"));
            return new ValidationReport(issues);
        }
        if (record.schemaVersion <= 0 || record.schemaVersion > ZeroProfileData.SCHEMA_VERSION) {
            issues.add(new ValidationIssue(IssueSeverity.ERROR, IssueCategory.METADATA,
                    "Unsupported profile schemaVersion: " + record.schemaVersion));
        }
        if (!ZeroId.isSafeIdentifier(record.profileId)) {
            issues.add(new ValidationIssue(IssueSeverity.ERROR, IssueCategory.METADATA,
                    "Profile identifier is invalid or unsafe"));
        }
        if (isBlank(record.name)) {
            issues.add(new ValidationIssue(IssueSeverity.ERROR, IssueCategory.METADATA,
                    "Profile name is required"));
        }
        if (isBlank(record.mcVersionId)) {
            issues.add(new ValidationIssue(IssueSeverity.ERROR, IssueCategory.VERSION,
                    "Minecraft version is required"));
        }
        if (record.memoryMb < 0 || record.memoryMb > 65536) {
            issues.add(new ValidationIssue(IssueSeverity.ERROR, IssueCategory.SETTING,
                    "Memory setting out of supported range (0..65536 MB): " + record.memoryMb));
        }
        if (ZeroSecretRedactor.containsPotentialSecret(record.jvmArgs)
                || ZeroSecretRedactor.containsPotentialSecret(record.description)
                || ZeroSecretRedactor.containsPotentialSecret(record.name)) {
            issues.add(new ValidationIssue(IssueSeverity.ERROR, IssueCategory.SECURITY,
                    "Profile must not contain authentication credentials or tokens"));
        }
        if (!isBlank(record.controlFileName) && !ZeroArchiveSafety.isSafeRelativePath(record.controlFileName)) {
            issues.add(new ValidationIssue(IssueSeverity.ERROR, IssueCategory.SECURITY,
                    "Control layout file path fails traversal check: " + record.controlFileName));
        }
        if (record.modConfigPaths != null) {
            for (String cfg : record.modConfigPaths) {
                if (!ZeroArchiveSafety.isSafeRelativePath(cfg) || ZeroArchiveSafety.isForbiddenCredentialPath(cfg)) {
                    issues.add(new ValidationIssue(IssueSeverity.ERROR, IssueCategory.SECURITY,
                            "Unsafe mod config path rejected: " + cfg));
                }
            }
        }
        if (!isBlank(record.modLoader) && !isBlank(record.mcVersionId)) {
            String loaderLower = record.modLoader.trim().toLowerCase(Locale.ROOT);
            String mcLower = record.mcVersionId.trim().toLowerCase(Locale.ROOT);
            // Warn/error if a profile declares one loader while pointing at an incompatible explicit version ID.
            // "neoforge" contains "forge", so match the most specific loader first and skip
            // a plain "forge" comparison for NeoForge version IDs.
            for (String other : new String[]{"fabric", "forge", "neoforge", "quilt"}) {
                if (other.equals(loaderLower)) continue;
                boolean versionHasLoader = "forge".equals(other)
                        ? mcLower.contains("forge") && !mcLower.contains("neoforge")
                        : mcLower.contains(other);
                if (versionHasLoader) {
                    issues.add(new ValidationIssue(IssueSeverity.ERROR, IssueCategory.ENVIRONMENT,
                            "Mod loader (" + record.modLoader + ") conflicts with version ID (" + record.mcVersionId + ")"));
                }
            }
        }

        if (probe != null) {
            if (!isBlank(record.runtimeName) && !"auto".equalsIgnoreCase(record.runtimeName.trim())
                    && !probe.isRuntimeInstalled(record.runtimeName.trim())) {
                issues.add(new ValidationIssue(
                        strictApply ? IssueSeverity.ERROR : IssueSeverity.WARNING,
                        IssueCategory.RUNTIME,
                        "Java runtime not installed: " + record.runtimeName
                ));
            }
            if (!isBlank(record.mcVersionId) && !probe.isVersionInstalled(record.mcVersionId.trim())) {
                issues.add(new ValidationIssue(
                        IssueSeverity.WARNING,
                        IssueCategory.VERSION,
                        "Target Minecraft version is not yet downloaded locally: " + record.mcVersionId
                ));
            }
            if (!isBlank(record.rendererId) && !"auto".equalsIgnoreCase(record.rendererId.trim())
                    && !probe.isRendererSupported(record.rendererId.trim())) {
                issues.add(new ValidationIssue(
                        strictApply ? IssueSeverity.ERROR : IssueSeverity.WARNING,
                        IssueCategory.RENDERER,
                        "Renderer is unavailable or unsupported on this device: " + record.rendererId
                ));
            }
            if (record.modReferences != null && !record.modReferences.isEmpty() && targetInstanceGameDir != null) {
                Set<String> installed = new HashSet<>();
                for (String s : probe.getInstalledModIds(targetInstanceGameDir)) {
                    if (s != null) installed.add(s.toLowerCase(Locale.ROOT));
                }
                for (ZeroProfileData.ModRef ref : record.modReferences) {
                    if (ref != null && ref.required && !isBlank(ref.modId)) {
                        String idLower = ref.modId.toLowerCase(Locale.ROOT);
                        if (!installed.contains(idLower)) {
                            issues.add(new ValidationIssue(
                                    strictApply ? IssueSeverity.ERROR : IssueSeverity.WARNING,
                                    IssueCategory.DEPENDENCY,
                                    "Missing required mod in target instance: " + ref.modId
                                            + (!isBlank(ref.version) ? " (" + ref.version + ")" : "")
                            ));
                        }
                    }
                }
            }
        }
        return new ValidationReport(issues);
    }

    private static boolean isBlank(@Nullable String s) {
        return s == null || s.trim().isEmpty();
    }
}
