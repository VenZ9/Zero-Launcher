package net.kdt.pojavlaunch.zero.sync;

import static org.junit.Assert.*;

import net.kdt.pojavlaunch.zero.core.ZeroArchiveSafety;
import net.kdt.pojavlaunch.zero.core.ZeroError;
import net.kdt.pojavlaunch.zero.core.ZeroResult;
import net.kdt.pojavlaunch.zero.core.ZeroStorageRoots;
import net.kdt.pojavlaunch.zero.core.contracts.SyncContracts;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

public class ZeroSyncConflictAndRecoveryTest {

    @Rule
    public TemporaryFolder tempDir = new TemporaryFolder();

    @Test
    public void repeatSyncSkipsUnchangedFilesAndHandlesConflictsSafely() throws Exception {
        ZeroStorageRoots senderRoots = new ZeroStorageRoots(tempDir.newFolder("p6_sender"));
        ZeroStorageRoots recvRoots = new ZeroStorageRoots(tempDir.newFolder("p6_recv"));

        ZeroSyncPairingService senderPairing = new ZeroSyncPairingService(senderRoots);
        ZeroSyncPairingService recvPairing = new ZeroSyncPairingService(recvRoots);

        File senderControls = tempDir.newFolder("s_ctrl");
        File recvControls = tempDir.newFolder("r_ctrl");
        writeText(new File(senderControls, "hud.json"), "{\"scale\":100,\"remoteOnly\":true}");
        writeText(new File(senderControls, "unchanged.json"), "{\"same\":1}");
        writeText(new File(recvControls, "unchanged.json"), "{\"same\":1}");

        List<ZeroSyncManifestBuilder.CategorySourceRoot> senderSources = Collections.singletonList(
                new ZeroSyncManifestBuilder.CategorySourceRoot(SyncContracts.SyncCategory.CONTROLS, senderControls, "controls"));
        List<ZeroSyncManifestBuilder.CategorySourceRoot> recvSources = Collections.singletonList(
                new ZeroSyncManifestBuilder.CategorySourceRoot(SyncContracts.SyncCategory.CONTROLS, recvControls, "controls"));

        try (ZeroLocalSyncServer server = new ZeroLocalSyncServer(senderPairing, senderSources)) {
            int port = server.start(InetAddress.getByName("127.0.0.1"), 0).requireValue();
            ZeroSyncPairingService.PairingOffer offer = senderPairing.createShortLivedOffer("127.0.0.1", port, 60_000L);
            server.setActivePairingOffer(offer);

            ZeroLocalSyncClient client = new ZeroLocalSyncClient(recvPairing);
            SyncContracts.SyncDevice remote = client.pairWithOffer(offer, offer.pairingCode).requireValue();

            ZeroSyncMigrationEngine engine = new ZeroSyncMigrationEngine(recvRoots, recvPairing);
            Set<SyncContracts.SyncCategory> cats = EnumSet.of(SyncContracts.SyncCategory.CONTROLS);

            // 1. First sync transfers only hud.json and skips unchanged.json!
            ZeroSyncMigrationEngine.DeltaPullPlan plan1 =
                    engine.prepareDeltaPullPlan(remote, client, recvSources, cats).requireValue();
            assertEquals(1, plan1.summary.additionCount);
            assertEquals(1, plan1.summary.unchangedCount);
            assertEquals(1, plan1.summary.entriesToDownload.size());

            ZeroSyncMigrationEngine.StagedTransfer st1 = engine.executeDeltaPull(plan1, client, null, null).requireValue();
            Map<SyncContracts.SyncCategory, File> destMap = Collections.singletonMap(SyncContracts.SyncCategory.CONTROLS, recvControls);
            SyncContracts.SyncHistoryRecord hist1 = engine.commitDeltaWithResolutions(plan1, st1, destMap, null).requireValue();
            assertEquals(1, hist1.addedCount);
            assertTrue(hist1.rollbackAvailable);

            // 2. Immediate repeat sync detects ZERO changes and downloads ZERO bytes!
            ZeroSyncMigrationEngine.DeltaPullPlan plan2 =
                    engine.prepareDeltaPullPlan(remote, client, recvSources, cats).requireValue();
            assertEquals(2, plan2.summary.unchangedCount);
            assertEquals(0, plan2.summary.entriesToDownload.size());
            assertEquals(0L, plan2.summary.estimatedTransferBytes);

            // 3. Modify BOTH sides -> triggers CONFLICT requiring user decision, never silently overwritten
            writeText(new File(senderControls, "hud.json"), "{\"scale\":120,\"fromRemote\":true}");
            writeText(new File(recvControls, "hud.json"), "{\"scale\":90,\"fromLocal\":true}");

            ZeroSyncMigrationEngine.DeltaPullPlan plan3 =
                    engine.prepareDeltaPullPlan(remote, client, recvSources, cats).requireValue();
            assertEquals(1, plan3.summary.conflicts.size());
            ZeroSyncMigrationEngine.StagedTransfer st3 = engine.executeDeltaPull(plan3, client, null, null).requireValue();

            // Calling commit without resolving conflict fails with CONFLICT and leaves local untouched
            ZeroResult<SyncContracts.SyncHistoryRecord> unresolved = engine.commitDeltaWithResolutions(plan3, st3, destMap, null);
            assertTrue(unresolved.isFailure());
            assertEquals(ZeroError.Code.CONFLICT, unresolved.getError().code);
            assertTrue(readText(new File(recvControls, "hud.json")).contains("\"scale\":90"));

            // Resolve with SAFE_MERGE -> preserves local key ("scale":90) & adds "fromRemote":true
            Map<String, SyncContracts.ConflictResolution> choices = new HashMap<>();
            choices.put("controls/hud.json", SyncContracts.ConflictResolution.SAFE_MERGE);
            SyncContracts.SyncHistoryRecord mergedHist =
                    engine.commitDeltaWithResolutions(plan3, st3, destMap, choices).requireValue();
            String mergedJson = readText(new File(recvControls, "hud.json"));
            assertTrue(mergedJson.contains("\"scale\": 90"));
            assertTrue(mergedJson.contains("\"fromRemote\": true"));

            // 4. Rollback restores pre-merge local file (no "fromRemote" key) and marks ROLLED_BACK
            assertTrue(engine.rollbackAppliedSync(mergedHist.syncId).isSuccess());
            String afterRollback = readText(new File(recvControls, "hud.json"));
            assertTrue(afterRollback.contains("\"fromLocal\":true"));
            assertFalse(afterRollback.contains("fromRemote"));

            // Repeating rollback when backup index is marked consumed or nonexistent fails honestly
            assertTrue(engine.rollbackAppliedSync("nonexistent_sync").isFailure());
        }
    }

