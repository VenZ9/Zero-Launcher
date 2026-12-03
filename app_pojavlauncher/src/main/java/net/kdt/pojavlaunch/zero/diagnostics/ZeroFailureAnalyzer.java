package net.kdt.pojavlaunch.zero.diagnostics;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.zero.core.ZeroSecretRedactor;
import net.kdt.pojavlaunch.zero.core.contracts.DiagnosticsContracts;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Deterministic offline, evidence-backed failure classifier.
 * Explicitly separates confirmed log facts from possible causes, uses calibrated
 * confidence labels, and refuses to infer a crash solely from a non-zero exit code.
 */
public final class ZeroFailureAnalyzer {

    @Keep
    public enum OutcomeClassification {
        CLEAN_EXIT,
        USER_CANCELLED,
        LAUNCH_FAILURE,
        CONFIRMED_CRASH,
        EXTERNAL_MEMORY_KILL,
        INDETERMINATE_NON_ZERO_EXIT
    }

    @Keep
    public enum FailureCategory {
        NONE,
        JAVA_STARTUP,
        MOD_INITIALIZATION,
        MISSING_DEPENDENCY,
        LOADER_MISMATCH,
        RENDERER_NATIVE_LIBRARY,
        MEMORY_RESOURCE,
        STORAGE_FILESYSTEM,
        NETWORK_DOWNLOAD,
        UNKNOWN
    }

    @Keep
    public enum ConfidenceLabel {
        CONFIRMED("Confirmed"),
        LIKELY("Likely"),
        POSSIBLE("Possible"),
        INSUFFICIENT_EVIDENCE("Insufficient Evidence");

        public final String displayName;
        ConfidenceLabel(String d) { this.displayName = d; }
    }

    public static final class AnalysisResult {
        @NonNull public OutcomeClassification outcome = OutcomeClassification.INDETERMINATE_NON_ZERO_EXIT;
        @NonNull public FailureCategory category = FailureCategory.UNKNOWN;
        @NonNull public ConfidenceLabel confidence = ConfidenceLabel.INSUFFICIENT_EVIDENCE;
        @NonNull public String headline = "No confirmed failure cause identified";
        @NonNull public final List<String> matchedEvidenceLines = new ArrayList<>();
        @NonNull public final List<String> confirmedFacts = new ArrayList<>();
        @NonNull public final List<String> possibleCauses = new ArrayList<>();
        @NonNull public final List<String> suggestedActions = new ArrayList<>();
    }

    private ZeroFailureAnalyzer() {}

