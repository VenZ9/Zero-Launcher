package net.kdt.pojavlaunch.zero.diagnostics;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import net.kdt.pojavlaunch.BuildConfig;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.profiles.ProfileLogStore;
import net.kdt.pojavlaunch.zero.core.ZeroResult;
import net.kdt.pojavlaunch.zero.core.ZeroStorageRoots;
import net.kdt.pojavlaunch.zero.core.contracts.DiagnosticsContracts;
import net.kdt.pojavlaunch.zero.profiles.AndroidProfileBridge;
import net.kdt.pojavlaunch.zero.profiles.ZeroProfileData;
import net.kdt.pojavlaunch.zero.profiles.ZeroProfileManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.DateFormat;
import java.util.Date;
import java.util.List;

/**
 * Guided offline Zero Diagnostics inspector (event filter, search, copy/export,
 * retention settings, and session launch timeline view).
 */
public final class ZeroDiagnosticsDialogHelper {

    private ZeroDiagnosticsDialogHelper() {}

    public static void showDiagnosticsHub(@NonNull Context ctx) {
        ZeroDiagnosticsStore store = ZeroDiagnosticsLogBridge.getStore(ctx);
        ZeroLaunchTimelineService timeline = ZeroDiagnosticsLogBridge.getTimeline(ctx);

        store.ingestExternalSpoolIfPresent();
        int totalEvents = store.countStoredEvents();
        List<DiagnosticsContracts.LaunchSession> sessions = timeline.listRecentSessions(10);

        String[] items = {
                "Inspect Filtered Diagnostic Events (" + totalEvents + " stored)",
                "Inspect Launch Timelines (" + sessions.size() + " recent sessions)",
                "Run Environment Health Inspector",
                "Analyze Latest Log / Crash Evidence",
                "Repair Center (Preview · Backup · Rollback)",
                "Export Sanitized Diagnostic Report (Preview)",
                "Configure Log Retention Policy"
        };

        new AlertDialog.Builder(ctx)
                .setTitle("Zero Diagnostics (Offline)")
                .setItems(items, (d, which) -> {
                    switch (which) {
                        case 0:
                            showFilterDialog(ctx, store);
                            break;
                        case 1:
                            showSessionsList(ctx, timeline, sessions);
                            break;
                        case 2:
                            showEnvironmentHealth(ctx);
                            break;
                        case 3:
                            showFailureAnalysis(ctx, store);
                            break;
                        case 4:
                            showRepairCenter(ctx);
                            break;
                        case 5:
                            showReportExportPreview(ctx, store, timeline);
                            break;
                        case 6:
                            showRetentionDialog(ctx, store);
                            break;
                    }
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private static void showFilterDialog(@NonNull Context ctx, @NonNull ZeroDiagnosticsStore store) {
        LinearLayout form = new LinearLayout(ctx);
        form.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * ctx.getResources().getDisplayMetrics().density);
        form.setPadding(pad, pad, pad, pad);

        EditText searchInput = new EditText(ctx);
        searchInput.setHint("Search text (e.g. renderer, crash, profile)");
        form.addView(searchInput);

        EditText compInput = new EditText(ctx);
        compInput.setHint("Filter component (optional, e.g. zero.sync)");
        form.addView(compInput);

        String[] sevLabels = {"All Severities (TRACE+)", "INFO+", "WARN+", "ERROR+", "FATAL Only"};
        DiagnosticsContracts.Severity[] sevs = {
                DiagnosticsContracts.Severity.TRACE,
                DiagnosticsContracts.Severity.INFO,
                DiagnosticsContracts.Severity.WARN,
                DiagnosticsContracts.Severity.ERROR,
                DiagnosticsContracts.Severity.FATAL
        };
        final int[] chosenSev = {0};

        new AlertDialog.Builder(ctx)
                .setTitle("Filter Events")
                .setSingleChoiceItems(sevLabels, 0, (d, which) -> chosenSev[0] = which)
                .setView(form)
                .setPositiveButton("Search", (d, w) -> {
                    ZeroDiagnosticsStore.EventFilter filter = new ZeroDiagnosticsStore.EventFilter();
                    filter.minSeverity = sevs[chosenSev[0]];
                    filter.searchText = searchInput.getText().toString();
                    filter.componentContains = compInput.getText().toString();
                    filter.limit = 120;
                    List<DiagnosticsContracts.DiagnosticEvent> list = store.queryEvents(filter).getValue();
                    String formatted = list == null || list.isEmpty()
                            ? "No matching events found."
                            : ZeroDiagnosticsStore.formatEventsForExport(list);
                    new AlertDialog.Builder(ctx)
                            .setTitle("Filtered Events (" + (list != null ? list.size() : 0) + ")")
                            .setMessage(formatted)
                            .setPositiveButton("Copy Redacted Output", (dd, ww) -> copyText(ctx, formatted))
                            .setNegativeButton("Close", null)
                            .show();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private static void showSessionsList(@NonNull Context ctx,
                                         @NonNull ZeroLaunchTimelineService timeline,
                                         @NonNull List<DiagnosticsContracts.LaunchSession> sessions) {
        if (sessions.isEmpty()) {
            Toast.makeText(ctx, "No launch timeline sessions recorded yet", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] rows = new String[sessions.size()];
        for (int i = 0; i < sessions.size(); i++) {
            DiagnosticsContracts.LaunchSession s = sessions.get(i);
            rows[i] = s.profileKey + " · " + s.outcome
                    + "\n" + DateFormat.getDateTimeInstance().format(new Date(s.startedAtEpochMs));
        }
        new AlertDialog.Builder(ctx)
                .setTitle("Recent Launch Sessions")
                .setItems(rows, (d, idx) -> {
                    ZeroLaunchTimelineService.CoherentTimeline tl =
                            timeline.buildCoherentTimeline(sessions.get(idx).sessionId).getValue();
                    if (tl == null) return;
                    StringBuilder sb = new StringBuilder();
                    sb.append("Profile: ").append(tl.session.profileKey)
                            .append("\nOutcome: ").append(tl.session.outcome)
                            .append(tl.failureStage != null ? "\nFailed Stage: " + tl.failureStage : "")
                            .append("\n\n");
                    for (ZeroLaunchTimelineService.TimelineStageGroup grp : tl.stageGroups) {
                        sb.append("=== ").append(grp.stage.name())
                                .append(grp.hasErrors ? " [ERROR]" : " [OK]")
                                .append(" (").append(grp.events.size()).append(" events) ===\n");
                        for (DiagnosticsContracts.DiagnosticEvent e : grp.events) {
                            sb.append("  • [").append(e.severity).append("] ").append(e.message).append('\n');
                        }
                    }
                    new AlertDialog.Builder(ctx)
                            .setTitle("Launch Timeline")
                            .setMessage(sb.toString().trim())
                            .setPositiveButton("Copy Timeline", (dd, ww) -> copyText(ctx, sb.toString()))
                            .setNegativeButton("Close", null)
                            .show();
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private static void showRetentionDialog(@NonNull Context ctx, @NonNull ZeroDiagnosticsStore store) {
        String[] presets = {
                "Compact (500 events · 512 KB · 7 days)",
                "Balanced (2500 events · 2 MB · 14 days)",
                "Extended (5000 events · 4 MB · 30 days)"
        };
        new AlertDialog.Builder(ctx)
                .setTitle("Log Retention Limits")
                .setItems(presets, (d, which) -> {
                    ZeroDiagnosticsStore.RetentionPolicy p = new ZeroDiagnosticsStore.RetentionPolicy();
                    if (which == 0) {
                        p.maxEvents = 500;
                        p.maxFileBytes = 512L * 1024L;
                        p.maxAgeMs = 7L * 24 * 60 * 60 * 1000L;
                    } else if (which == 2) {
                        p.maxEvents = 5000;
                        p.maxFileBytes = 4L * 1024L * 1024L;
                        p.maxAgeMs = 30L * 24 * 60 * 60 * 1000L;
                    }
                    store.updateRetentionPolicy(p);
                    Toast.makeText(ctx, "Updated retention policy", Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    private static void copyFiltered(@NonNull Context ctx, @Nullable List<DiagnosticsContracts.DiagnosticEvent> events) {
        if (events == null || events.isEmpty()) {
            Toast.makeText(ctx, "No events to copy", Toast.LENGTH_SHORT).show();
            return;
        }
        copyText(ctx, ZeroDiagnosticsStore.formatEventsForExport(events));
    }

    private static void copyText(@NonNull Context ctx, @NonNull String text) {
        ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("zero_diagnostics", text));
            Toast.makeText(ctx, "Redacted diagnostics copied", Toast.LENGTH_SHORT).show();
        }
    }

    private static void showEnvironmentHealth(@NonNull Context ctx) {
        ZeroEnvironmentInspector.EnvironmentSnapshot snap =
                ZeroDiagnosticsLogBridge.captureEnvironmentSnapshot(ctx, null);
        ZeroEnvironmentInspector.EnvironmentReport report = ZeroEnvironmentInspector.inspect(snap);
        new AlertDialog.Builder(ctx)
                .setTitle("Environment Health (" + report.errorCount() + " errors, " + report.warningCount() + " warnings)")
                .setMessage(report.formatSummary())
                .setPositiveButton("Copy Report", (d, w) -> copyText(ctx, report.formatSummary()))
                .setNegativeButton("Close", null)
                .show();
    }

    private static void showFailureAnalysis(@NonNull Context ctx, @NonNull ZeroDiagnosticsStore store) {
        String rawTail = readLatestLogTail(ctx);
        List<DiagnosticsContracts.DiagnosticEvent> recent = store.queryRecentEvents(100).getValue();
        ZeroFailureAnalyzer.AnalysisResult res = ZeroFailureAnalyzer.analyze(
                rawTail, rawTail.isEmpty() ? 0 : 1, false, rawTail.contains("FATAL"), recent);

        StringBuilder msg = new StringBuilder();
        msg.append("Outcome: ").append(res.outcome.name())
                .append("\nConfidence: ").append(res.confidence.displayName)
                .append("\nCategory: ").append(res.category.name())
                .append("\n\n").append(res.headline).append("\n\n");
        if (!res.confirmedFacts.isEmpty()) {
            msg.append("Confirmed Facts:\n");
            for (String f : res.confirmedFacts) msg.append("• ").append(f).append('\n');
        }
        if (!res.possibleCauses.isEmpty()) {
            msg.append("\nPossible Causes:\n");
            for (String c : res.possibleCauses) msg.append("? ").append(c).append('\n');
        }
        if (!res.matchedEvidenceLines.isEmpty()) {
            msg.append("\nEvidence Lines:\n");
            for (String ev : res.matchedEvidenceLines) msg.append("> ").append(ev).append('\n');
        }
        new AlertDialog.Builder(ctx)
                .setTitle("Failure Intelligence (Offline)")
                .setMessage(msg.toString().trim())
                .setPositiveButton("Copy Analysis", (d, w) -> copyText(ctx, msg.toString()))
                .setNegativeButton("Close", null)
                .show();
    }

    private static void showRepairCenter(@NonNull Context ctx) {
        ZeroProfileManager profMgr = AndroidProfileBridge.getManager(ctx);
        ZeroRepairCenter repair = new ZeroRepairCenter(ZeroStorageRoots.fromContext(ctx));
        List<ZeroProfileData.ProfileOverview> profs = profMgr.listOverviews().getValue();
        List<ZeroRepairCenter.RepairRecord> history = repair.listRepairHistory();

        String[] items = {
                "Repair Profile Configuration (" + (profs != null ? profs.size() : 0) + " profiles)",
                "Rollback Previous Repair (" + history.size() + " recorded)"
        };
        new AlertDialog.Builder(ctx)
                .setTitle("Zero Repair Center")
                .setItems(items, (d, which) -> {
                    if (which == 0) {
                        if (profs == null || profs.isEmpty()) {
                            Toast.makeText(ctx, "Create or save a Zero Profile first", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        String[] pNames = new String[profs.size()];
                        for (int i = 0; i < profs.size(); i++) pNames[i] = profs.get(i).name;
                        new AlertDialog.Builder(ctx)
                                .setTitle("Select Profile to Repair")
                                .setItems(pNames, (dd, idx) -> showProfileRepairActions(ctx, profMgr, repair, profs.get(idx).profileId))
                                .show();
                    } else {
                        if (history.isEmpty()) {
                            Toast.makeText(ctx, "No repair history available", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        String[] rLabels = new String[history.size()];
                        for (int i = 0; i < history.size(); i++) {
                            ZeroRepairCenter.RepairRecord r = history.get(i);
                            rLabels[i] = r.actionType + (r.rolledBack ? " [Rolled Back]" : " [Reversible]");
                        }
                        new AlertDialog.Builder(ctx)
                                .setTitle("Rollback Repair")
                                .setItems(rLabels, (dd, idx) -> {
                                    ZeroResult<Void> rb = repair.rollbackRepair(profMgr, history.get(idx).recordId);
                                    Toast.makeText(ctx, rb.isSuccess()
                                            ? "Rolled back repair cleanly" : rb.getError().toString(), Toast.LENGTH_LONG).show();
                                })
                                .show();
                    }
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private static void showProfileRepairActions(@NonNull Context ctx,
                                                 @NonNull ZeroProfileManager mgr,
                                                 @NonNull ZeroRepairCenter repair,
                                                 @NonNull String profileId) {
        ZeroProfileData.ProfileRecord prof = mgr.getProfile(profileId).getValue();
        if (prof == null) return;
        String[] actions = {
                "Reset Conflicting JVM Flags (With Backup)",
                "Switch Renderer to MobileGlues Fallback (With Backup)"
        };
        new AlertDialog.Builder(ctx)
                .setTitle("Repair: " + prof.name)
                .setItems(actions, (d, which) -> {
                    ZeroRepairCenter.RepairPreview preview = which == 0
                            ? repair.previewCleanConflictingJvmArgs(prof)
                            : repair.previewSwitchSafeRenderer(prof, "opengles_mobileglues");
                    new AlertDialog.Builder(ctx)
                            .setTitle("Confirm Proposed Repair")
                            .setMessage(preview.proposedChangeSummary + "\n\nA backup snapshot will be created before applying.")
                            .setPositiveButton("Apply Repair", (dd, w) -> {
                                ZeroResult<ZeroRepairCenter.RepairRecord> exec = repair.executeConfirmedProfileRepair(
                                        mgr, profileId, preview.actionType,
                                        which == 0 ? "" : "opengles_mobileglues", true);
                                Toast.makeText(ctx, exec.isSuccess()
                                        ? "Repair applied with backup" : exec.getError().toString(), Toast.LENGTH_LONG).show();
                            })
                            .setNegativeButton("Cancel", null)
                            .show();
                })
                .show();
    }

    private static void showReportExportPreview(@NonNull Context ctx,
                                                @NonNull ZeroDiagnosticsStore store,
                                                @NonNull ZeroLaunchTimelineService timeline) {
        ZeroEnvironmentInspector.EnvironmentSnapshot envSnap =
                ZeroDiagnosticsLogBridge.captureEnvironmentSnapshot(ctx, null);
        ZeroEnvironmentInspector.EnvironmentReport envRep = ZeroEnvironmentInspector.inspect(envSnap);
        String tail = readLatestLogTail(ctx);
        List<DiagnosticsContracts.DiagnosticEvent> events = store.queryRecentEvents(100).getValue();
        List<DiagnosticsContracts.LaunchSession> recentSessions = timeline.listRecentSessions(1);
        ZeroLaunchTimelineService.CoherentTimeline tl = recentSessions.isEmpty() ? null
                : timeline.buildCoherentTimeline(recentSessions.get(0).sessionId).getValue();
        ZeroFailureAnalyzer.AnalysisResult analysis = ZeroFailureAnalyzer.analyze(
                tail, tail.isEmpty() ? 0 : 1, false, tail.contains("FATAL"), events);

        ZeroDiagnosticReportService svc = new ZeroDiagnosticReportService(ZeroStorageRoots.fromContext(ctx));
        ZeroDiagnosticReportService.SanitizedBundle bundle = svc.buildSanitizedReport(
                BuildConfig.VERSION_NAME, envSnap, envRep, tl, analysis, events, tail);

        new AlertDialog.Builder(ctx)
                .setTitle("Sanitized Report Preview")
                .setMessage(bundle.previewText)
                .setPositiveButton("Save Export File", (d, w) -> {
                    ZeroResult<File> written = svc.exportReportTextFile(bundle);
                    Toast.makeText(ctx, written.isSuccess()
                            ? "Saved to " + written.requireValue().getName()
                            : written.getError().toString(), Toast.LENGTH_LONG).show();
                })
                .setNeutralButton("Copy", (d, w) -> copyText(ctx, bundle.previewText))
                .setNegativeButton("Close", null)
                .show();
    }

    @NonNull
    private static String readLatestLogTail(@NonNull Context ctx) {
        try {
            File logFile = ProfileLogStore.forCurrentProfile(ctx);
            if (!logFile.isFile() && Tools.DIR_GAME_HOME != null) {
                logFile = new File(Tools.DIR_GAME_HOME, Tools.LAST_CRASH_LOG_NAME);
            }
            if (!logFile.isFile()) return "";
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(
                    new FileInputStream(logFile), StandardCharsets.UTF_8))) {
                String line;
                int lines = 0;
                while ((line = br.readLine()) != null && lines++ < 300) {
                    sb.append(line).append('\n');
                }
            }
            return sb.toString();
        } catch (Throwable ignored) {
            return "";
        }
    }
}
