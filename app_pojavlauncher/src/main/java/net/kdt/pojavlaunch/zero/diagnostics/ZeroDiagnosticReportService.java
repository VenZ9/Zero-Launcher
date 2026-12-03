package net.kdt.pojavlaunch.zero.diagnostics;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.zero.core.ZeroId;
import net.kdt.pojavlaunch.zero.core.ZeroJsonStore;
import net.kdt.pojavlaunch.zero.core.ZeroOperationLog;
import net.kdt.pojavlaunch.zero.core.ZeroResult;
import net.kdt.pojavlaunch.zero.core.ZeroSecretRedactor;
import net.kdt.pojavlaunch.zero.core.ZeroStorageRoots;
import net.kdt.pojavlaunch.zero.core.contracts.DiagnosticsContracts;

import java.io.File;
import java.io.IOException;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * Builds and exports sanitized diagnostic reports with mandatory pre-export
 * user preview and strict redaction of tokens, credentials, and private paths.
 */
public final class ZeroDiagnosticReportService {

    private static final String COMP = "zero.diagnostics.report";

    public static final class SanitizedBundle {
        @NonNull public final DiagnosticsContracts.DiagnosticReport contractReport;
        @NonNull public final String previewText;

        SanitizedBundle(@NonNull DiagnosticsContracts.DiagnosticReport contractReport,
                        @NonNull String previewText) {
            this.contractReport = contractReport;
            this.previewText = previewText;
        }
    }

    private final ZeroStorageRoots mRoots;

    public ZeroDiagnosticReportService(@NonNull ZeroStorageRoots roots) {
        this.mRoots = roots;
    }

