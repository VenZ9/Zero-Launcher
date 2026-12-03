package net.kdt.pojavlaunch.zero.core;

import static org.junit.Assert.*;

import net.kdt.pojavlaunch.zero.core.contracts.DiagnosticsContracts;
import net.kdt.pojavlaunch.zero.core.contracts.ExtensionContracts;
import net.kdt.pojavlaunch.zero.core.contracts.ProfileContracts;
import net.kdt.pojavlaunch.zero.core.contracts.SyncContracts;
import net.kdt.pojavlaunch.zero.core.contracts.ZeroContractValidator;

import org.junit.Test;

import java.util.Collections;

public class ZeroIdsAndValidationTest {

    private static final String VALID_SHA =
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    @Test
    public void identifiersAndSlugsStaySafeAndUnique() {
        String r1 = ZeroId.newRevisionId();
        String r2 = ZeroId.newRevisionId();
        assertNotEquals(r1, r2);
        assertTrue(r1.startsWith("rev_"));
        assertTrue(ZeroId.isSafeIdentifier(r1));
        assertTrue(ZeroId.newSyncId().startsWith("sync_"));
        assertTrue(ZeroId.newSessionId().startsWith("sess_"));
        assertTrue(ZeroId.newReportId().startsWith("rep_"));
        assertTrue(ZeroId.newConflictId().startsWith("conf_"));
        assertTrue(ZeroId.newEventId().startsWith("evt_"));

        assertEquals("default", ZeroId.sanitizeSlug("../..", "default"));
        assertEquals("default", ZeroId.sanitizeSlug("   ", "default"));
        assertEquals("Survival_1.21", ZeroId.sanitizeSlug("Survival/1.21", "default"));
        assertFalse(ZeroId.isSafeIdentifier("../escape"));
        assertFalse(ZeroId.isSafeIdentifier("a..b"));
    }

    @Test
    public void semVerValidationAndComparisonWorkCorrectly() {
        assertTrue(ZeroId.isValidSemVer("1.0.0"));
        assertTrue(ZeroId.isValidSemVer("2.14.3-beta.1"));
        assertFalse(ZeroId.isValidSemVer("1.0"));
        assertTrue(ZeroId.compareSemVer("1.2.0", "1.1.9") > 0);
        assertTrue(ZeroId.compareSemVer("1.2.0-rc.1", "1.2.0") < 0);
        assertEquals(0, ZeroId.compareSemVer("1.2.3", "1.2.3"));
    }

    @Test
    public void profileSnapshotRejectsSecretsAndPathTraversal() {
        ProfileContracts.ProfileSnapshot valid = ProfileContracts.emptyTemplate("main_survival", "Survival");
        valid.mcVersionId = "1.21.11";
        valid.bundleType = ProfileContracts.BundleType.CONFIGURATION_ONLY;
        valid.controlFileName = "controls/default.json";
        valid.contentSha256 = VALID_SHA;
        assertTrue(ZeroContractValidator.validateProfileSnapshot(valid).isSuccess());

        ProfileContracts.ProfileSnapshot unsafeControl = ProfileContracts.emptyTemplate("main_survival", "Survival");
        unsafeControl.mcVersionId = "1.21.11";
        unsafeControl.controlFileName = "../secret/auth.json";
        ZeroResult<ProfileContracts.ProfileSnapshot> pathRes =
                ZeroContractValidator.validateProfileSnapshot(unsafeControl);
        assertTrue(pathRes.isFailure());
        assertEquals(ZeroError.Code.PATH_TRAVERSAL, pathRes.getError().code);

        ProfileContracts.ProfileSnapshot tokenLeak = ProfileContracts.emptyTemplate("main_survival", "Survival");
        tokenLeak.mcVersionId = "1.21.11";
        tokenLeak.jvmArgs = "-Dfoo=bar --accessToken super_secret_token_123";
        ZeroResult<ProfileContracts.ProfileSnapshot> secretRes =
                ZeroContractValidator.validateProfileSnapshot(tokenLeak);
        assertTrue(secretRes.isFailure());
        assertEquals(ZeroError.Code.SECRET_POLICY_VIOLATION, secretRes.getError().code);
    }

