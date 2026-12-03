package net.kdt.pojavlaunch.zero;

import static org.junit.Assert.*;

import net.kdt.pojavlaunch.zero.core.ZeroArchiveSafety;
import net.kdt.pojavlaunch.zero.core.ZeroBase64;
import net.kdt.pojavlaunch.zero.core.ZeroError;
import net.kdt.pojavlaunch.zero.core.ZeroIo;
import net.kdt.pojavlaunch.zero.core.ZeroOperationLog;
import net.kdt.pojavlaunch.zero.core.ZeroResult;
import net.kdt.pojavlaunch.zero.core.ZeroSecretRedactor;
import net.kdt.pojavlaunch.zero.core.ZeroStorageRoots;
import net.kdt.pojavlaunch.zero.core.contracts.DiagnosticsContracts;
import net.kdt.pojavlaunch.zero.core.contracts.ExtensionContracts;
import net.kdt.pojavlaunch.zero.core.contracts.ProfileContracts;
import net.kdt.pojavlaunch.zero.core.contracts.SyncContracts;
import net.kdt.pojavlaunch.zero.diagnostics.ZeroDiagnosticReportService;
import net.kdt.pojavlaunch.zero.diagnostics.ZeroDiagnosticsStore;
import net.kdt.pojavlaunch.zero.diagnostics.ZeroEnvironmentInspector;
import net.kdt.pojavlaunch.zero.diagnostics.ZeroFailureAnalyzer;
import net.kdt.pojavlaunch.zero.extensions.ZexPackageService;
import net.kdt.pojavlaunch.zero.extensions.ZeroExtensionManager;
import net.kdt.pojavlaunch.zero.extensions.ZeroExtensionModels;
import net.kdt.pojavlaunch.zero.profiles.ZProfileArchiveService;
import net.kdt.pojavlaunch.zero.profiles.ZeroProfileData;
import net.kdt.pojavlaunch.zero.profiles.ZeroProfileLinkService;
import net.kdt.pojavlaunch.zero.profiles.ZeroProfileManager;
import net.kdt.pojavlaunch.zero.profiles.ZeroProfileRevisionService;
import net.kdt.pojavlaunch.zero.profiles.ZeroProfileValidator;
import net.kdt.pojavlaunch.zero.sync.ZeroLocalSyncClient;
import net.kdt.pojavlaunch.zero.sync.ZeroLocalSyncServer;
import net.kdt.pojavlaunch.zero.sync.ZeroSyncManifestBuilder;
import net.kdt.pojavlaunch.zero.sync.ZeroSyncMigrationEngine;
import net.kdt.pojavlaunch.zero.sync.ZeroSyncPairingService;
import net.kdt.pojavlaunch.zero.sync.ZeroSyncTransport;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.net.InetAddress;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Phase 10 cross-system integration test suite spanning Zero Profiles,
 * Zero Sync, Zero Diagnostics, and Zero Extensions together.
 */
public class ZeroIntegrationWorkflowsTest {

    @Rule
    public TemporaryFolder tempDir = new TemporaryFolder();

