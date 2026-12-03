package net.kdt.pojavlaunch.zero.diagnostics;

import static org.junit.Assert.*;

import net.kdt.pojavlaunch.zero.core.ZeroError;
import net.kdt.pojavlaunch.zero.core.ZeroResult;
import net.kdt.pojavlaunch.zero.core.ZeroSecretRedactor;
import net.kdt.pojavlaunch.zero.core.ZeroStorageRoots;
import net.kdt.pojavlaunch.zero.core.contracts.DiagnosticsContracts;
import net.kdt.pojavlaunch.zero.profiles.ZeroProfileData;
import net.kdt.pojavlaunch.zero.profiles.ZeroProfileManager;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;

public class ZeroDiagnosticsIntelligenceAndRepairTest {

    @Rule
    public TemporaryFolder tempDir = new TemporaryFolder();

    @Test
    public void environmentInspectorFindsRuntimeJvmRendererDependencyAndStorageIssues() {
        ZeroEnvironmentInspector.EnvironmentSnapshot bad = new ZeroEnvironmentInspector.EnvironmentSnapshot();
        bad.runtimeName = "Internal-21";
        bad.runtimeBinaryExists = true;
        bad.runtimeBinaryExecutable = false; // Not executable
        bad.deviceArch = "arm64";
        bad.runtimeArch = "arm32"; // Arch mismatch checked if exec ok
        bad.jvmArgs = "-XX:+UseG1GC -XX:+UseZGC"; // Conflicting GCs
        bad.allocatedRamMb = 6000;
        bad.freeRamMb = 3000;
        bad.rendererId = "vulkan_zink";
        bad.rendererLibraryAvailable = false;
        bad.mcVersionId = "forge-1.20.1";
        bad.modLoader = "fabric";
        bad.declaredDependencies.add("fabric-api");
        bad.installedModIds = Collections.emptySet();
        bad.missingLibrariesOrNatives.add("lwjgl-glfw.jar");
        bad.storageWritable = false;

        ZeroEnvironmentInspector.EnvironmentReport report = ZeroEnvironmentInspector.inspect(bad);
        assertTrue(report.errorCount() >= 4);
        String summary = report.formatSummary();
        assertTrue(summary.contains("execute permission"));
        assertTrue(summary.contains("Garbage Collector"));
        assertTrue(summary.contains("Renderer backend unavailable"));
        assertTrue(summary.contains("Loader/version mismatch"));
        assertTrue(summary.contains("fabric-api"));
        assertTrue(summary.contains("lwjgl-glfw.jar"));
        assertTrue(summary.contains("not writable"));
    }

    @Test
    public void failureAnalyzerDistinguishesExitCodesCrashesMalformedLogsAndConfidence() {
        // 1. Clean exit
        ZeroFailureAnalyzer.AnalysisResult clean = ZeroFailureAnalyzer.analyze("Stopping!\n", 0, false, false, null);
        assertEquals(ZeroFailureAnalyzer.OutcomeClassification.CLEAN_EXIT, clean.outcome);
        assertEquals(ZeroFailureAnalyzer.ConfidenceLabel.CONFIRMED, clean.confidence);

        // 2. User cancellation
        ZeroFailureAnalyzer.AnalysisResult cancel = ZeroFailureAnalyzer.analyze("", 143, true, false, null);
        assertEquals(ZeroFailureAnalyzer.OutcomeClassification.USER_CANCELLED, cancel.outcome);

        // 3. Non-zero exit WITHOUT crash evidence MUST NOT falsely claim confirmed crash!
        ZeroFailureAnalyzer.AnalysisResult indeterminate = ZeroFailureAnalyzer.analyze(
                "garbled binary output ### \u0000\u0001\u0002", 1, false, false, null);
        assertEquals(ZeroFailureAnalyzer.OutcomeClassification.INDETERMINATE_NON_ZERO_EXIT, indeterminate.outcome);
        assertEquals(ZeroFailureAnalyzer.ConfidenceLabel.INSUFFICIENT_EVIDENCE, indeterminate.confidence);

        // 4. OutOfMemoryError yields CONFIRMED + evidence lines + separated facts vs possible causes
        ZeroFailureAnalyzer.AnalysisResult oom = ZeroFailureAnalyzer.analyze(
                "[main/ERROR]: java.lang.OutOfMemoryError: Java heap space\n\tat net.minecraft.Main.main(Main.java:10)",
                1, false, true, null);
        assertEquals(ZeroFailureAnalyzer.OutcomeClassification.CONFIRMED_CRASH, oom.outcome);
        assertEquals(ZeroFailureAnalyzer.FailureCategory.MEMORY_RESOURCE, oom.category);
        assertEquals(ZeroFailureAnalyzer.ConfidenceLabel.CONFIRMED, oom.confidence);
        assertFalse(oom.matchedEvidenceLines.isEmpty());
        assertFalse(oom.confirmedFacts.isEmpty());
        assertFalse(oom.possibleCauses.isEmpty());

        // 5. Missing mod dependency yields LAUNCH_FAILURE + MISSING_DEPENDENCY
        ZeroFailureAnalyzer.AnalysisResult modDep = ZeroFailureAnalyzer.analyze(
                "net.fabricmc.loader.impl.FormattedException: Mod resolution encountered an incompatible mod set! Mod 'sodium' requires version >=0.100.0 of 'fabric-api'",
                1, false, false, null);
        assertEquals(ZeroFailureAnalyzer.OutcomeClassification.LAUNCH_FAILURE, modDep.outcome);
        assertEquals(ZeroFailureAnalyzer.FailureCategory.MISSING_DEPENDENCY, modDep.category);
    }

