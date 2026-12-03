package net.kdt.pojavlaunch.zero.profiles;

import static org.junit.Assert.*;

import net.kdt.pojavlaunch.zero.core.ZeroError;
import net.kdt.pojavlaunch.zero.core.ZeroResult;
import net.kdt.pojavlaunch.zero.core.ZeroStorageRoots;
import net.kdt.pojavlaunch.zero.core.contracts.ProfileContracts;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class ZeroProfilesCoreTest {

    @Rule
    public TemporaryFolder tempDir = new TemporaryFolder();

    @Test
    public void crudCloneCompareOverviewAndDeleteWorkProperly() throws Exception {
        ZeroStorageRoots roots = new ZeroStorageRoots(tempDir.newFolder("zero_root"));
        ZeroProfileManager mgr = new ZeroProfileManager(roots);

        ZeroProfileData.ProfileRecord p = new ZeroProfileData.ProfileRecord();
        p.name = "Sodium Optimization";
        p.description = "High FPS Fabric setup";
        p.bundleType = ProfileContracts.BundleType.CONFIGURATION_ONLY;
        p.mcVersionId = "1.21.11";
        p.modLoader = "fabric";
        p.modLoaderVersion = "0.16.10";
        p.runtimeName = "Internal-21";
        p.rendererId = "opengles_mobileglues";
        p.memoryMb = 3072;
        p.jvmArgs = "-XX:+UseG1GC";
        p.controlFileName = "controls/default.json";
        p.graphicsSettings.put("renderDistance", "12");
        p.keyBindings.put("key_key.jump", "key.keyboard.space");
        p.modReferences.add(new ZeroProfileData.ModRef("sodium", "0.6.0", "sodium.jar", true));
        p.linkedInstanceKey = "inst-uuid-1";
        p.storageEstimateBytes = 42_000_000L;

        ZeroProfileData.ProfileRecord created = mgr.createProfile(p).requireValue();
        assertNotNull(created.profileId);

        // Edit profile
        created.memoryMb = 4096;
        created.modReferences.add(new ZeroProfileData.ModRef("lithium", "0.14.0", "lithium.jar", false));
        ZeroProfileData.ProfileRecord updated = mgr.updateProfile(created).requireValue();
        assertEquals(4096, updated.memoryMb);

        // Independent clone breaks instance linkage cleanly
        ZeroProfileData.ProfileRecord cloned = mgr.duplicateOrClone(updated.profileId, "Cloned Pack", true).requireValue();
        assertNull(cloned.linkedInstanceKey);
        assertNotEquals(updated.profileId, cloned.profileId);
        cloned.rendererId = "vulkan_zink";
        mgr.updateProfile(cloned).requireValue();
        assertEquals("opengles_mobileglues", mgr.getProfile(updated.profileId).requireValue().rendererId);

        // Overview metadata check
        List<ZeroProfileData.ProfileOverview> overviews = mgr.listOverviews().requireValue();
        assertEquals(2, overviews.size());
        assertEquals(2, mgr.getProfile(updated.profileId).requireValue().modReferences.size());

        // Compare two profiles
        ZeroProfileData.ProfileComparison cmp = mgr.compareProfiles(updated.profileId, cloned.profileId).requireValue();
        assertTrue(cmp.hasDifferences());
        assertEquals("rendererId", cmp.fieldDiffs.get(0).field);

        // Delete cloned profile
        assertTrue(mgr.deleteProfile(cloned.profileId).isSuccess());
        assertEquals(ZeroError.Code.NOT_FOUND, mgr.getProfile(cloned.profileId).getError().code);
    }

    @Test
    public void migratesLegacyV0ProfileJsonCleanly() throws Exception {
        ZeroStorageRoots roots = new ZeroStorageRoots(tempDir.newFolder("zero_root_mig"));
        ZeroProfileManager mgr = new ZeroProfileManager(roots);

        File recordsDir = mgr.recordsDir();
        assertTrue(recordsDir.mkdirs());
        File legacy = new File(recordsDir, "legacy_p0.json");
        String legacyPayload = "{\"profileKey\":\"legacy_p0\",\"name\":\"Legacy Pack\",\"lastVersionId\":\"1.20.4\"}";
        try (FileOutputStream out = new FileOutputStream(legacy)) {
            out.write(legacyPayload.getBytes(StandardCharsets.UTF_8));
        }

        ZeroResult<ZeroProfileData.ProfileRecord> loaded = mgr.getProfile("legacy_p0");
        assertTrue(loaded.isSuccess());
        assertEquals("1.20.4", loaded.requireValue().mcVersionId);
        assertEquals(ProfileContracts.BundleType.CONFIGURATION_ONLY, loaded.requireValue().bundleType);
    }

    @Test
    public void validatorReportsMissingRuntimeModsRendererAndConflicts() {
        ZeroProfileData.ProfileRecord p = new ZeroProfileData.ProfileRecord();
        p.profileId = "zp_val_test";
        p.name = "Conflict Pack";
        p.mcVersionId = "forge-1.20.1-47.2.0";
        p.modLoader = "fabric"; // Incompatible with forge version ID
        p.runtimeName = "Java-21-Missing";
        p.rendererId = "vulkan_zink";
        p.modReferences.add(new ZeroProfileData.ModRef("sodium", "0.5.8", "sodium.jar", true));

        ZeroProfileValidator.EnvironmentProbe probe = new ZeroProfileValidator.EnvironmentProbe() {
            @Override public boolean isRuntimeInstalled(String runtimeName) { return false; }
            @Override public boolean isVersionInstalled(String mcVersionId) { return false; }
            @Override public boolean isRendererSupported(String rendererId) { return false; }
            @Override public Set<String> getInstalledModIds(String instanceGameDir) { return new HashSet<>(); }
            @Override public boolean instanceExists(String instanceKey) { return true; }
        };

        ZeroProfileValidator.ValidationReport report = ZeroProfileValidator.validate(p, probe, "/tmp/inst", true);
        assertFalse(report.canApply());
        String summary = report.formatSummary();
        assertTrue(summary.contains("RUNTIME"));
        assertTrue(summary.contains("RENDERER"));
        assertTrue(summary.contains("DEPENDENCY"));
        assertTrue(summary.contains("ENVIRONMENT"));
    }
}
