package net.kdt.pojavlaunch.zero.core;

import static org.junit.Assert.*;

import net.kdt.pojavlaunch.zero.core.contracts.DiagnosticsContracts;
import net.kdt.pojavlaunch.zero.core.contracts.ExtensionContracts;
import net.kdt.pojavlaunch.zero.core.contracts.ProfileContracts;
import net.kdt.pojavlaunch.zero.core.contracts.SyncContracts;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

public class ZeroSerializationAndMigrationTest {

    private static final String VALID_SHA =
            "abcdef0123456789abcdef0123456789abcdef0123456789abcdef01234567";

    @Rule
    public TemporaryFolder tempDir = new TemporaryFolder();

    @Test
    public void roundTripsVersionedContractsAcrossAllFourSystems() throws Exception {
        ZeroJsonStore store = new ZeroJsonStore();

        ProfileContracts.ProfileSnapshot snap = ProfileContracts.emptyTemplate("p1", "Fabric 1.21");
        snap.mcVersionId = "1.21.11";
        snap.modLoader = "fabric";
        snap.memoryMb = 4096;
        snap.contentSha256 = VALID_SHA;
        File pFile = new File(tempDir.getRoot(), "profile.json");
        assertTrue(store.writeVersioned(pFile, ProfileContracts.CONTRACT_SNAPSHOT, ProfileContracts.SCHEMA_VERSION, snap).isSuccess());
        ProfileContracts.ProfileSnapshot readSnap = store.readVersioned(
                pFile, ProfileContracts.CONTRACT_SNAPSHOT, ProfileContracts.SCHEMA_VERSION,
                ProfileContracts.ProfileSnapshot.class, null).requireValue();
        assertEquals("Fabric 1.21", readSnap.name);
        assertEquals("fabric", readSnap.modLoader);

        SyncContracts.SyncDevice device = new SyncContracts.SyncDevice();
        device.deviceId = "dev_tablet";
        device.displayName = "Galaxy Tab";
        device.publicKeyFingerprint = VALID_SHA;
        device.trusted = true;
        File dFile = new File(tempDir.getRoot(), "device.json");
        assertTrue(store.writeVersioned(dFile, SyncContracts.CONTRACT_DEVICE, SyncContracts.SCHEMA_VERSION, device).isSuccess());
        SyncContracts.SyncDevice readDevice = store.readVersioned(
                dFile, SyncContracts.CONTRACT_DEVICE, SyncContracts.SCHEMA_VERSION,
                SyncContracts.SyncDevice.class, null).requireValue();
        assertTrue(readDevice.trusted);
        assertEquals("Galaxy Tab", readDevice.displayName);

        DiagnosticsContracts.LaunchSession sess = new DiagnosticsContracts.LaunchSession();
        sess.sessionId = ZeroId.newSessionId();
        sess.profileKey = "p1";
        sess.startedAtEpochMs = 1700000000000L;
        sess.outcome = DiagnosticsContracts.SessionOutcome.CLEAN_EXIT;
        File sFile = new File(tempDir.getRoot(), "session.json");
        assertTrue(store.writeVersioned(sFile, DiagnosticsContracts.CONTRACT_SESSION, DiagnosticsContracts.SCHEMA_VERSION, sess).isSuccess());
        DiagnosticsContracts.LaunchSession readSess = store.readVersioned(
                sFile, DiagnosticsContracts.CONTRACT_SESSION, DiagnosticsContracts.SCHEMA_VERSION,
                DiagnosticsContracts.LaunchSession.class, null).requireValue();
        assertEquals(sess.sessionId, readSess.sessionId);

        ExtensionContracts.ExtensionManifest ext = new ExtensionContracts.ExtensionManifest();
        ext.extensionId = "zero.controls.compact";
        ext.name = "Compact HUD";
        ext.version = "1.0.0";
        ext.author = "Zero";
        ext.type = ExtensionContracts.ExtensionType.CONTROL_LAYOUT;
        File eFile = new File(tempDir.getRoot(), "ext.json");
        assertTrue(store.writeVersioned(eFile, ExtensionContracts.CONTRACT_MANIFEST, ExtensionContracts.SCHEMA_VERSION, ext).isSuccess());
        ExtensionContracts.ExtensionManifest readExt = store.readVersioned(
                eFile, ExtensionContracts.CONTRACT_MANIFEST, ExtensionContracts.SCHEMA_VERSION,
                ExtensionContracts.ExtensionManifest.class, null).requireValue();
        assertEquals(ExtensionContracts.ExtensionType.CONTROL_LAYOUT, readExt.type);
    }