    @NonNull
    public static AnalysisResult analyze(@Nullable String rawLog,
                                         int exitCode,
                                         boolean userCancelled,
                                         boolean crashSignalObserved,
                                         @Nullable List<DiagnosticsContracts.DiagnosticEvent> events) {
        AnalysisResult res = new AnalysisResult();
        String safeLog = ZeroSecretRedactor.redact(rawLog == null ? "" : rawLog);
        String[] lines = safeLog.split("\\r?\\n");
        StringBuilder combinedLower = new StringBuilder(safeLog.toLowerCase(Locale.ROOT));
        if (events != null) {
            for (DiagnosticsContracts.DiagnosticEvent e : events) {
                if (e != null && e.message != null) {
                    combinedLower.append('\n').append(ZeroSecretRedactor.redact(e.message).toLowerCase(Locale.ROOT));
                }
            }
        }
        String textLower = combinedLower.toString();

        if (userCancelled) {
            res.outcome = OutcomeClassification.USER_CANCELLED;
            res.category = FailureCategory.NONE;
            res.confidence = ConfidenceLabel.CONFIRMED;
            res.headline = "Launch or game stopped by user request";
            res.confirmedFacts.add("Cancellation flag recorded before exit (exitCode=" + exitCode + ").");
            return res;
        }

        if (exitCode == 0 && !crashSignalObserved && !containsAny(textLower,
                "fatal", "exception in thread", "crash report", "sigsegv")) {
            res.outcome = OutcomeClassification.CLEAN_EXIT;
            res.category = FailureCategory.NONE;
            res.confidence = ConfidenceLabel.CONFIRMED;
            res.headline = "Minecraft exited normally";
            res.confirmedFacts.add("Process returned exitCode=0 without fatal error markers.");
            return res;
        }

        // Order matters: check explicit, high-signal evidence rules first.
        if (collectEvidence(lines, events, res.matchedEvidenceLines,
                "outofmemoryerror", "java heap space", "cannot allocate memory", "insufficient memory")) {
            res.outcome = OutcomeClassification.CONFIRMED_CRASH;
            res.category = FailureCategory.MEMORY_RESOURCE;
            res.confidence = ConfidenceLabel.CONFIRMED;
            res.headline = "JVM or native allocator ran out of memory";
            res.confirmedFacts.add("Explicit OutOfMemory/allocation failure found in logs.");
            res.possibleCauses.add("Too much or too little heap (-Xmx), high render distance, or memory-heavy shaders/mods.");
            res.suggestedActions.add("Lower allocated RAM headroom, reduce render distance, or remove heavy shaders.");
            return res;
        }

        if (collectEvidence(lines, events, res.matchedEvidenceLines,
                "unsupportedclassversionerror", "could not find or load main class",
                "error occurred during initialization of vm", "unrecognized vm option")) {
            res.outcome = OutcomeClassification.LAUNCH_FAILURE;
            res.category = FailureCategory.JAVA_STARTUP;
            res.confidence = ConfidenceLabel.CONFIRMED;
            res.headline = "JVM failed during startup";
            res.confirmedFacts.add("Java runtime rejected startup flags, classfile version, or main class.");
            res.possibleCauses.add("Selected JRE version mismatch or invalid custom JVM arguments.");
            res.suggestedActions.add("Switch to a matching Java runtime (8 / 17 / 21) or reset conflicting JVM flags.");
            return res;
        }

        if (collectEvidence(lines, events, res.matchedEvidenceLines,
                "modresolutionexception", "incompatible mod set", "requires version", "missing dependency")) {
            res.outcome = OutcomeClassification.LAUNCH_FAILURE;
            res.category = FailureCategory.MISSING_DEPENDENCY;
            res.confidence = ConfidenceLabel.CONFIRMED;
            res.headline = "Mod loader stopped due to missing or incompatible dependency";
            res.confirmedFacts.add("Loader dependency resolution explicitly rejected the mod set.");
            res.possibleCauses.add("A required library mod (e.g., Fabric API) is missing or targets another MC version.");
            res.suggestedActions.add("Install the required dependency version or disable recently added mods.");
            return res;
        }

        if (collectEvidence(lines, events, res.matchedEvidenceLines,
                "loader mismatch", "requires fabric", "requires forge", "requires neoforge", "cannot load mod for")) {
            res.outcome = OutcomeClassification.LAUNCH_FAILURE;
            res.category = FailureCategory.LOADER_MISMATCH;
            res.confidence = ConfidenceLabel.LIKELY;
            res.headline = "Mod loader mismatch with installed mods";
            res.confirmedFacts.add("Loader compatibility error found in log output.");
            res.possibleCauses.add("A Forge/NeoForge mod was placed inside a Fabric/Quilt profile or vice versa.");
            res.suggestedActions.add("Separate incompatible loader mods into distinct instances.");
            return res;
        }

        if (collectEvidence(lines, events, res.matchedEvidenceLines,
                "mixin apply failed", "mixintransformererror", "modloadingexception", "failed to initialize mod")) {
            res.outcome = OutcomeClassification.CONFIRMED_CRASH;
            res.category = FailureCategory.MOD_INITIALIZATION;
            res.confidence = ConfidenceLabel.LIKELY;
            res.headline = "A mod failed during initialization or Mixin injection";
            res.confirmedFacts.add("Mod initialization / Mixin error occurred before gameplay completed startup.");
            res.possibleCauses.add("Conflicting Mixin targets between two mods or outdated mod build.");
            res.suggestedActions.add("Check the mod named in the matched evidence lines and update or disable it.");
            return res;
        }

        if (collectEvidence(lines, events, res.matchedEvidenceLines,
                "glfw error", "egl_bad", "failed to create opengl", "dlopen failed", "unsatisfiedlinkerror",
                "sigsegv", "fatal error has been detected by the java runtime", "zink")) {
            res.outcome = OutcomeClassification.CONFIRMED_CRASH;
            res.category = FailureCategory.RENDERER_NATIVE_LIBRARY;
            res.confidence = ConfidenceLabel.LIKELY;
            res.headline = "Graphics renderer or native library failure";
            res.confirmedFacts.add("Renderer/native library error or signal observed in diagnostics.");
            res.possibleCauses.add("GPU driver incompatibility with selected renderer (e.g., Zink/Vulkan vs GLES) or shader pack.");
            res.suggestedActions.add("Switch renderer (e.g., MobileGlues or GL4ES) and disable shaders.");
            return res;
        }

        if (collectEvidence(lines, events, res.matchedEvidenceLines,
                "accessdeniedexception", "no space left on device", "read-only file system", "failed writing")) {
            res.outcome = OutcomeClassification.LAUNCH_FAILURE;
            res.category = FailureCategory.STORAGE_FILESYSTEM;
            res.confidence = ConfidenceLabel.CONFIRMED;
            res.headline = "Storage permission or disk write error";
            res.confirmedFacts.add("Filesystem error line found in logs.");
            res.possibleCauses.add("Insufficient free space or missing directory permissions.");
            res.suggestedActions.add("Free device storage and verify game directory accessibility.");
            return res;
        }

        if (collectEvidence(lines, events, res.matchedEvidenceLines,
                "sockettimeoutexception", "unknownhostexception", "connectexception", "corrupt_checksum", "http 4", "http 5")) {
            res.outcome = OutcomeClassification.LAUNCH_FAILURE;
            res.category = FailureCategory.NETWORK_DOWNLOAD;
            res.confidence = ConfidenceLabel.CONFIRMED;
            res.headline = "Network or archive download failure";
            res.confirmedFacts.add("Download/network error recorded during asset or library fetch.");
            res.possibleCauses.add("Offline connection, transient timeout, or incomplete download archive.");
            res.suggestedActions.add("Check Wi-Fi/internet connectivity and retry the failed download.");
            return res;
        }

        if (exitCode == 137 || exitCode == 9) {
            res.outcome = OutcomeClassification.EXTERNAL_MEMORY_KILL;
            res.category = FailureCategory.MEMORY_RESOURCE;
            res.confidence = ConfidenceLabel.POSSIBLE;
            res.headline = "Process killed externally (signal 9 / 137)";
            res.confirmedFacts.add("Exit code " + exitCode + " indicates an external SIGKILL termination.");
            res.possibleCauses.add("Android Low Memory Killer (LMK) may have terminated the :game process under RAM pressure.");
            res.suggestedActions.add("Lower JVM RAM (-Xmx) and close background apps before relaunching.");
            return res;
        }

        // Strict Phase 8 rule: NEVER infer a crash solely from a non-zero exit code without supporting crash evidence!
        res.outcome = crashSignalObserved
                ? OutcomeClassification.CONFIRMED_CRASH
                : OutcomeClassification.INDETERMINATE_NON_ZERO_EXIT;
        res.category = FailureCategory.UNKNOWN;
        res.confidence = ConfidenceLabel.INSUFFICIENT_EVIDENCE;
        res.headline = crashSignalObserved
                ? "Crash signal observed without a specific root-cause signature"
                : "Game exited with non-zero code (" + exitCode + ") without confirmed crash evidence";
        res.confirmedFacts.add("Exit code was " + exitCode + "; no known exception or fatal crash line matched.");
        res.possibleCauses.add("Early shutdown, interrupted process, or unrecognized mod/native log format.");
        res.suggestedActions.add("Review the full sanitized log and Launch Timeline before retrying.");
        return res;
    }