    /**
     * Workflow 1: Profile .zprofile export -> Zero Sync loopback transfer -> import ->
     * missing dependency validation -> EnvironmentInspector + sanitized diagnostic report.
     */
    @Test
    public void workflow1_profileArchiveSyncValidationAndSanitizedReport() throws Exception {
        ZeroStorageRoots senderRoots = new ZeroStorageRoots(tempDir.newFolder("w1_sender"));
        ZeroStorageRoots receiverRoots = new ZeroStorageRoots(tempDir.newFolder("w1_receiver"));

        File gameDir = tempDir.newFolder("w1_game");
        assertTrue(new File(gameDir, "config").mkdirs());
        ZeroIo.writeUtf8(new File(gameDir, "options.txt"), "renderDistance:12\n");
        ZeroIo.writeUtf8(new File(gameDir, "config/sodium.json"),
                "{\"accessToken\":\"super_secret_w1_token\",\"quality\":2}");

        ZeroProfileManager senderMgr = new ZeroProfileManager(senderRoots);
        ZeroProfileData.ProfileRecord profile = new ZeroProfileData.ProfileRecord();
        profile.profileId = "zp_w1";
        profile.name = "Obsidian Modpack";
        profile.bundleType = ProfileContracts.BundleType.COMPLETE;
        profile.mcVersionId = "1.21.11";
        profile.modLoader = "fabric";
        profile.runtimeName = "Internal-21";
        profile.rendererId = "vulkan_zink";
        profile.modReferences.add(new ZeroProfileData.ModRef("fabric-api", "0.100.0", "fabric-api.jar", true));
        profile.modReferences.add(new ZeroProfileData.ModRef("sodium", "0.6.0", "sodium.jar", false));
        senderMgr.createProfile(profile).requireValue();

        File exportStage = tempDir.newFolder("w1_exports");
        File archive = new File(exportStage, "obsidian.zprofile");
        ZProfileArchiveService.ExportRequest exportReq = new ZProfileArchiveService.ExportRequest(
                profile, ZProfileArchiveService.ExportMode.LIGHTWEIGHT, gameDir);
        exportReq.selectedRelativeFiles.add("options.txt");
        exportReq.selectedRelativeFiles.add("config/sodium.json");
        ZProfileArchiveService.exportArchive(exportReq, archive).requireValue();

        ZeroSyncPairingService senderPairing = new ZeroSyncPairingService(senderRoots);
        ZeroSyncPairingService recvPairing = new ZeroSyncPairingService(receiverRoots);
        List<ZeroSyncManifestBuilder.CategorySourceRoot> sources = Arrays.asList(
                new ZeroSyncManifestBuilder.CategorySourceRoot(
                        SyncContracts.SyncCategory.PROFILES, senderRoots.profilesDir(), "profiles"),
                new ZeroSyncManifestBuilder.CategorySourceRoot(
                        SyncContracts.SyncCategory.LAUNCHER_SETTINGS, exportStage, "exports")
        );

        try (ZeroLocalSyncServer server = new ZeroLocalSyncServer(senderPairing, sources)) {
            int port = server.start(InetAddress.getByName("127.0.0.1"), 0).requireValue();
            ZeroSyncPairingService.PairingOffer offer =
                    senderPairing.createShortLivedOffer("127.0.0.1", port, 60_000L);
            server.setActivePairingOffer(offer);

            ZeroLocalSyncClient client = new ZeroLocalSyncClient(recvPairing);
            SyncContracts.SyncDevice remote = client.pairWithOffer(offer, offer.pairingCode).requireValue();

            ZeroSyncMigrationEngine engine = new ZeroSyncMigrationEngine(receiverRoots, recvPairing);
            ZeroSyncMigrationEngine.StagedTransfer staged = engine.pullFromPeer(
                    remote, client,
                    EnumSet.of(SyncContracts.SyncCategory.PROFILES, SyncContracts.SyncCategory.LAUNCHER_SETTINGS),
                    null, null).requireValue();

            File recvExports = tempDir.newFolder("w1_recv_exports");
            Map<SyncContracts.SyncCategory, File> destMap = new HashMap<>();
            destMap.put(SyncContracts.SyncCategory.PROFILES, receiverRoots.profilesDir());
            destMap.put(SyncContracts.SyncCategory.LAUNCHER_SETTINGS, recvExports);
            engine.applyStagedToDestinations(staged, destMap, false).requireValue();

            File transferredArchive = new File(recvExports, "exports/obsidian.zprofile");
            assertTrue(transferredArchive.isFile());

            File importedGameDir = tempDir.newFolder("w1_recv_game");
            ZProfileArchiveService.ImportResult imported = ZProfileArchiveService.importArchive(
                    transferredArchive, importedGameDir, null).requireValue();
            String importedCfg = ZeroIo.readUtf8(new File(importedGameDir, "config/sodium.json"));
            assertFalse(importedCfg.contains("super_secret_w1_token"));

            // Validate missing runtime & mod dependencies
            ZeroProfileValidator.EnvironmentProbe missingEnv = new ZeroProfileValidator.EnvironmentProbe() {
                @Override public boolean isRuntimeInstalled(String r) { return false; }
                @Override public boolean isVersionInstalled(String v) { return true; }
                @Override public boolean isRendererSupported(String r) { return false; }
                @Override public Set<String> getInstalledModIds(String d) { return Collections.emptySet(); }
                @Override public boolean instanceExists(String k) { return true; }
            };
            ZeroProfileValidator.ValidationReport valReport = ZeroProfileValidator.validate(
                    imported.profile, missingEnv, importedGameDir.getAbsolutePath(), true);
            assertTrue(valReport.hasErrors());

            // Run EnvironmentInspector + FailureAnalyzer + sanitized Diagnostics report
            ZeroEnvironmentInspector.EnvironmentSnapshot snap = new ZeroEnvironmentInspector.EnvironmentSnapshot();
            snap.runtimeName = imported.profile.runtimeName;
            snap.runtimeBinaryExists = false;
            snap.rendererId = imported.profile.rendererId;
            snap.rendererLibraryAvailable = false;
            snap.mcVersionId = imported.profile.mcVersionId;
            snap.modLoader = imported.profile.modLoader;
            snap.declaredDependencies.add("fabric-api");
            ZeroEnvironmentInspector.EnvironmentReport envRep = ZeroEnvironmentInspector.inspect(snap);
            assertTrue(envRep.errorCount() >= 2);
            assertTrue(envRep.findings.size() >= 3);

            ZeroDiagnosticReportService reportSvc = new ZeroDiagnosticReportService(receiverRoots);
            ZeroDiagnosticReportService.SanitizedBundle bundle = reportSvc.buildSanitizedReport(
                    "3.1.0", snap, envRep, null,
                    ZeroFailureAnalyzer.analyze("Mod 'sodium' requires 'fabric-api'\n--accessToken cli_leak_999",
                            1, false, false, null),
                    Collections.<DiagnosticsContracts.DiagnosticEvent>emptyList(),
                    "Authorization: Bearer bearer_leak_888\n/data/user/0/com.zerolauncher.app/accounts/Steve.json");
            assertFalse(ZeroSecretRedactor.containsPotentialSecret(bundle.previewText));
            assertFalse(bundle.previewText.contains("cli_leak_999"));
            assertFalse(bundle.previewText.contains("bearer_leak_888"));
            assertFalse(bundle.previewText.contains("Steve.json"));
        }
    }