    @Test
    public void repairCenterRequiresConfirmationBacksUpAndRollsBackCleanly() throws Exception {
        ZeroStorageRoots roots = new ZeroStorageRoots(tempDir.newFolder("diag_rep"));
        ZeroProfileManager mgr = new ZeroProfileManager(roots);
        ZeroRepairCenter repair = new ZeroRepairCenter(roots);

        ZeroProfileData.ProfileRecord p = new ZeroProfileData.ProfileRecord();
        p.profileId = "zp_rep_1";
        p.name = "Broken Flags";
        p.mcVersionId = "1.21.11";
        p.jvmArgs = "-XX:+UseG1GC -XX:+UseZGC";
        p.rendererId = "vulkan_zink";
        mgr.createProfile(p).requireValue();

        ZeroRepairCenter.RepairPreview preview = repair.previewCleanConflictingJvmArgs(p);
        assertTrue(preview.reversible);

        // Unconfirmed attempt must fail without altering profile
        ZeroResult<ZeroRepairCenter.RepairRecord> unconfirmed = repair.executeConfirmedProfileRepair(
                mgr, p.profileId, ZeroRepairCenter.REPAIR_CLEAN_JVM_ARGS, "", false);
        assertTrue(unconfirmed.isFailure());
        assertEquals("-XX:+UseG1GC -XX:+UseZGC", mgr.getProfile(p.profileId).requireValue().jvmArgs);

        // Confirmed repair clears flags and writes backup revision + history record
        ZeroRepairCenter.RepairRecord applied = repair.executeConfirmedProfileRepair(
                mgr, p.profileId, ZeroRepairCenter.REPAIR_CLEAN_JVM_ARGS, "", true).requireValue();
        assertEquals("", mgr.getProfile(p.profileId).requireValue().jvmArgs);
        assertEquals(1, mgr.listRevisions(p.profileId).requireValue().size());

        // Rollback restores exact original JVM flags cleanly
        assertTrue(repair.rollbackRepair(mgr, applied.recordId).isSuccess());
        assertEquals("-XX:+UseG1GC -XX:+UseZGC", mgr.getProfile(p.profileId).requireValue().jvmArgs);

        // Second rollback must be rejected cleanly
        assertEquals(ZeroError.Code.CONFLICT, repair.rollbackRepair(mgr, applied.recordId).getError().code);
    }

    @Test
    public void sanitizedDiagnosticReportScrubsTokensHeadersAndPrivatePaths() throws Exception {
        ZeroStorageRoots roots = new ZeroStorageRoots(tempDir.newFolder("diag_rpt"));
        ZeroDiagnosticReportService svc = new ZeroDiagnosticReportService(roots);

        ZeroEnvironmentInspector.EnvironmentSnapshot snap = new ZeroEnvironmentInspector.EnvironmentSnapshot();
        snap.runtimeName = "Internal-21";
        snap.runtimeBinaryExists = true;
        snap.runtimeBinaryExecutable = true;
        snap.rendererId = "opengles_mobileglues";
        snap.mcVersionId = "1.21.11";
        snap.modLoader = "fabric";
        snap.installedModIds = new HashSet<>(Arrays.asList("sodium", "lithium"));

        ZeroEnvironmentInspector.EnvironmentReport envRep = ZeroEnvironmentInspector.inspect(snap);
        String dirtyLog = "Launched with --accessToken super_secret_token_777\n"
                + "Reading /data/user/0/com.zerolauncher.app/accounts/PlayerOne.json\n"
                + "Authorization: Bearer jwt_secret_token_888\n"
                + "Storage /storage/emulated/0/Android/data/com.zerolauncher.app/files\n";

        DiagnosticsContracts.DiagnosticEvent evt = new DiagnosticsContracts.DiagnosticEvent();
        evt.eventId = "evt_1";
        evt.timestampEpochMs = System.currentTimeMillis();
        evt.processName = ":launcher";
        evt.component = "auth";
        evt.severity = DiagnosticsContracts.Severity.ERROR;
        evt.code = "AUTH";
        evt.message = "Failed refresh msaRefreshToken=tok_refresh_xyz";

        ZeroFailureAnalyzer.AnalysisResult analysis = ZeroFailureAnalyzer.analyze(dirtyLog, 1, false, false, Collections.singletonList(evt));
        ZeroDiagnosticReportService.SanitizedBundle bundle = svc.buildSanitizedReport(
                "3.1.0", snap, envRep, null, analysis, Collections.singletonList(evt), dirtyLog);

        assertFalse(bundle.previewText.contains("super_secret_token_777"));
        assertFalse(bundle.previewText.contains("PlayerOne.json"));
        assertFalse(bundle.previewText.contains("jwt_secret_token_888"));
        assertFalse(bundle.previewText.contains("tok_refresh_xyz"));
        assertFalse(bundle.previewText.contains("/data/user/0/"));
        assertFalse(ZeroSecretRedactor.containsPotentialSecret(bundle.previewText));

        File exported = svc.exportReportTextFile(bundle).requireValue();
        String onDisk = new String(Files.readAllBytes(exported.toPath()), StandardCharsets.UTF_8);
        assertEquals(bundle.previewText, onDisk);
    }
}