    @Test
    public void syncManifestRejectsCredentialPathsAndBinaryConflictsRejectMerge() {
        SyncContracts.SyncManifest manifest = new SyncContracts.SyncManifest();
        manifest.syncId = ZeroId.newSyncId();
        manifest.sourceDeviceId = "dev_pixel8";
        manifest.createdAtEpochMs = System.currentTimeMillis();

        SyncContracts.SyncFileEntry credEntry = new SyncContracts.SyncFileEntry();
        credEntry.category = SyncContracts.SyncCategory.PROFILES;
        credEntry.relativePath = "accounts/player.json";
        credEntry.sha256 = VALID_SHA;
        credEntry.sizeBytes = 128;
        manifest.entries.add(credEntry);

        ZeroResult<SyncContracts.SyncManifest> res = ZeroContractValidator.validateSyncManifest(manifest);
        assertTrue(res.isFailure());
        assertEquals(ZeroError.Code.SECRET_POLICY_VIOLATION, res.getError().code);

        SyncContracts.SyncConflict binaryConflict = new SyncContracts.SyncConflict();
        binaryConflict.conflictId = ZeroId.newConflictId();
        binaryConflict.syncId = manifest.syncId;
        binaryConflict.category = SyncContracts.SyncCategory.WORLDS;
        binaryConflict.relativePath = "saves/World1/level.dat";
        binaryConflict.binary = true;
        binaryConflict.resolution = SyncContracts.ConflictResolution.SAFE_MERGE;

        ZeroResult<SyncContracts.SyncConflict> conflictRes = ZeroContractValidator.validateSyncConflict(binaryConflict);
        assertTrue(conflictRes.isFailure());
        assertEquals(ZeroError.Code.CONFLICT, conflictRes.getError().code);

        binaryConflict.resolution = SyncContracts.ConflictResolution.KEEP_LOCAL;
        assertTrue(ZeroContractValidator.validateSyncConflict(binaryConflict).isSuccess());
    }

    @Test
    public void extensionManifestEnforcesDeclarativeOnlyRule() {
        ExtensionContracts.ExtensionManifest safeTheme = new ExtensionContracts.ExtensionManifest();
        safeTheme.extensionId = "zero.theme.obsidian_violet";
        safeTheme.name = "Obsidian Violet Theme";
        safeTheme.version = "1.0.0";
        safeTheme.author = "Zero Team";
        safeTheme.type = ExtensionContracts.ExtensionType.THEME_PACK;
        safeTheme.entryFiles = Collections.singletonList("theme/tokens.json");
        safeTheme.packageSha256 = VALID_SHA;
        assertTrue(ZeroContractValidator.validateExtensionManifest(safeTheme).isSuccess());

        ExtensionContracts.ExtensionManifest unsafeExec = new ExtensionContracts.ExtensionManifest();
        unsafeExec.extensionId = "zero.theme.bad";
        unsafeExec.name = "Bad Pack";
        unsafeExec.version = "1.0.0";
        unsafeExec.author = "Untrusted";
        unsafeExec.type = ExtensionContracts.ExtensionType.THEME_PACK;
        unsafeExec.entryFiles = Collections.singletonList("payload/classes.dex");
        ZeroResult<ExtensionContracts.ExtensionManifest> execRes =
                ZeroContractValidator.validateExtensionManifest(unsafeExec);
        assertTrue(execRes.isFailure());
        assertEquals(ZeroError.Code.SECURITY_VIOLATION, execRes.getError().code);
    }

    @Test
    public void diagnosticEventValidatorScrubsSecretsInMessageAndMetadata() {
        DiagnosticsContracts.DiagnosticEvent evt = new DiagnosticsContracts.DiagnosticEvent();
        evt.eventId = ZeroId.newEventId();
        evt.timestampEpochMs = System.currentTimeMillis();
        evt.processName = ":launcher";
        evt.component = "zero.auth";
        evt.severity = DiagnosticsContracts.Severity.WARN;
        evt.code = "AUTH_WARN";
        evt.message = "Header Authorization: Bearer abcdef123456 failed";
        evt.metadata.put("msaRefreshToken", "secret_refresh_999");

        ZeroResult<DiagnosticsContracts.DiagnosticEvent> res = ZeroContractValidator.validateDiagnosticEvent(evt);
        assertTrue(res.isSuccess());
        assertFalse(res.requireValue().message.contains("abcdef123456"));
        assertEquals(ZeroSecretRedactor.REDACTED_TOKEN, res.requireValue().metadata.get("msaRefreshToken"));
    }
}