    /**
     * Workflow 2: Profile snapshot restore preview leaves unrelated options.txt untouched
     * while reverting profile configuration safely with auto-backup.
     */
    @Test
    public void workflow2_profileSnapshotRestoreLeavesUnrelatedFilesIntact() throws Exception {
        ZeroStorageRoots roots = new ZeroStorageRoots(tempDir.newFolder("w2_roots"));
        File instanceDir = tempDir.newFolder("w2_instance");
        File optionsTxt = new File(instanceDir, "options.txt");
        ZeroIo.writeUtf8(optionsTxt, "lang:en_us\nfov:0.5\n");

        ZeroProfileManager mgr = new ZeroProfileManager(roots);
        ZeroProfileRevisionService revSvc = new ZeroProfileRevisionService(mgr);

        ZeroProfileData.ProfileRecord p = new ZeroProfileData.ProfileRecord();
        p.profileId = "zp_w2";
        p.name = "Baseline Pack";
        p.mcVersionId = "1.21.11";
        p.rendererId = "opengles_mobileglues";
        p.graphicsSettings.put("renderDistance", "8");
        mgr.createProfile(p).requireValue();

        ProfileContracts.ProfileRevision r1 = revSvc.createSnapshot(p.profileId, "Baseline", null).requireValue();
        p.rendererId = "vulkan_zink";
        p.graphicsSettings.put("renderDistance", "20");
        mgr.updateProfile(p).requireValue();

        ZeroProfileRevisionService.RestorePreview preview = revSvc.previewRestore(p.profileId, r1.revisionId).requireValue();
        assertTrue(preview.diffFromCurrent.hasDifferences());

        ZeroProfileRevisionService.RestoreOutcome outcome =
                revSvc.restoreRevisionWithBackup(p.profileId, r1.revisionId, null).requireValue();
        assertEquals("opengles_mobileglues", outcome.restoredProfile.rendererId);
        assertEquals("lang:en_us\nfov:0.5\n", ZeroIo.readUtf8(optionsTxt));
    }

