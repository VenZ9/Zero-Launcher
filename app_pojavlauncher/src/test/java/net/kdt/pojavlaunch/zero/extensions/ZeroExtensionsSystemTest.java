package net.kdt.pojavlaunch.zero.extensions;

import static org.junit.Assert.*;

import net.kdt.pojavlaunch.zero.core.ZeroError;
import net.kdt.pojavlaunch.zero.core.ZeroResult;
import net.kdt.pojavlaunch.zero.core.ZeroStorageRoots;
import net.kdt.pojavlaunch.zero.core.contracts.ExtensionContracts;
import net.kdt.pojavlaunch.zero.core.contracts.ZeroSystemServices;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public class ZeroExtensionsSystemTest {

    @Rule
    public TemporaryFolder tempDir = new TemporaryFolder();

    @Test
    public void installsEnablesUpdatesRollsBackAndAppliesDeclarativeThemeSafely() throws Exception {
        ZeroStorageRoots roots = new ZeroStorageRoots(tempDir.newFolder("ext_roots"));

        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(256);
        KeyPair kp = kpg.generateKeyPair();
        ZexPackageService.TrustedKeyStore keyStore = new ZexPackageService.TrustedKeyStore();
        keyStore.registerX509PublicKey("key_zero_1", "EC", kp.getPublic().getEncoded());

        ZeroExtensionManager mgr = new ZeroExtensionManager(roots, 10010000, keyStore);

        // 1. Build signed v1.0.0 theme .zex
        File zexV1 = buildSignedThemeZex(tempDir.newFile("theme_v1.zex"), "zero.theme.neon", "1.0.0",
                "{\"themeName\":\"Neon\",\"accentHex\":\"#7C3AED\"}", kp, "key_zero_1", null);
        ZeroExtensionModels.InstalledExtension inst1 = mgr.installFromLocalArchive(zexV1).requireValue();
        assertEquals(ZeroExtensionModels.TrustStatus.VERIFIED_SIGNATURE, inst1.trustStatus);
        assertEquals(ExtensionContracts.LifecycleState.INSTALLED_DISABLED, inst1.state);

        // Must fail while disabled; enable then read declarative theme
        assertTrue(mgr.loadActiveThemePayload("zero.theme.neon").isFailure());
        mgr.enableExtension("zero.theme.neon").requireValue();
        ZeroExtensionModels.DeclarativeThemePayload loaded = mgr.loadActiveThemePayload("zero.theme.neon").requireValue();
        assertEquals("#7C3AED", loaded.accentHex);

        // 2. Update to unsigned v1.1.0 -> Trust must stay UNVERIFIED_CHECKSUM_ONLY (never claim publisher verified)
        File zexV2 = buildSignedThemeZex(tempDir.newFile("theme_v2.zex"), "zero.theme.neon", "1.1.0",
                "{\"themeName\":\"Neon 2\",\"accentHex\":\"#A78BFA\"}", null, null, "zero.theme.neon");
        ZeroExtensionModels.InstalledExtension inst2 = mgr.installFromLocalArchive(zexV2).requireValue();
        assertEquals("1.1.0", inst2.activeVersion);
        assertEquals("1.0.0", inst2.previousVersion);
        assertEquals(ZeroExtensionModels.TrustStatus.UNVERIFIED_CHECKSUM_ONLY, inst2.trustStatus);
        mgr.enableExtension("zero.theme.neon").requireValue();
        assertEquals("#A78BFA", mgr.loadActiveThemePayload("zero.theme.neon").requireValue().accentHex);

        // 3. Rollback restores v1.0.0 payload cleanly
        ZeroExtensionModels.InstalledExtension rb = mgr.rollbackExtension("zero.theme.neon").requireValue();
        assertEquals("1.0.0", rb.activeVersion);
        assertEquals(ExtensionContracts.LifecycleState.ROLLED_BACK, rb.state);
        mgr.enableExtension("zero.theme.neon").requireValue();
        assertEquals("#7C3AED", mgr.loadActiveThemePayload("zero.theme.neon").requireValue().accentHex);
    }

    @Test
    public void rejectsTraversalExecutablePayloadsTamperingAndBadSignatures() throws Exception {
        ZeroStorageRoots roots = new ZeroStorageRoots(tempDir.newFolder("ext_sec"));
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(256);
        KeyPair kp = kpg.generateKeyPair();
        ZexPackageService.TrustedKeyStore keyStore = new ZexPackageService.TrustedKeyStore();
        keyStore.registerX509PublicKey("key_pub", "EC", kp.getPublic().getEncoded());

        ZeroExtensionManager mgr = new ZeroExtensionManager(roots, 100, keyStore);

        // 1. Executable .dex / .js rejected on build & unpack
        ZeroExtensionModels.ZexManifest execManifest = new ZeroExtensionModels.ZexManifest();
        execManifest.extensionId = "zero.evil.exec";
        execManifest.name = "Evil Exec";
        execManifest.version = "1.0.0";
        execManifest.developer = "Evil";
        execManifest.type = ExtensionContracts.ExtensionType.DECLARATIVE_CONFIG;
        execManifest.entrypoint = "payload/script.js";
        Map<String, byte[]> execFiles = new LinkedHashMap<>();
        execFiles.put("payload/script.js", "alert(1);".getBytes(StandardCharsets.UTF_8));
        ZeroResult<Void> execBuild = ZexPackageService.buildPackage(execManifest, execFiles, new File(tempDir.getRoot(), "bad.zex"));
        assertTrue(execBuild.isFailure());
        assertEquals(ZeroError.Code.SECURITY_VIOLATION, execBuild.getError().code);

        // 2. Traversal zip entry rejected cleanly
        File travZip = tempDir.newFile("trav.zex");
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(travZip))) {
            zos.putNextEntry(new ZipEntry("../escape.json"));
            zos.write("{}".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        ZeroResult<ZeroExtensionModels.InstalledExtension> travRes = mgr.installFromLocalArchive(travZip);
        assertTrue(travRes.isFailure());
        assertEquals(ZeroError.Code.PATH_TRAVERSAL, travRes.getError().code);

        // 3. Invalid cryptographic signature rejected unconditionally
        File badSigZip = buildSignedThemeZex(tempDir.newFile("bad_sig.zex"), "zero.theme.badsig", "1.0.0",
                "{\"accentHex\":\"#FFFFFF\"}", kp, "key_pub", null);
        // Tamper signature byte by creating a bogus archive claiming wrong signature
        ZeroExtensionModels.ZexManifest tamperM = new ZeroExtensionModels.ZexManifest();
        tamperM.extensionId = "zero.theme.tamper";
        tamperM.name = "Tampered";
        tamperM.version = "1.0.0";
        tamperM.developer = "Auth";
        tamperM.type = ExtensionContracts.ExtensionType.THEME_PACK;
        tamperM.entrypoint = "theme/tokens.json";
        tamperM.signerKeyId = "key_pub";
        tamperM.signatureAlgorithm = "SHA256withECDSA";
        tamperM.signatureBase64 = Base64.getEncoder().encodeToString("NOT_A_VALID_SIGNATURE".getBytes(StandardCharsets.UTF_8));
        File bogusFile = new File(tempDir.getRoot(), "badsig.zex");
        assertTrue(ZexPackageService.buildPackage(tamperM, Collections.singletonMap("theme/tokens.json",
                "{\"accentHex\":\"#7C3AED\"}".getBytes(StandardCharsets.UTF_8)), bogusFile).isSuccess());
        assertEquals(ZeroError.Code.SECURITY_VIOLATION, mgr.installFromLocalArchive(bogusFile).getError().code);

        // 4. Incompatible launcher version bounds rejected
        ZeroExtensionModels.ZexManifest futureM = new ZeroExtensionModels.ZexManifest();
        futureM.extensionId = "zero.theme.future";
        futureM.name = "Future Theme";
        futureM.version = "1.0.0";
        futureM.developer = "Zero";
        futureM.type = ExtensionContracts.ExtensionType.THEME_PACK;
        futureM.entrypoint = "theme/tokens.json";
        futureM.minLauncherVersionCode = 99999999;
        File futureFile = new File(tempDir.getRoot(), "future.zex");
        assertTrue(ZexPackageService.buildPackage(futureM, Collections.singletonMap("theme/tokens.json",
                "{\"accentHex\":\"#7C3AED\"}".getBytes(StandardCharsets.UTF_8)), futureFile).isSuccess());
        assertEquals(ZeroError.Code.VALIDATION_FAILED, mgr.installFromLocalArchive(futureFile).getError().code);
    }

    @Test
    public void detectsDependencyCyclesEnforcesSdkPermissionsAndQuarantinesFailures() throws Exception {
        ZeroStorageRoots roots = new ZeroStorageRoots(tempDir.newFolder("ext_deps"));
        ZeroExtensionManager mgr = new ZeroExtensionManager(roots, 1000, null);

        // Install A cleanly
        ZeroExtensionModels.ZexManifest mA = new ZeroExtensionModels.ZexManifest();
        mA.extensionId = "zero.ext.alpha";
        mA.name = "Alpha";
        mA.version = "1.0.0";
        mA.developer = "Zero";
        mA.type = ExtensionContracts.ExtensionType.DECLARATIVE_CONFIG;
        mA.entrypoint = "cfg.json";
        mA.permissions.add(ExtensionContracts.ExtensionPermission.READ_PROFILE_METADATA);
        File fA = new File(tempDir.getRoot(), "a.zex");
        assertTrue(ZexPackageService.buildPackage(mA, Collections.singletonMap("cfg.json", "{\"k\":1}".getBytes(StandardCharsets.UTF_8)), fA).isSuccess());
        mgr.installFromLocalArchive(fA).requireValue();
        mgr.enableExtension("zero.ext.alpha").requireValue();

        // Cycle test: Alpha updated to depend on Beta while Beta depends on Alpha
        ZeroExtensionModels.ZexManifest mB = new ZeroExtensionModels.ZexManifest();
        mB.extensionId = "zero.ext.beta";
        mB.name = "Beta";
        mB.version = "1.0.0";
        mB.developer = "Zero";
        mB.type = ExtensionContracts.ExtensionType.DECLARATIVE_CONFIG;
        mB.entrypoint = "cfg.json";
        ZeroExtensionModels.DependencySpec dBA = new ZeroExtensionModels.DependencySpec();
        dBA.extensionId = "zero.ext.alpha";
        mB.dependencies.add(dBA);
        File fB = new File(tempDir.getRoot(), "b.zex");
        assertTrue(ZexPackageService.buildPackage(mB, Collections.singletonMap("cfg.json", "{\"k\":2}".getBytes(StandardCharsets.UTF_8)), fB).isSuccess());
        mgr.installFromLocalArchive(fB).requireValue();

        ZeroExtensionModels.ZexManifest mACycle = new ZeroExtensionModels.ZexManifest();
        mACycle.extensionId = "zero.ext.alpha";
        mACycle.name = "Alpha";
        mACycle.version = "1.1.0";
        mACycle.developer = "Zero";
        mACycle.type = ExtensionContracts.ExtensionType.DECLARATIVE_CONFIG;
        mACycle.entrypoint = "cfg.json";
        ZeroExtensionModels.DependencySpec dAB = new ZeroExtensionModels.DependencySpec();
        dAB.extensionId = "zero.ext.beta";
        mACycle.dependencies.add(dAB);
        File fACycle = new File(tempDir.getRoot(), "a_cycle.zex");
        assertTrue(ZexPackageService.buildPackage(mACycle, Collections.singletonMap("cfg.json", "{\"k\":1}".getBytes(StandardCharsets.UTF_8)), fACycle).isSuccess());
        ZeroResult<ZeroExtensionModels.InstalledExtension> cycleRes = mgr.installFromLocalArchive(fACycle);
        assertTrue(cycleRes.isFailure());
        assertEquals(ZeroError.Code.CONFLICT, cycleRes.getError().code);

        // Quarantine containment test: delete/corrupt active entrypoint -> enable quarantines safely without crash
        File brokenEntry = new File(roots.extensionsInstalledDir(), "zero.ext.beta/1.0.0/cfg.json");
        try (FileOutputStream fos = new FileOutputStream(brokenEntry)) {
            fos.write("{broken_json".getBytes(StandardCharsets.UTF_8));
        }
        ZeroResult<ZeroExtensionModels.InstalledExtension> enableBroken = mgr.enableExtension("zero.ext.beta");
        assertTrue(enableBroken.isFailure());
        assertEquals(ExtensionContracts.LifecycleState.FAILED_QUARANTINED,
                mgr.getInstalled("zero.ext.beta").requireValue().state);

        // Permission check on SDK: Alpha has READ_PROFILE_METADATA but NOT READ_RENDERER_INFO
        ZeroSystemServices.Registry.clearAll();
        ZeroExtensionHostSdk sdk = new ZeroExtensionHostSdk(mgr);
        assertTrue(sdk.readProfileSummaries("zero.ext.alpha").isSuccess());
        ZeroResult<ZeroExtensionHostSdk.SafeDiagnosticsSummary> denied = sdk.readDiagnosticsOverview("zero.ext.alpha");
        assertTrue(denied.isFailure());
        assertEquals(ZeroError.Code.SECURITY_VIOLATION, denied.getError().code);

        // Static catalogue parsing works offline without external server
        String catJson = "{\"schemaVersion\":1,\"repositoryName\":\"Zero Official Static\",\"generatedAtEpochMs\":1700000000000,\"extensions\":[{\"extensionId\":\"zero.ext.alpha\",\"name\":\"Alpha\",\"developer\":\"Zero\",\"latestVersion\":\"1.0.0\",\"type\":\"DECLARATIVE_CONFIG\",\"packageUrl\":\"https://example.invalid/alpha.zex\",\"packageSha256\":\"0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef\"}]}";
        ZeroExtensionModels.StaticCatalogueIndex cat = ZeroExtensionManager.parseStaticCatalogue(catJson).requireValue();
        assertEquals(1, cat.extensions.size());
    }

    private static File buildSignedThemeZex(File out,
                                            String id,
                                            String version,
                                            String themeJson,
                                            KeyPair kp,
                                            String signerKeyId,
                                            String unused) throws Exception {
        ZeroExtensionModels.ZexManifest m = new ZeroExtensionModels.ZexManifest();
        m.extensionId = id;
        m.name = "Test Theme";
        m.version = version;
        m.developer = "Zero Studio";
        m.changelog = "Release " + version;
        m.type = ExtensionContracts.ExtensionType.THEME_PACK;
        m.entrypoint = "theme/tokens.json";
        m.permissions.add(ExtensionContracts.ExtensionPermission.APPLY_THEME_TOKENS);
        byte[] themeBytes = themeJson.getBytes(StandardCharsets.UTF_8);
        m.fileSha256.put("theme/tokens.json", net.kdt.pojavlaunch.zero.core.ZeroArchiveSafety.sha256Hex(themeBytes));

        if (kp != null && signerKeyId != null) {
            m.signerKeyId = signerKeyId;
            m.signatureAlgorithm = "SHA256withECDSA";
            Signature sig = Signature.getInstance("SHA256withECDSA");
            sig.initSign(kp.getPrivate());
            sig.update(ZexPackageService.canonicalSigningPayload(m));
            m.signatureBase64 = Base64.getEncoder().encodeToString(sig.sign());
        }

        assertTrue(ZexPackageService.buildPackage(m, Collections.singletonMap("theme/tokens.json", themeBytes), out).isSuccess());
        return out;
    }
}
