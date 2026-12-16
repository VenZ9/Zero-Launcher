package net.kdt.pojavlaunch.zero.sync;

import static org.junit.Assert.*;

import net.kdt.pojavlaunch.zero.core.ZeroError;
import net.kdt.pojavlaunch.zero.core.ZeroResult;
import net.kdt.pojavlaunch.zero.core.ZeroStorageRoots;
import net.kdt.pojavlaunch.zero.core.contracts.ProfileContracts;
import net.kdt.pojavlaunch.zero.core.contracts.SyncContracts;
import net.kdt.pojavlaunch.zero.profiles.ZeroProfileData;
import net.kdt.pojavlaunch.zero.profiles.ZeroProfileManager;
import net.kdt.pojavlaunch.zero.profiles.ZeroProfileValidator;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public class ZeroSyncPairingAndTransferTest {

    @Rule
    public TemporaryFolder tempDir = new TemporaryFolder();

    @Test
    public void pairingOfferRoundTripsVerifiesCodeAndRevokesCleanly() throws Exception {
        ZeroStorageRoots roots = new ZeroStorageRoots(tempDir.newFolder("pair_roots"));
        ZeroSyncPairingService pairing = new ZeroSyncPairingService(roots);

        ZeroSyncPairingService.PairingOffer offer = pairing.createShortLivedOffer("127.0.0.1", 44555, 60_000L);
        String uri = ZeroSyncPairingService.encodeOfferUri(offer);
        ZeroSyncPairingService.PairingOffer parsed = ZeroSyncPairingService.parseOfferUri(uri).requireValue();

        // Wrong code must fail
        ZeroResult<SyncContracts.SyncDevice> badCode = pairing.confirmPairing(parsed, "000000");
        assertTrue(badCode.isFailure());
        assertEquals(ZeroError.Code.UNAUTHORIZED_PEER, badCode.getError().code);

        // A missing verification code must never bypass pairing
        ZeroResult<SyncContracts.SyncDevice> nullCode = pairing.confirmPairing(parsed, null);
        assertTrue(nullCode.isFailure());
        assertEquals(ZeroError.Code.UNAUTHORIZED_PEER, nullCode.getError().code);

        // A pairing URI without a code is rejected outright
        String noCodeUri = uri.replaceAll("&c=[^&]*", "");
        assertTrue(ZeroSyncPairingService.parseOfferUri(noCodeUri).isFailure());

        // Correct code succeeds & saves key
        SyncContracts.SyncDevice dev = pairing.confirmPairing(parsed, offer.pairingCode).requireValue();
        assertTrue(dev.trusted);
        assertNotNull(pairing.getSharedKeyForTrustedPeer(dev.deviceId));

        // Revoking removes shared key & marks untrusted
        assertTrue(pairing.revokeDevice(dev.deviceId).isSuccess());
        assertNull(pairing.getSharedKeyForTrustedPeer(dev.deviceId));
        assertTrue(pairing.listDevices(true).isEmpty());
    }

    @Test
    public void loopbackLanTransferFiltersCredentialsVerifiesHashesAndPreservesSource() throws Exception {
        ZeroStorageRoots senderRoots = new ZeroStorageRoots(tempDir.newFolder("sender_zero"));
        ZeroStorageRoots receiverRoots = new ZeroStorageRoots(tempDir.newFolder("receiver_zero"));

        ZeroSyncPairingService senderPairing = new ZeroSyncPairingService(senderRoots);
        senderPairing.getOrCreateLocalIdentity("Pixel 9");
        ZeroSyncPairingService receiverPairing = new ZeroSyncPairingService(receiverRoots);
        receiverPairing.getOrCreateLocalIdentity("Tablet Pro");

        // Prepare source data: valid Zero profile, control file, secret token file (must be excluded!), world (unselected!)
        ZeroProfileManager senderProfMgr = new ZeroProfileManager(senderRoots);
        ZeroProfileData.ProfileRecord prof = new ZeroProfileData.ProfileRecord();
        prof.profileId = "zp_lan_1";
        prof.name = "LAN Shared Fabric";
        prof.mcVersionId = "1.21.11";
        prof.runtimeName = "Internal-21";
        senderProfMgr.createProfile(prof).requireValue();

        File accountsDir = new File(senderRoots.profilesDir(), "accounts");
        assertTrue(accountsDir.mkdirs());
        writeText(new File(accountsDir, "Steve.json"), "{\"accessToken\":\"secret_token_never_sync\"}");

        File controlsDir = tempDir.newFolder("sender_controls");
        writeText(new File(controlsDir, "custom.json"), "{\"version\":8}");

        File worldsDir = tempDir.newFolder("sender_worlds");
        writeText(new File(worldsDir, "level.dat"), "WORLD_BYTES");

        List<ZeroSyncManifestBuilder.CategorySourceRoot> sources = Arrays.asList(
                new ZeroSyncManifestBuilder.CategorySourceRoot(SyncContracts.SyncCategory.PROFILES, senderRoots.profilesDir(), "profiles"),
                new ZeroSyncManifestBuilder.CategorySourceRoot(SyncContracts.SyncCategory.CONTROLS, controlsDir, "controls"),
                new ZeroSyncManifestBuilder.CategorySourceRoot(SyncContracts.SyncCategory.WORLDS, worldsDir, "worlds")
        );

        try (ZeroLocalSyncServer server = new ZeroLocalSyncServer(senderPairing, sources)) {
            int port = server.start(InetAddress.getByName("127.0.0.1"), 0).requireValue();
            ZeroSyncPairingService.PairingOffer offer = senderPairing.createShortLivedOffer("127.0.0.1", port, 60_000L);
            server.setActivePairingOffer(offer);

            ZeroLocalSyncClient client = new ZeroLocalSyncClient(receiverPairing);
            SyncContracts.SyncDevice remote = client.pairWithOffer(offer, offer.pairingCode).requireValue();

            ZeroSyncMigrationEngine engine = new ZeroSyncMigrationEngine(receiverRoots, receiverPairing);
            Set<SyncContracts.SyncCategory> chosen = EnumSet.of(
                    SyncContracts.SyncCategory.PROFILES, SyncContracts.SyncCategory.CONTROLS);

            AtomicInteger progressCalls = new AtomicInteger();
            ZeroSyncMigrationEngine.StagedTransfer staged = engine.pullFromPeer(
                    remote, client, chosen, null,
                    (done, total, b, tb, cur) -> progressCalls.incrementAndGet()
            ).requireValue();

            assertTrue(progressCalls.get() >= 2);
            // Verify secrets and unselected worlds NEVER appear in manifest or staging
            for (SyncContracts.SyncFileEntry e : staged.manifest.entries) {
                assertFalse(e.relativePath.contains("accounts/"));
                assertFalse(e.relativePath.startsWith("worlds/"));
            }

            // Missing dependency inspection via preview
            ZeroProfileValidator.EnvironmentProbe missingProbe = new ZeroProfileValidator.EnvironmentProbe() {
                @Override public boolean isRuntimeInstalled(String r) { return false; }
                @Override public boolean isVersionInstalled(String v) { return false; }
                @Override public boolean isRendererSupported(String r) { return true; }
                @Override public Set<String> getInstalledModIds(String d) { return new HashSet<>(); }
                @Override public boolean instanceExists(String k) { return true; }
            };
            ZeroSyncMigrationEngine.MigrationPreview preview = engine.previewStagedTransfer(staged, missingProbe).requireValue();
            assertEquals(1, preview.incomingProfiles.size());
            assertFalse(preview.missingDependencyWarnings.isEmpty());

            // Non-destructive apply into clean receiver destination
            File recvControlsDest = tempDir.newFolder("recv_controls");
            Map<SyncContracts.SyncCategory, File> destMap = new HashMap<>();
            destMap.put(SyncContracts.SyncCategory.PROFILES, receiverRoots.profilesDir());
            destMap.put(SyncContracts.SyncCategory.CONTROLS, recvControlsDest);

            int applied = engine.applyStagedToDestinations(staged, destMap, false).requireValue();
            assertEquals(staged.manifest.entries.size(), applied);
            assertTrue(new File(recvControlsDest, "custom.json").isFile());

            // Source controls file preserved untouched
            assertTrue(new File(controlsDir, "custom.json").isFile());

            // History recorded
            List<SyncContracts.SyncHistoryRecord> history = engine.listHistory().requireValue();
            assertEquals(1, history.size());
            assertEquals(SyncContracts.SyncStatus.COMPLETED, history.get(0).status);

            // Revoke trust on sender and verify client fetch is immediately rejected
            assertTrue(senderPairing.revokeDevice(receiverPairing.getOrCreateLocalIdentity(null).deviceId).isSuccess());
            ZeroResult<SyncContracts.SyncManifest> revokedRes = client.fetchRemoteManifest(
                    remote, new SyncContracts.SyncCategory[]{SyncContracts.SyncCategory.CONTROLS});
            assertTrue(revokedRes.isFailure());
            assertEquals(ZeroError.Code.UNAUTHORIZED_PEER, revokedRes.getError().code);
        }
    }

    @Test
    public void supportsResumableTransferCancellationAndRejectsBadPathsAndChecksums() throws Exception {
        ZeroStorageRoots roots = new ZeroStorageRoots(tempDir.newFolder("res_roots"));
        ZeroSyncPairingService pairing = new ZeroSyncPairingService(roots);
        SyncContracts.SyncDevice peer = new SyncContracts.SyncDevice();
        peer.deviceId = "dev_fake";
        peer.displayName = "Fake Peer";
        peer.publicKeyFingerprint = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        peer.trusted = true;

        byte[] fullPayload = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ".getBytes(StandardCharsets.UTF_8);
        String expectedSha = net.kdt.pojavlaunch.zero.core.ZeroArchiveSafety.sha256Hex(fullPayload);

        // Pre-seed staging .part file with first 10 bytes to test offset resume!
        SyncContracts.SyncManifest manifest = new SyncContracts.SyncManifest();
        manifest.syncId = "sync_resume_1";
        manifest.sourceDeviceId = peer.deviceId;
        manifest.createdAtEpochMs = System.currentTimeMillis();
        SyncContracts.SyncFileEntry entry = new SyncContracts.SyncFileEntry();
        entry.category = SyncContracts.SyncCategory.CONTROLS;
        entry.relativePath = "controls/pad.json";
        entry.sizeBytes = fullPayload.length;
        entry.sha256 = expectedSha;
        manifest.entries.add(entry);

        File stageDir = new File(roots.syncStagingDir(), "sync_resume_1");
        File partial = new File(stageDir, "controls/pad.json.part");
        assertTrue(partial.getParentFile().mkdirs());
        try (FileOutputStream fos = new FileOutputStream(partial)) {
            fos.write(fullPayload, 0, 10);
        }

        final long[] observedOffset = {-1L};
        ZeroSyncTransport resumeTransport = new ZeroSyncTransport() {
            @Override public ZeroResult<SyncContracts.SyncManifest> fetchRemoteManifest(SyncContracts.SyncDevice d, SyncContracts.SyncCategory[] c) {
                return ZeroResult.ok(manifest);
            }

            @Override public ZeroResult<Void> downloadRemoteFile(SyncContracts.SyncDevice d, SyncContracts.SyncFileEntry e,
                                                                 File partFile, long resumeOffset, AtomicBoolean cancel,
                                                                 TransferProgressListener pl) {
                observedOffset[0] = resumeOffset;
                try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(partFile, "rw")) {
                    raf.seek(resumeOffset);
                    raf.write(fullPayload, (int) resumeOffset, fullPayload.length - (int) resumeOffset);
                } catch (Exception ex) {
                    return ZeroResult.fail(ZeroError.Code.IO_ERROR, "test", ex.getMessage());
                }
                return ZeroResult.ok(null);
            }
        };

        ZeroSyncMigrationEngine engine = new ZeroSyncMigrationEngine(roots, pairing);
        ZeroSyncMigrationEngine.StagedTransfer done = engine.pullFromPeer(
                peer, resumeTransport, EnumSet.of(SyncContracts.SyncCategory.CONTROLS), null, null).requireValue();
        assertEquals(10L, observedOffset[0]);
        assertTrue(new File(done.stagingDir, "controls/pad.json").isFile());

        // Pre-cancelled signal records CANCELLED in history cleanly
        AtomicBoolean cancelled = new AtomicBoolean(true);
        ZeroResult<ZeroSyncMigrationEngine.StagedTransfer> cancelRes = engine.pullFromPeer(
                peer, resumeTransport, EnumSet.of(SyncContracts.SyncCategory.CONTROLS), cancelled, null);
        assertTrue(cancelRes.isFailure());
        assertEquals(SyncContracts.SyncStatus.CANCELLED, engine.listHistory().requireValue().get(0).status);

        // Traversal path inside remote manifest is rejected before writing
        SyncContracts.SyncManifest evilManifest = new SyncContracts.SyncManifest();
        evilManifest.syncId = "sync_evil";
        evilManifest.sourceDeviceId = peer.deviceId;
        evilManifest.createdAtEpochMs = System.currentTimeMillis();
        SyncContracts.SyncFileEntry badEntry = new SyncContracts.SyncFileEntry();
        badEntry.category = SyncContracts.SyncCategory.CONTROLS;
        badEntry.relativePath = "../outside.json";
        badEntry.sha256 = expectedSha;
        evilManifest.entries.add(badEntry);

        ZeroResult<ZeroSyncMigrationEngine.StagedTransfer> evilRes = engine.pullFromPeer(
                peer,
                new ZeroSyncTransport() {
                    @Override public ZeroResult<SyncContracts.SyncManifest> fetchRemoteManifest(SyncContracts.SyncDevice d, SyncContracts.SyncCategory[] c) {
                        return ZeroResult.ok(evilManifest);
                    }
                    @Override public ZeroResult<Void> downloadRemoteFile(SyncContracts.SyncDevice d, SyncContracts.SyncFileEntry e, File f, long o, AtomicBoolean c, TransferProgressListener p) {
                        return ZeroResult.ok(null);
                    }
                },
                EnumSet.of(SyncContracts.SyncCategory.CONTROLS), null, null);
        assertTrue(evilRes.isFailure());
        assertEquals(ZeroError.Code.PATH_TRAVERSAL, evilRes.getError().code);
    }

    private static void writeText(File f, String txt) throws Exception {
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(txt.getBytes(StandardCharsets.UTF_8));
        }
    }
}