    /**
     * Workflow 3: Extension corrupt payload quarantine -> Diagnostics log capture via
     * ZeroOperationLog sink -> rollback to working version.
     */
    @Test
    public void workflow3_extensionQuarantineDiagnosticsSinkAndRollback() throws Exception {
        ZeroStorageRoots roots = new ZeroStorageRoots(tempDir.newFolder("w3_roots"));
        ZeroDiagnosticsStore diagStore = new ZeroDiagnosticsStore(roots);

        final List<ZeroOperationLog.Entry> captured = new ArrayList<>();
        ZeroOperationLog.global().setSink(entry -> {
            captured.add(entry);
            DiagnosticsContracts.DiagnosticEvent ev = new DiagnosticsContracts.DiagnosticEvent();
            ev.eventId = "evt_" + entry.timestampEpochMs + "_" + captured.size();
            ev.timestampEpochMs = entry.timestampEpochMs;
            ev.processName = ":launcher";
            ev.component = entry.component;
            ev.severity = entry.level == ZeroOperationLog.Level.ERROR
                    ? DiagnosticsContracts.Severity.ERROR : DiagnosticsContracts.Severity.INFO;
            ev.code = entry.errorCode != null ? entry.errorCode.name() : "INFO";
            ev.message = entry.operation + ": " + entry.message;
            diagStore.recordAsync(ev);
        });

        try {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
            kpg.initialize(256);
            KeyPair kp = kpg.generateKeyPair();
            ZexPackageService.TrustedKeyStore keys = new ZexPackageService.TrustedKeyStore();
            keys.registerX509PublicKey("w3_key", "EC", kp.getPublic().getEncoded());

            ZeroExtensionManager mgr = new ZeroExtensionManager(roots, 1000, keys);
            File goodZex = buildSignedThemeZex(new File(tempDir.getRoot(), "w3_v1.zex"),
                    "zero.theme.w3", "1.0.0", "{\"themeName\":\"Obsidian\",\"accentHex\":\"#7C3AED\"}", kp, "w3_key");
            mgr.installFromLocalArchive(goodZex).requireValue();
            mgr.enableExtension("zero.theme.w3").requireValue();

            // Update to v2.0.0 then simulate corrupt payload -> enable triggers FAILED_QUARANTINED
            File v2Zex = buildSignedThemeZex(new File(tempDir.getRoot(), "w3_v2.zex"),
                    "zero.theme.w3", "2.0.0", "{\"themeName\":\"Violet\",\"accentHex\":\"#A78BFA\"}", kp, "w3_key");
            mgr.installFromLocalArchive(v2Zex).requireValue();
            File brokenEntry = new File(roots.extensionsInstalledDir(), "zero.theme.w3/2.0.0/theme/tokens.json");
            ZeroIo.writeUtf8(brokenEntry, "{corrupt_json");

            ZeroResult<ZeroExtensionModels.InstalledExtension> enableBroken = mgr.enableExtension("zero.theme.w3");
            assertTrue(enableBroken.isFailure());
            assertEquals(ExtensionContracts.LifecycleState.FAILED_QUARANTINED,
                    mgr.getInstalled("zero.theme.w3").requireValue().state);

            // Roll back cleanly to working v1.0.0
            ZeroExtensionModels.InstalledExtension rolled = mgr.rollbackExtension("zero.theme.w3").requireValue();
            assertEquals("1.0.0", rolled.activeVersion);
            mgr.enableExtension("zero.theme.w3").requireValue();
            assertEquals("#7C3AED", mgr.loadActiveThemePayload("zero.theme.w3").requireValue().accentHex);

            assertTrue(diagStore.flush(3000));
            ZeroDiagnosticsStore.EventFilter filter = new ZeroDiagnosticsStore.EventFilter();
            filter.searchText = "zero.extensions";
            List<DiagnosticsContracts.DiagnosticEvent> events = diagStore.queryEvents(filter).requireValue();
            assertFalse(events.isEmpty());
        } finally {
            ZeroOperationLog.global().setSink(null);
        }
    }

