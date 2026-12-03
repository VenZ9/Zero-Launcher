package net.kdt.pojavlaunch.zero.profiles;

import static org.junit.Assert.*;

import net.kdt.pojavlaunch.zero.core.ZeroError;
import net.kdt.pojavlaunch.zero.core.ZeroJsonStore;
import net.kdt.pojavlaunch.zero.core.ZeroResult;
import net.kdt.pojavlaunch.zero.core.ZeroStorageRoots;
import net.kdt.pojavlaunch.zero.core.contracts.ProfileContracts;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class ZeroProfileRevisionMergeRollbackTest {

    @Rule
    public TemporaryFolder tempDir = new TemporaryFolder();

    @Test
    public void revisionsCaptureDiffPreviewAndRollbackOnFailure() throws Exception {
        ZeroStorageRoots roots = new ZeroStorageRoots(tempDir.newFolder("zero_rev"));
        ZeroProfileManager mgr = new ZeroProfileManager(roots);
        ZeroProfileRevisionService revSvc = new ZeroProfileRevisionService(mgr);

        ZeroProfileData.ProfileRecord p = new ZeroProfileData.ProfileRecord();
        p.profileId = "zp_rev_test";
        p.name = "Modded Survival";
        p.mcVersionId = "1.21.11";
        p.modLoader = "fabric";
        p.rendererId = "opengles_mobileglues";
        p.resourcePackRefs.add("Faithful.zip");
        p.graphicsSettings.put("renderDistance", "10");
        p = mgr.createProfile(p).requireValue();

        ProfileContracts.ProfileRevision r1 = revSvc.createSnapshot(p.profileId, "Baseline config", null).requireValue();
        assertEquals(ProfileContracts.SCHEMA_VERSION, r1.schemaVersion);
        assertTrue(r1.createdAtEpochMs > 0);

        p.rendererId = "vulkan_zink";
        p.shaderPackRefs.add("Complementary.zip");
        p.graphicsSettings.put("renderDistance", "16");
        p = mgr.updateProfile(p).requireValue();

        ProfileContracts.ProfileRevision r2 = revSvc.createSnapshot(p.profileId, "Switched to Zink", r1.revisionId).requireValue();
        List<ProfileContracts.ProfileRevision> history = revSvc.getHistory(p.profileId).requireValue();
        assertEquals(2, history.size());

        // Diff between r1 and r2
        ZeroProfileData.ProfileComparison revDiff = revSvc.diffRevisions(p.profileId, r1.revisionId, r2.revisionId).requireValue();
        assertTrue(revDiff.hasDifferences());
        assertTrue(revDiff.environmentCompatible);
        assertEquals(1, revDiff.onlyInRightShaderPacks.size());

        // Preview restore to r1 before confirming
        ZeroProfileRevisionService.RestorePreview preview = revSvc.previewRestore(p.profileId, r1.revisionId).requireValue();
        assertTrue(preview.diffFromCurrent.hasDifferences());
        assertFalse(preview.diffFromCurrent.onlyInLeftShaderPacks.isEmpty());

        // Simulated post-restore hook failure must roll back active profile to r2 state ("vulkan_zink")
        ZeroResult<ZeroProfileRevisionService.RestoreOutcome> failedRestore = revSvc.restoreRevisionWithBackup(
                p.profileId,
                r1.revisionId,
                restored -> ZeroResult.fail(ZeroError.Code.IO_ERROR, "test", "Simulated hook failure")
        );
        assertTrue(failedRestore.isFailure());
        assertEquals("vulkan_zink", mgr.getProfile(p.profileId).requireValue().rendererId);

        // Successful restore rolls back cleanly to r1 and leaves an auto-backup revision
        ZeroProfileRevisionService.RestoreOutcome okOutcome =
                revSvc.restoreRevisionWithBackup(p.profileId, r1.revisionId, null).requireValue();
        assertEquals("opengles_mobileglues", okOutcome.restoredProfile.rendererId);
        assertTrue(okOutcome.safetyBackupRevision.summary.contains("Auto-backup"));
    }

    @Test
    public void selectiveMergeDetectsConflictsResolvesExplicitlyAndBlocksBinaryWorlds() {
        ZeroProfileData.ProfileRecord src = new ZeroProfileData.ProfileRecord();
        src.profileId = "zp_src";
        src.name = "Source";
        src.mcVersionId = "1.21.11";
        src.modLoader = "fabric";
        src.rendererId = "vulkan_zink"; // conflicts with target
        src.graphicsSettings.put("gamma", "5.0"); // non-conflicting addition in target
        src.graphicsSettings.put("renderDistance", "16"); // conflicts with target
        src.resourcePackRefs.add("CleanUI.zip");

        ZeroProfileData.ProfileRecord dst = new ZeroProfileData.ProfileRecord();
        dst.profileId = "zp_dst";
        dst.name = "Target";
        dst.mcVersionId = "1.21.11";
        dst.modLoader = "forge"; // different loader for compatibility check test
        dst.rendererId = "opengles_mobileglues";
        dst.graphicsSettings.put("renderDistance", "8");

        // Compatibility check must report false when loaders mismatch
        ZeroProfileData.ProfileComparison cmp = ZeroProfileManager.compareRecords(src, dst);
        assertFalse(cmp.environmentCompatible);

        Set<ZeroProfileMergeService.MergeSection> sections = EnumSet.of(
                ZeroProfileMergeService.MergeSection.RUNTIME_AND_RENDERER,
                ZeroProfileMergeService.MergeSection.GRAPHICS_OPTIONS,
                ZeroProfileMergeService.MergeSection.RESOURCE_AND_SHADERS
        );
        ZeroProfileMergeService.MergePreview preview = ZeroProfileMergeService.analyze(src, dst, sections);
        assertEquals(2, preview.conflicts.size());
        assertTrue(preview.requiresUserChoice());

        // Attempting to commit without conflict choices must fail
        assertTrue(ZeroProfileMergeService.applySelectiveMerge(src, dst, sections, null).isFailure());

        // Resolving conflicts explicitly succeeds
        Map<String, ZeroProfileMergeService.ConflictChoice> choices = new HashMap<>();
        choices.put("rendererId", ZeroProfileMergeService.ConflictChoice.KEEP_TARGET);
        choices.put("graphics.renderDistance", ZeroProfileMergeService.ConflictChoice.TAKE_SOURCE);

        ZeroProfileData.ProfileRecord merged = ZeroProfileMergeService.applySelectiveMerge(
                src, dst, sections, choices).requireValue();
        assertEquals("opengles_mobileglues", merged.rendererId);
        assertEquals("16", merged.graphicsSettings.get("renderDistance"));
        assertEquals("5.0", merged.graphicsSettings.get("gamma"));
        assertTrue(merged.resourcePackRefs.contains("CleanUI.zip"));

        // Binary worlds / arbitrary binaries must never be text-merged
        assertTrue(ZeroProfileMergeService.ensureTextMergeablePath("saves/Survival/level.dat").isFailure());
        assertTrue(ZeroProfileMergeService.ensureTextMergeablePath("config/sodium.json").isSuccess());
    }

    @Test
    public void unknownFieldsAndApplyRollbackWorkCleanly() throws Exception {
        ZeroStorageRoots roots = new ZeroStorageRoots(tempDir.newFolder("zero_unk"));
        ZeroProfileManager mgr = new ZeroProfileManager(roots);

        File rawFile = new File(mgr.recordsDir(), "future_profile.json");
        assertTrue(rawFile.getParentFile().mkdirs());
        String futurePayload = "{\"profileId\":\"future_profile\",\"name\":\"Future Pack\",\"mcVersionId\":\"1.22.0\",\"schemaVersion\":1,\"futureHudScale\":1.25,\"futureExtra\":{\"enabled\":true}}";
        try (FileOutputStream out = new FileOutputStream(rawFile)) {
            out.write(futurePayload.getBytes(StandardCharsets.UTF_8));
        }

        ZeroProfileData.ProfileRecord loaded = mgr.getProfile("future_profile").requireValue();
        assertTrue(loaded.preservedUnknownFields.containsKey("futureHudScale"));
        loaded.memoryMb = 4096;
        mgr.updateProfile(loaded).requireValue();

        String rewritten = new String(java.nio.file.Files.readAllBytes(rawFile.toPath()), StandardCharsets.UTF_8);
        assertTrue(rewritten.contains("\"futureHudScale\": 1.25"));
        assertTrue(rewritten.contains("\"futureExtra\""));

        // Rollback test on instance store failure
        ZeroProfileLinkService linkService = new ZeroProfileLinkService(mgr);
        ZeroProfileLinkService.InstanceStore failingAfterApply = new ZeroProfileLinkService.InstanceStore() {
            ZeroProfileLinkService.InstanceDescriptor current = baseline();
            int calls = 0;

            private ZeroProfileLinkService.InstanceDescriptor baseline() {
                ZeroProfileLinkService.InstanceDescriptor d = new ZeroProfileLinkService.InstanceDescriptor();
                d.instanceKey = "inst_rb";
                d.name = "Stable";
                d.lastVersionId = "1.20.1";
                return d;
            }

            @Override public ZeroProfileLinkService.InstanceDescriptor findInstance(String instanceKey) { return current.deepCopy(); }
            @Override public List<ZeroProfileLinkService.InstanceDescriptor> listInstances() { return java.util.Collections.singletonList(current.deepCopy()); }
            @Override public ZeroResult<ZeroProfileLinkService.InstanceDescriptor> createCompatibleInstance(ZeroProfileData.ProfileRecord p) { return null; }
            @Override public ZeroResult<Void> updateInstanceFields(ZeroProfileLinkService.InstanceDescriptor updated) {
                calls++;
                if (calls == 1) {
                    current = updated.deepCopy(); // Partial write before throwing/failing
                    return ZeroResult.fail(net.kdt.pojavlaunch.zero.core.ZeroError.Code.IO_ERROR, "test", "Disk write failed mid-apply");
                }
                current = updated.deepCopy(); // Rollback call restores original
                return ZeroResult.ok(null);
            }
        };

        ZeroProfileValidator.EnvironmentProbe readyProbe = new ZeroProfileValidator.EnvironmentProbe() {
            @Override public boolean isRuntimeInstalled(String r) { return true; }
            @Override public boolean isVersionInstalled(String v) { return true; }
            @Override public boolean isRendererSupported(String r) { return true; }
            @Override public Set<String> getInstalledModIds(String d) { return new HashSet<>(); }
            @Override public boolean instanceExists(String k) { return true; }
        };

        ZeroResult<ZeroProfileLinkService.InstanceBackup> applyFailed =
                linkService.applyProfileToInstance("future_profile", "inst_rb", failingAfterApply, readyProbe);
        assertTrue(applyFailed.isFailure());
        assertEquals("1.20.1", failingAfterApply.findInstance("inst_rb").lastVersionId);
    }
}