    @Test
    public void binaryWorldConflictForbidsMergeAndDeviceManagementWorks() throws Exception {
        ZeroStorageRoots roots = new ZeroStorageRoots(tempDir.newFolder("p6_dev"));
        ZeroSyncPairingService pairing = new ZeroSyncPairingService(roots);

        ZeroSyncPairingService.PairingOffer offer = pairing.createShortLivedOffer("192.168.1.50", 9090, 60_000L);
        SyncContracts.SyncDevice dev = pairing.confirmPairing(offer, offer.pairingCode).requireValue();

        assertTrue(pairing.renameDevice(dev.deviceId, "Workstation").isSuccess());
        assertEquals("Workstation", pairing.getTrustedDevice(dev.deviceId).displayName);

        assertTrue(pairing.disconnectDevice(dev.deviceId).isSuccess());
        assertNull(pairing.getTrustedDevice(dev.deviceId).lastKnownLocalEndpoint);

        // Binary world conflict must reject SAFE_MERGE while allowing TAKE_INCOMING with backup
        File localWorld = new File(tempDir.getRoot(), "local_level.dat");
        File incomingWorld = new File(tempDir.getRoot(), "incoming_level.dat");
        File backupWorld = new File(tempDir.getRoot(), "backup_level.dat");
        writeText(localWorld, "OLD_BINARY_WORLD");
        writeText(incomingWorld, "NEW_BINARY_WORLD");

        SyncContracts.SyncConflict worldConflict = new SyncContracts.SyncConflict();
        worldConflict.conflictId = "conf_world_1";
        worldConflict.syncId = "sync_w";
        worldConflict.category = SyncContracts.SyncCategory.WORLDS;
        worldConflict.relativePath = "worlds/Main/level.dat";
        worldConflict.binary = true;

        ZeroResult<Void> mergeAttempt = ZeroSyncConflictResolver.applyConflictResolution(
                worldConflict, SyncContracts.ConflictResolution.SAFE_MERGE, localWorld, incomingWorld, backupWorld);
        assertTrue(mergeAttempt.isFailure());
        assertEquals(ZeroError.Code.CONFLICT, mergeAttempt.getError().code);

        ZeroResult<Void> replaceAttempt = ZeroSyncConflictResolver.applyConflictResolution(
                worldConflict, SyncContracts.ConflictResolution.TAKE_INCOMING, localWorld, incomingWorld, backupWorld);
        assertTrue(replaceAttempt.isSuccess());
        assertEquals("NEW_BINARY_WORLD", readText(localWorld));
        assertEquals("OLD_BINARY_WORLD", readText(backupWorld));

        // Interrupted transfer retry skips already verified staged file without re-downloading
        File stageRoot = new File(roots.syncStagingDir(), "sync_retry_1/controls");
        assertTrue(stageRoot.mkdirs());
        File preVerified = new File(stageRoot, "already.json");
        writeText(preVerified, "{\"cached\":true}");
        String sha = ZeroArchiveSafety.sha256File(preVerified);

        SyncContracts.SyncManifest inc = new SyncContracts.SyncManifest();
        inc.syncId = "sync_retry_1";
        inc.sourceDeviceId = dev.deviceId;
        inc.createdAtEpochMs = System.currentTimeMillis();
        SyncContracts.SyncFileEntry e1 = new SyncContracts.SyncFileEntry();
        e1.category = SyncContracts.SyncCategory.CONTROLS;
        e1.relativePath = "controls/already.json";
        e1.sizeBytes = preVerified.length();
        e1.sha256 = sha;
        inc.entries.add(e1);

        ZeroSyncMigrationEngine eng = new ZeroSyncMigrationEngine(roots, pairing);
        ZeroSyncDiffEngine.PreSyncSummary sum = eng.getDiffEngine().computePullPlan(
                "sync_retry_1", dev.deviceId, new SyncContracts.SyncManifest(), inc);
        ZeroSyncMigrationEngine.DeltaPullPlan plan = new ZeroSyncMigrationEngine.DeltaPullPlan(
                "sync_retry_1", dev, new SyncContracts.SyncManifest(), inc, sum);

        AtomicInteger downloadCalls = new AtomicInteger();
        ZeroSyncTransport mockRetryTransport = new ZeroSyncTransport() {
            @Override public ZeroResult<SyncContracts.SyncManifest> fetchRemoteManifest(SyncContracts.SyncDevice d, SyncContracts.SyncCategory[] c) {
                return ZeroResult.ok(inc);
            }
            @Override public ZeroResult<Void> downloadRemoteFile(SyncContracts.SyncDevice d, SyncContracts.SyncFileEntry e, File f, long o, java.util.concurrent.atomic.AtomicBoolean c, TransferProgressListener p) {
                downloadCalls.incrementAndGet();
                return ZeroResult.ok(null);
            }
        };
        eng.executeDeltaPull(plan, mockRetryTransport, null, null).requireValue();
        assertEquals(0, downloadCalls.get()); // Pre-verified file reused without redundant transfer!
    }

    private static void writeText(File f, String txt) throws Exception {
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(txt.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static String readText(File f) throws Exception {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }
}