    /**
     * Workflow 4: Bidirectional config divergence -> conflict detection -> explicit
     * conflict resolution preserving chosen keys/files with zero silent overwrites.
     */
    @Test
    public void workflow4_bidirectionalDivergenceRequiresExplicitConflictResolution() throws Exception {
        ZeroStorageRoots senderRoots = new ZeroStorageRoots(tempDir.newFolder("w4_s"));
        ZeroStorageRoots recvRoots = new ZeroStorageRoots(tempDir.newFolder("w4_r"));
        ZeroSyncPairingService senderPairing = new ZeroSyncPairingService(senderRoots);
        ZeroSyncPairingService recvPairing = new ZeroSyncPairingService(recvRoots);

        File sCtrl = tempDir.newFolder("w4_s_ctrl");
        File rCtrl = tempDir.newFolder("w4_r_ctrl");
        ZeroIo.writeUtf8(new File(sCtrl, "hud.json"), "{\"scale\":110,\"remoteFlag\":true}");
        ZeroIo.writeUtf8(new File(rCtrl, "hud.json"), "{\"scale\":85,\"localFlag\":true}");

        List<ZeroSyncManifestBuilder.CategorySourceRoot> sSrc = Collections.singletonList(
                new ZeroSyncManifestBuilder.CategorySourceRoot(SyncContracts.SyncCategory.CONTROLS, sCtrl, "controls"));
        List<ZeroSyncManifestBuilder.CategorySourceRoot> rSrc = Collections.singletonList(
                new ZeroSyncManifestBuilder.CategorySourceRoot(SyncContracts.SyncCategory.CONTROLS, rCtrl, "controls"));

        try (ZeroLocalSyncServer server = new ZeroLocalSyncServer(senderPairing, sSrc)) {
            int port = server.start(InetAddress.getByName("127.0.0.1"), 0).requireValue();
            ZeroSyncPairingService.PairingOffer offer =
                    senderPairing.createShortLivedOffer("127.0.0.1", port, 60_000L);
            server.setActivePairingOffer(offer);

            ZeroLocalSyncClient client = new ZeroLocalSyncClient(recvPairing);
            SyncContracts.SyncDevice remote = client.pairWithOffer(offer, offer.pairingCode).requireValue();

            ZeroSyncMigrationEngine engine = new ZeroSyncMigrationEngine(recvRoots, recvPairing);
            ZeroSyncMigrationEngine.DeltaPullPlan plan = engine.prepareDeltaPullPlan(
                    remote, client, rSrc, EnumSet.of(SyncContracts.SyncCategory.CONTROLS)).requireValue();
            assertEquals(1, plan.summary.conflicts.size());

            ZeroSyncMigrationEngine.StagedTransfer staged = engine.executeDeltaPull(plan, client, null, null).requireValue();
            Map<SyncContracts.SyncCategory, File> destMap = Collections.singletonMap(SyncContracts.SyncCategory.CONTROLS, rCtrl);

            // Reject commit when unresolved
            ZeroResult<SyncContracts.SyncHistoryRecord> unres =
                    engine.commitDeltaWithResolutions(plan, staged, destMap, null);
            assertTrue(unres.isFailure());
            assertEquals(ZeroError.Code.CONFLICT, unres.getError().code);
            assertTrue(ZeroIo.readUtf8(new File(rCtrl, "hud.json")).contains("\"scale\":85"));

            // Resolve explicitly with SAFE_MERGE so local keys remain intact & new remote keys merge cleanly
            String conflictPath = plan.summary.conflicts.get(0).relativePath;
            Map<String, SyncContracts.ConflictResolution> choices = Collections.singletonMap(
                    conflictPath, SyncContracts.ConflictResolution.SAFE_MERGE);
            engine.commitDeltaWithResolutions(plan, staged, destMap, choices).requireValue();
            String merged = ZeroIo.readUtf8(new File(rCtrl, "hud.json"));
            assertTrue(merged.contains("\"scale\": 85"));
            assertTrue(merged.contains("\"localFlag\": true"));
            assertTrue(merged.contains("\"remoteFlag\": true"));
        }
    }