    @Test
    public void migratesLegacyUnwrappedV0PayloadToV1() throws Exception {
        File legacyFile = new File(tempDir.getRoot(), "legacy_profile.json");
        String legacyJson = "{\"profileKey\":\"legacy_1\",\"name\":\"Old Profile\",\"mcVersionId\":\"1.20.4\"}";
        writeUtf8(legacyFile, legacyJson);

        ZeroJsonMigrator migrator = new ZeroJsonMigrator()
                .registerStep(0, payload -> {
                    payload.addProperty("bundleType", "CONFIGURATION_ONLY");
                    payload.addProperty("updatedAtEpochMs", 1700000000000L);
                    return payload;
                });

        ZeroJsonStore store = new ZeroJsonStore();
        ZeroResult<ProfileContracts.ProfileSnapshot> res = store.readVersioned(
                legacyFile,
                ProfileContracts.CONTRACT_SNAPSHOT,
                ProfileContracts.SCHEMA_VERSION,
                ProfileContracts.ProfileSnapshot.class,
                migrator
        );
        assertTrue(res.isSuccess());
        ProfileContracts.ProfileSnapshot migrated = res.requireValue();
        assertEquals(1, migrated.schemaVersion);
        assertEquals(ProfileContracts.BundleType.CONFIGURATION_ONLY, migrated.bundleType);
        assertEquals("1.20.4", migrated.mcVersionId);
    }

    @Test
    public void rejectsUnsupportedFutureVersionAndRecoversFromBackupOnCorruption() throws Exception {
        ZeroJsonStore store = new ZeroJsonStore();
        File target = new File(tempDir.getRoot(), "state.json");

        ProfileContracts.ProfileSnapshot v1First = ProfileContracts.emptyTemplate("p_safe", "First");
        v1First.mcVersionId = "1.21.11";
        assertTrue(store.writeVersioned(target, ProfileContracts.CONTRACT_SNAPSHOT, 1, v1First).isSuccess());

        ProfileContracts.ProfileSnapshot v1Second = ProfileContracts.emptyTemplate("p_safe", "Second");
        v1Second.mcVersionId = "1.21.11";
        assertTrue(store.writeVersioned(target, ProfileContracts.CONTRACT_SNAPSHOT, 1, v1Second).isSuccess());

        // Corrupt primary file; store should recover the valid .bak ("First") automatically.
        writeUtf8(target, "{not valid json!!!");
        ZeroResult<ProfileContracts.ProfileSnapshot> recovered = store.readVersioned(
                target, ProfileContracts.CONTRACT_SNAPSHOT, 1, ProfileContracts.ProfileSnapshot.class, null);
        assertTrue(recovered.isSuccess());
        assertEquals("First", recovered.requireValue().name);

        // Future schema version must return UNSUPPORTED_SCHEMA_VERSION instead of falling back silently.
        File futureFile = new File(tempDir.getRoot(), "future.json");
        writeUtf8(futureFile, "{\"contractType\":\"zero.profile.snapshot\",\"schemaVersion\":99,\"payload\":{}}");
        ZeroResult<ProfileContracts.ProfileSnapshot> futureRes = store.readVersioned(
                futureFile, ProfileContracts.CONTRACT_SNAPSHOT, 1, ProfileContracts.ProfileSnapshot.class, null);
        assertTrue(futureRes.isFailure());
        assertEquals(ZeroError.Code.UNSUPPORTED_SCHEMA_VERSION, futureRes.getError().code);
    }

    private static void writeUtf8(File f, String content) throws Exception {
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        }
    }
}