    private static boolean collectEvidence(@NonNull String[] logLines,
                                           @Nullable List<DiagnosticsContracts.DiagnosticEvent> events,
                                           @NonNull List<String> out,
                                           @NonNull String... keywords) {
        List<String> matches = new ArrayList<>();
        for (String line : logLines) {
            if (line == null) continue;
            String lower = line.toLowerCase(Locale.ROOT);
            for (String kw : keywords) {
                if (lower.contains(kw)) {
                    String trimmed = line.trim();
                    if (!trimmed.isEmpty() && !matches.contains(trimmed)) {
                        matches.add(trimmed.length() > 260 ? trimmed.substring(0, 260) + "..." : trimmed);
                    }
                    break;
                }
            }
            if (matches.size() >= 6) break;
        }
        if (events != null && matches.size() < 6) {
            for (DiagnosticsContracts.DiagnosticEvent e : events) {
                if (e == null || e.message == null) continue;
                String lower = e.message.toLowerCase(Locale.ROOT);
                for (String kw : keywords) {
                    if (lower.contains(kw)) {
                        String entry = "[" + e.component + "] " + ZeroSecretRedactor.redact(e.message);
                        if (!matches.contains(entry)) matches.add(entry);
                        break;
                    }
                }
                if (matches.size() >= 6) break;
            }
        }
        out.addAll(matches);
        return !matches.isEmpty();
    }

    private static boolean containsAny(@NonNull String hay, @NonNull String... needles) {
        for (String n : needles) {
            if (hay.contains(n)) return true;
        }
        return false;
    }
}