    /**
     * Workflow 5: Applying a profile whose runtime/version/mod dependencies are missing
     * blocks non-destructively and produces an actionable ValidationReport.
     */
    @Test
    public void workflow5_unavailableRuntimeBlocksProfileApplyWithoutMutatingInstance() throws Exception {
        ZeroStorageRoots roots = new ZeroStorageRoots(tempDir.newFolder("w5_roots"));
        ZeroProfileManager mgr = new ZeroProfileManager(roots);
        ZeroProfileLinkService link = new ZeroProfileLinkService(mgr);

        ZeroProfileData.ProfileRecord p = new ZeroProfileData.ProfileRecord();
        p.profileId = "zp_w5";
        p.name = "Requires Java 21";
        p.mcVersionId = "1.21.11";
        p.runtimeName = "Missing-Runtime-21";
        p.rendererId = "vulkan_zink";
        p.modReferences.add(new ZeroProfileData.ModRef("lithium", "0.14.0", "lithium.jar", true));
        mgr.createProfile(p).requireValue();

        final ZeroProfileLinkService.InstanceDescriptor inst = new ZeroProfileLinkService.InstanceDescriptor();
        inst.instanceKey = "inst_survival";
        inst.name = "Survival";
        inst.lastVersionId = "1.20.4";
        inst.javaDir = "Internal-17";
        inst.rendererName = "opengles_mobileglues";

        ZeroProfileLinkService.InstanceStore store = new ZeroProfileLinkService.InstanceStore() {
            @Override public ZeroProfileLinkService.InstanceDescriptor findInstance(String k) {
                return inst.instanceKey.equals(k) ? inst : null;
            }
            @Override public List<ZeroProfileLinkService.InstanceDescriptor> listInstances() {
                return Collections.singletonList(inst);
            }
            @Override public ZeroResult<ZeroProfileLinkService.InstanceDescriptor> createCompatibleInstance(ZeroProfileData.ProfileRecord rec) {
                return ZeroResult.ok(inst);
            }
            @Override public ZeroResult<Void> updateInstanceFields(ZeroProfileLinkService.InstanceDescriptor updated) {
                fail("Instance must never be mutated when pre-apply validation fails");
                return ZeroResult.ok(null);
            }
        };

        ZeroProfileValidator.EnvironmentProbe badEnv = new ZeroProfileValidator.EnvironmentProbe() {
            @Override public boolean isRuntimeInstalled(String r) { return false; }
            @Override public boolean isVersionInstalled(String v) { return false; }
            @Override public boolean isRendererSupported(String r) { return false; }
            @Override public Set<String> getInstalledModIds(String d) { return Collections.emptySet(); }
            @Override public boolean instanceExists(String k) { return true; }
        };

        ZeroResult<ZeroProfileLinkService.InstanceBackup> applyRes =
                link.applyProfileToInstance(p.profileId, inst.instanceKey, store, badEnv);
        assertTrue(applyRes.isFailure());
        assertEquals(ZeroError.Code.VALIDATION_FAILED, applyRes.getError().code);
        assertEquals("Internal-17", inst.javaDir);
        assertEquals("opengles_mobileglues", inst.rendererName);
    }

