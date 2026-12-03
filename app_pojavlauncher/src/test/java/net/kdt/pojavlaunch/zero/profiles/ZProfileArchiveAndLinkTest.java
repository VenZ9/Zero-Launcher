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
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public class ZProfileArchiveAndLinkTest {

    @Rule
    public TemporaryFolder tempDir = new TemporaryFolder();

    @Test
    public void lightweightAndFullArchiveExportImportBehaveCorrectly() throws Exception {
        File gameDir = tempDir.newFolder("game");
        assertTrue(new File(gameDir, "config").mkdirs());
        assertTrue(new File(gameDir, "mods").mkdirs());
        writeText(new File(gameDir, "options.txt"), "renderDistance:10\n");
        writeText(new File(gameDir, "config/sodium.json"), "{\"accessToken\":\"secret_xyz\",\"fps\":true}");
        writeBytes(new File(gameDir, "mods/sodium.jar"), new byte[]{1, 2, 3, 4});

        ZeroProfileData.ProfileRecord profile = new ZeroProfileData.ProfileRecord();
        profile.profileId = "zp_export_test";
        profile.name = "Portable Test";
        profile.bundleType = ProfileContracts.BundleType.COMPLETE;
        profile.mcVersionId = "1.21.11";
        profile.modReferences.add(new ZeroProfileData.ModRef("sodium", "0.6.0", "sodium.jar", true));

        // 1. Lightweight export includes configs/options, skips binary mod jar
        ZProfileArchiveService.ExportRequest lightReq = new ZProfileArchiveService.ExportRequest(
                profile, ZProfileArchiveService.ExportMode.LIGHTWEIGHT, gameDir);
        lightReq.selectedRelativeFiles.add("options.txt");
        lightReq.selectedRelativeFiles.add("config/sodium.json");
        lightReq.selectedRelativeFiles.add("mods/sodium.jar");

        File lightArchive = new File(tempDir.getRoot(), "light.zprofile");
        assertTrue(ZProfileArchiveService.exportArchive(lightReq, lightArchive).isSuccess());

        File extractLight = tempDir.newFolder("extract_light");
        ZProfileArchiveService.ImportResult lightImported = ZProfileArchiveService.importArchive(
                lightArchive, extractLight, null).requireValue();
        assertTrue(lightImported.extractedRelativeFiles.contains("options.txt"));
        assertTrue(lightImported.extractedRelativeFiles.contains("config/sodium.json"));
        assertFalse(lightImported.extractedRelativeFiles.contains("mods/sodium.jar"));

        // Verify token inside config/sodium.json was scrubbed on export
        String importedCfg = new String(java.nio.file.Files.readAllBytes(
                new File(extractLight, "config/sodium.json").toPath()), StandardCharsets.UTF_8);
        assertFalse(importedCfg.contains("secret_xyz"));

        // 2. Full export packs user-selected mod jar cleanly with SHA-256 verification
        ZProfileArchiveService.ExportRequest fullReq = new ZProfileArchiveService.ExportRequest(
                profile, ZProfileArchiveService.ExportMode.FULL, gameDir);
        fullReq.selectedRelativeFiles.add("options.txt");
        fullReq.selectedRelativeFiles.add("mods/sodium.jar");

        File fullArchive = new File(tempDir.getRoot(), "full.zprofile");
        assertTrue(ZProfileArchiveService.exportArchive(fullReq, fullArchive).isSuccess());

        File extractFull = tempDir.newFolder("extract_full");
        ZProfileArchiveService.ImportResult fullImported = ZProfileArchiveService.importArchive(
                fullArchive, extractFull, null).requireValue();
        assertTrue(fullImported.extractedRelativeFiles.contains("mods/sodium.jar"));
        assertTrue(new File(extractFull, "mods/sodium.jar").isFile());
    }

    @Test
    public void rejectsPathTraversalCredentialFilesAndCorruptArchives() throws Exception {
        File evilZip = new File(tempDir.getRoot(), "evil.zprofile");
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(evilZip))) {
            zos.putNextEntry(new ZipEntry("files/../../evil.txt"));
            zos.write("pwn".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        ZeroResult<ZProfileArchiveService.ImportResult> trav = ZProfileArchiveService.importArchive(
                evilZip, tempDir.newFolder("ex1"), null);
        assertTrue(trav.isFailure());
        assertEquals(ZeroError.Code.PATH_TRAVERSAL, trav.getError().code);

        // Forbidden credential directory in export request must fail
        ZeroProfileData.ProfileRecord p = new ZeroProfileData.ProfileRecord();
        p.profileId = "zp_sec";
        p.name = "Sec";
        p.mcVersionId = "1.21.11";
        ZProfileArchiveService.ExportRequest secReq = new ZProfileArchiveService.ExportRequest(
                p, ZProfileArchiveService.ExportMode.FULL, tempDir.getRoot());
        secReq.selectedRelativeFiles.add("accounts/Steve.json");
        ZeroResult<ZProfileArchiveService.ArchiveManifest> credErr = ZProfileArchiveService.exportArchive(
                secReq, new File(tempDir.getRoot(), "cred.zprofile"));
        assertTrue(credErr.isFailure());
        assertEquals(ZeroError.Code.SECRET_POLICY_VIOLATION, credErr.getError().code);
    }

    @Test
    public void linksAppliesBacksUpAndRestoresWithoutOverwritingUnrelatedInstanceData() throws Exception {
        ZeroStorageRoots roots = new ZeroStorageRoots(tempDir.newFolder("zero_link"));
        ZeroProfileManager mgr = new ZeroProfileManager(roots);
        ZeroProfileLinkService linkService = new ZeroProfileLinkService(mgr);

        ZeroProfileData.ProfileRecord prof = new ZeroProfileData.ProfileRecord();
        prof.profileId = "zp_tuned";
        prof.name = "Tuned 1.21";
        prof.mcVersionId = "1.21.11";
        prof.runtimeName = "Internal-21";
        prof.rendererId = "opengles_mobileglues";
        prof.jvmArgs = "-XX:+UseZGC";
        prof.graphicsSettings.put("renderDistance", "14");
        mgr.createProfile(prof).requireValue();

        InMemoryInstanceStore store = new InMemoryInstanceStore();
        ZeroProfileLinkService.InstanceDescriptor existing = new ZeroProfileLinkService.InstanceDescriptor();
        existing.instanceKey = "inst_1";
        existing.name = "Survival World";
        existing.lastVersionId = "1.20.4";
        existing.javaDir = "Internal-17";
        existing.rendererName = "opengles2";
        existing.optionsSnapshot.put("renderDistance", "8");
        existing.optionsSnapshot.put("fov", "0.5"); // Unrelated key that must remain untouched
        store.put(existing);

        ZeroProfileValidator.EnvironmentProbe readyProbe = new ZeroProfileValidator.EnvironmentProbe() {
            @Override public boolean isRuntimeInstalled(String runtimeName) { return true; }
            @Override public boolean isVersionInstalled(String mcVersionId) { return true; }
            @Override public boolean isRendererSupported(String rendererId) { return true; }
            @Override public Set<String> getInstalledModIds(String instanceGameDir) { return new HashSet<>(); }
            @Override public boolean instanceExists(String instanceKey) { return true; }
        };

        assertTrue(linkService.linkToExistingInstance("zp_tuned", "inst_1", store).isSuccess());
        ZeroProfileLinkService.InstanceBackup backup = linkService.applyProfileToInstance(
                "zp_tuned", "inst_1", store, readyProbe).requireValue();
        assertEquals("1.20.4", backup.previousState.lastVersionId);

        ZeroProfileLinkService.InstanceDescriptor applied = store.findInstance("inst_1");
        assertEquals("1.21.11", applied.lastVersionId);
        assertEquals("14", applied.optionsSnapshot.get("renderDistance"));
        assertEquals("0.5", applied.optionsSnapshot.get("fov"));

        // Create compatible instance through existing store
        ZeroProfileLinkService.InstanceDescriptor createdInst =
                linkService.createAndLinkCompatibleInstance("zp_tuned", store).requireValue();
        assertEquals("1.21.11", createdInst.lastVersionId);

        // Restore pre-apply backup cleanly
        ZeroProfileLinkService.InstanceDescriptor restored =
                linkService.restoreLastBackup("inst_1", store).requireValue();
        assertEquals("1.20.4", restored.lastVersionId);
        assertEquals("8", store.findInstance("inst_1").optionsSnapshot.get("renderDistance"));
    }

    private static final class InMemoryInstanceStore implements ZeroProfileLinkService.InstanceStore {
        private final Map<String, ZeroProfileLinkService.InstanceDescriptor> map = new HashMap<>();
        private int seq = 1;

        void put(ZeroProfileLinkService.InstanceDescriptor d) {
            map.put(d.instanceKey, d.deepCopy());
        }

        @Override public ZeroProfileLinkService.InstanceDescriptor findInstance(String instanceKey) {
            ZeroProfileLinkService.InstanceDescriptor d = map.get(instanceKey);
            return d == null ? null : d.deepCopy();
        }

        @Override public List<ZeroProfileLinkService.InstanceDescriptor> listInstances() {
            return new ArrayList<>(map.values());
        }

        @Override
        public ZeroResult<ZeroProfileLinkService.InstanceDescriptor> createCompatibleInstance(ZeroProfileData.ProfileRecord profile) {
            ZeroProfileLinkService.InstanceDescriptor d = new ZeroProfileLinkService.InstanceDescriptor();
            d.instanceKey = "inst_new_" + (seq++);
            d.name = profile.name;
            d.lastVersionId = profile.mcVersionId;
            d.javaDir = profile.runtimeName;
            d.rendererName = profile.rendererId;
            map.put(d.instanceKey, d.deepCopy());
            return ZeroResult.ok(d);
        }

        @Override
        public ZeroResult<Void> updateInstanceFields(ZeroProfileLinkService.InstanceDescriptor updated) {
            map.put(updated.instanceKey, updated.deepCopy());
            return ZeroResult.ok(null);
        }
    }

    private static void writeText(File f, String s) throws Exception {
        writeBytes(f, s.getBytes(StandardCharsets.UTF_8));
    }

    private static void writeBytes(File f, byte[] b) throws Exception {
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(b);
        }
    }
}