    @NonNull
    public SanitizedBundle buildSanitizedReport(
            @NonNull String launcherVersion,
            @NonNull ZeroEnvironmentInspector.EnvironmentSnapshot envSnapshot,
            @NonNull ZeroEnvironmentInspector.EnvironmentReport envReport,
            @Nullable ZeroLaunchTimelineService.CoherentTimeline timeline,
            @Nullable ZeroFailureAnalyzer.AnalysisResult crashAnalysis,
            @Nullable List<DiagnosticsContracts.DiagnosticEvent> events,
            @Nullable String rawLogTail) {

        DiagnosticsContracts.DiagnosticReport rep = new DiagnosticsContracts.DiagnosticReport();
        rep.reportId = ZeroId.newReportId();
        rep.generatedAtEpochMs = System.currentTimeMillis();
        rep.launcherVersion = ZeroSecretRedactor.redact(launcherVersion);
        rep.deviceSummary = "arch=" + envSnapshot.deviceArch
                + ", ramFree=" + envSnapshot.freeRamMb + "MB"
                + ", renderer=" + safe(envSnapshot.rendererId)
                + ", runtime=" + safe(envSnapshot.runtimeName);
        rep.sanitized = true;
        if (timeline != null) {
            rep.session = timeline.session;
        }
        if (events != null) {
            for (DiagnosticsContracts.DiagnosticEvent e : events) {
                if (e != null) rep.events.add(ZeroDiagnosticsStore.copyAndSanitize(e));
            }
        }
        for (ZeroEnvironmentInspector.Finding f : envReport.findings) {
            rep.inspectionFindings.add("[" + f.severity.name() + "] "
                    + ZeroSecretRedactor.redact(f.title + " — " + f.confirmedEvidence));
        }

        StringBuilder sb = new StringBuilder();
        sb.append("=== ZERO LAUNCHER SANITIZED DIAGNOSTIC REPORT ===\n");
        sb.append("Report ID: ").append(rep.reportId).append('\n');
        sb.append("Generated: ").append(DateFormat.getDateTimeInstance().format(new Date(rep.generatedAtEpochMs))).append('\n');
        sb.append("Launcher: ").append(rep.launcherVersion).append('\n');
        sb.append("Device/Env: ").append(rep.deviceSummary).append('\n');
        sb.append("MC Version: ").append(safe(envSnapshot.mcVersionId))
                .append("  Loader: ").append(safe(envSnapshot.modLoader))
                .append("  Installed Mods: ").append(envSnapshot.installedModIds.size()).append("\n\n");

        sb.append("--- ENVIRONMENT CHECKS ---\n");
        sb.append(ZeroSecretRedactor.redact(envReport.formatSummary())).append("\n\n");

        if (crashAnalysis != null) {
            sb.append("--- FAILURE INTELLIGENCE ---\n");
            sb.append("Outcome: ").append(crashAnalysis.outcome.name())
                    .append(" (Category: ").append(crashAnalysis.category.name())
                    .append(", Confidence: ").append(crashAnalysis.confidence.displayName).append(")\n");
            sb.append("Summary: ").append(ZeroSecretRedactor.redact(crashAnalysis.headline)).append('\n');
            if (!crashAnalysis.confirmedFacts.isEmpty()) {
                sb.append("Confirmed Facts:\n");
                for (String fact : crashAnalysis.confirmedFacts) {
                    sb.append("  * ").append(ZeroSecretRedactor.redact(fact)).append('\n');
                }
            }
            if (!crashAnalysis.possibleCauses.isEmpty()) {
                sb.append("Possible Causes:\n");
                for (String cause : crashAnalysis.possibleCauses) {
                    sb.append("  ? ").append(ZeroSecretRedactor.redact(cause)).append('\n');
                }
            }
            if (!crashAnalysis.matchedEvidenceLines.isEmpty()) {
                sb.append("Matched Evidence:\n");
                for (String ev : crashAnalysis.matchedEvidenceLines) {
                    sb.append("  > ").append(ZeroSecretRedactor.redact(ev)).append('\n');
                }
            }
            sb.append('\n');
        }

        if (timeline != null) {
            sb.append("--- LAUNCH TIMELINE (").append(timeline.session.sessionId).append(") ---\n");
            for (ZeroLaunchTimelineService.TimelineStageGroup grp : timeline.stageGroups) {
                sb.append("  [").append(grp.stage.name()).append(grp.hasErrors ? " ERR" : " OK").append("] ")
                        .append(grp.events.size()).append(" events\n");
            }
            sb.append('\n');
        }

        if (!rep.events.isEmpty()) {
            sb.append("--- STRUCTURED EVENTS (").append(rep.events.size()).append(") ---\n");
            sb.append(ZeroDiagnosticsStore.formatEventsForExport(rep.events)).append('\n');
        }

        if (rawLogTail != null && !rawLogTail.trim().isEmpty()) {
            sb.append("--- SANITIZED LOG TAIL ---\n");
            sb.append(ZeroSecretRedactor.redact(rawLogTail)).append('\n');
        }

        String previewText = redactPrivateHomePaths(ZeroSecretRedactor.redact(sb.toString()));
        rep.summary = crashAnalysis != null ? ZeroSecretRedactor.redact(crashAnalysis.headline)
                : ("Sanitized report (" + rep.inspectionFindings.size() + " findings)");
        return new SanitizedBundle(rep, previewText);
    }

    @NonNull
    public ZeroResult<File> exportReportTextFile(@NonNull SanitizedBundle bundle) {
        File out = new File(mRoots.diagnosticsExportsDir(),
                "zero_diag_" + ZeroId.sanitizeSlug(bundle.contractReport.reportId, "rep") + ".txt");
        try {
            ZeroJsonStore.writeAtomic(out, bundle.previewText);
            ZeroOperationLog.global().info(COMP, "export", "Exported sanitized report " + out.getName());
            return ZeroResult.ok(out);
        } catch (IOException e) {
            return ZeroResult.fail(net.kdt.pojavlaunch.zero.core.ZeroError.fromException(
                    net.kdt.pojavlaunch.zero.core.ZeroError.Code.IO_ERROR, COMP,
                    "Failed writing diagnostic report", e));
        }
    }

    @NonNull
    public static String redactPrivateHomePaths(@NonNull String text) {
        String out = text.replaceAll("(?i)/data/user/\\d+/[^/\\s]+", "/data/user/<app>");
        out = out.replaceAll("(?i)/storage/emulated/\\d+", "/storage/emulated/<user>");
        return out;
    }

    @NonNull
    private static String safe(@Nullable String s) {
        return s == null || s.trim().isEmpty() ? "unset" : s;
    }
}