    /**
     * Workflow 6: Cancelled/interrupted sync retry preserves source cleanly and completes on retry.
     */
    @Test
    public void workflow6_cancelledSyncPreservesSourceAndCompletesOnRetry() throws Exception {
        ZeroStorageRoots recvRoots = new ZeroStorageRoots(tempDir.newFolder("w6_recv"));
        ZeroSyncPairingService pairing = new ZeroSyncPairingService(recvRoots);

        SyncContracts.SyncDevice peer = new SyncContracts.SyncDevice();
        peer.deviceId = "dev_w6";
        peer.displayName = "Peer";
        peer.publicKeyFingerprint = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        peer.trusted = true;

        final byte[] payload = "ZERO_LAUNCHER_RESUMABLE_SYNC_PAYLOAD".getBytes("UTF-8");
        final String sha = ZeroArchiveSafety.sha256Hex(payload);

        final SyncContracts.SyncManifest manifest = new SyncContracts.SyncManifest();
        manifest.syncId = "sync_w6_retry";
        manifest.sourceDeviceId = peer.deviceId;
        manifest.createdAtEpochMs = System.currentTimeMillis();
        SyncContracts.SyncFileEntry entry = new SyncContracts.SyncFileEntry();
        entry.category = SyncContracts.SyncCategory.CONTROLS;
        entry.relativePath = "controls/pad.json";
        entry.sizeBytes = payload.length;
        entry.sha256 = sha;
        manifest.entries.add(entry);

        final AtomicBoolean cancelFlag = new AtomicBoolean(true);
        ZeroSyncTransport flakyTransport = new ZeroSyncTransport() {
            @Override public ZeroResult<SyncContracts.SyncManifest> fetchRemoteManifest(
                    SyncContracts.SyncDevice p, SyncContracts.SyncCategory[] c) {
                return ZeroResult.ok(manifest);
            }
            @Override public ZeroResult<Void> downloadRemoteFile(
                    SyncContracts.SyncDevice p, SyncContracts.SyncFileEntry e, File destPartFile,
                    long resumeOffset, AtomicBoolean cancel, TransferProgressListener listener) {
                try {
                    if (destPartFile.getParentFile() != null) destPartFile.getParentFile().mkdirs();
                    if (cancel != null && cancel.get()) {
                        try (FileOutputStream fos = new FileOutputStream(destPartFile, true)) {
                            fos.write(payload, 0, 8);
                        }
                        return ZeroResult.fail(ZeroError.Code.IO_ERROR, "test", "Cancelled mid-transfer");
                    }
                    try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(destPartFile, "rw")) {
                        raf.seek(resumeOffset);
                        raf.write(payload, (int) resumeOffset, payload.length - (int) resumeOffset);
                    }
                    return ZeroResult.ok(null);
                } catch (Exception ex) {
                    return ZeroResult.fail(ZeroError.fromException(ZeroError.Code.IO_ERROR, "test", "IO", ex));
                }
            }
        };

        ZeroSyncMigrationEngine engine = new ZeroSyncMigrationEngine(recvRoots, pairing);
        ZeroResult<ZeroSyncMigrationEngine.StagedTransfer> cancelledRes = engine.pullFromPeer(
                peer, flakyTransport, EnumSet.of(SyncContracts.SyncCategory.CONTROLS), cancelFlag, null);
        assertTrue(cancelledRes.isFailure());
        assertEquals(SyncContracts.SyncStatus.CANCELLED, engine.listHistory().requireValue().get(0).status);

        // Retry with cancellation cleared resumes from partial file and completes cleanly
        cancelFlag.set(false);
        ZeroSyncMigrationEngine.StagedTransfer retryStaged = engine.pullFromPeer(
                peer, flakyTransport, EnumSet.of(SyncContracts.SyncCategory.CONTROLS), cancelFlag, null).requireValue();

        File destControls = tempDir.newFolder("w6_dest");
        Map<SyncContracts.SyncCategory, File> destMap = Collections.singletonMap(SyncContracts.SyncCategory.CONTROLS, destControls);
        engine.applyStagedToDestinations(retryStaged, destMap, false).requireValue();
        assertArrayEquals(payload, ZeroIo.readAllBytes(new File(destControls, "pad.json")));
    }

    private static File buildSignedThemeZex(File outFile,
                                            String extId,
                                            String version,
                                            String jsonPayload,
                                            KeyPair kp,
                                            String keyId) throws Exception {
        byte[] payloadBytes = jsonPayload.getBytes("UTF-8");
        ZeroExtensionModels.ZexManifest m = new ZeroExtensionModels.ZexManifest();
        m.extensionId = extId;
        m.name = extId;
        m.version = version;
        m.developer = "Zero Test";
        m.type = ExtensionContracts.ExtensionType.THEME_PACK;
        m.entrypoint = "theme/tokens.json";
        m.minLauncherVersionCode = 1;
        m.permissions.add(ExtensionContracts.ExtensionPermission.APPLY_THEME_TOKENS);
        m.fileSha256.put("theme/tokens.json", ZeroArchiveSafety.sha256Hex(payloadBytes));

        if (kp != null) {
            m.signerKeyId = keyId;
            m.signatureAlgorithm = "SHA256withECDSA";
            Signature sig = Signature.getInstance("SHA256withECDSA");
            sig.initSign(kp.getPrivate());
            sig.update(ZexPackageService.canonicalSigningPayload(m));
            m.signatureBase64 = ZeroBase64.encode(sig.sign());
        }
        assertTrue(ZexPackageService.buildPackage(
                m, Collections.singletonMap("theme/tokens.json", payloadBytes), outFile).isSuccess());
        return outFile;
    }
}
