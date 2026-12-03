package net.kdt.pojavlaunch.zero.extensions;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import net.kdt.pojavlaunch.zero.core.ZeroArchiveSafety;
import net.kdt.pojavlaunch.zero.core.ZeroError;
import net.kdt.pojavlaunch.zero.core.ZeroId;
import net.kdt.pojavlaunch.zero.core.ZeroJsonStore;
import net.kdt.pojavlaunch.zero.core.ZeroOperationLog;
import net.kdt.pojavlaunch.zero.core.ZeroResult;
import net.kdt.pojavlaunch.zero.core.ZeroStorageRoots;
import net.kdt.pojavlaunch.zero.core.contracts.ExtensionContracts;
import net.kdt.pojavlaunch.zero.core.contracts.ZeroContractValidator;
import net.kdt.pojavlaunch.zero.core.contracts.ZeroSystemServices;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Manages declarative Zero Extensions (.zex): local installation, compatibility &
 * dependency resolution, enable/disable, update/rollback, failure containment
 * (quarantining broken payloads cleanly), static Git catalogue parsing, and
 * {@link ZeroSystemServices.ExtensionsService}.
 */
public final class ZeroExtensionManager implements ZeroSystemServices.ExtensionsService {

    private static final String COMP = "zero.extensions.manager";
    private static final Pattern HEX_COLOR = Pattern.compile("^#([0-9a-fA-F]{6}|[0-9a-fA-F]{8})$");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private final ZeroStorageRoots mRoots;
    private final ZeroJsonStore mJsonStore = new ZeroJsonStore();
    private final int mLauncherVersionCode;
    @Nullable private final ZexPackageService.TrustedKeyStore mTrustedKeys;

    public ZeroExtensionManager(@NonNull ZeroStorageRoots roots,
                                int currentLauncherVersionCode,
                                @Nullable ZexPackageService.TrustedKeyStore trustedKeys) {
        this.mRoots = roots;
        this.mLauncherVersionCode = currentLauncherVersionCode;
        this.mTrustedKeys = trustedKeys;
    }

    @NonNull
    public ZeroResult<ZeroExtensionModels.InstalledExtension> installFromLocalArchive(@NonNull File zexFile) {
        File tempExtract = new File(mRoots.extensionsDir(), "staging/ext_" + System.nanoTime());
        ZeroResult<ZexPackageService.ValidatedPackage> unpacked =
                ZexPackageService.unpackAndVerify(zexFile, tempExtract, mTrustedKeys);
        if (unpacked.isFailure()) {
            deleteRecursive(tempExtract);
            return ZeroResult.fail(unpacked.getError());
        }

        ZexPackageService.ValidatedPackage pkg = unpacked.requireValue();
        ZeroExtensionModels.ZexManifest manifest = pkg.manifest;

        ZeroResult<Void> compat = ZeroExtensionResolver.checkCompatibility(
                manifest, mLauncherVersionCode, ZeroExtensionModels.SDK_API_VERSION);
        if (compat.isFailure()) {
            deleteRecursive(tempExtract);
            return ZeroResult.fail(compat.getError());
        }

        Map<String, ZeroExtensionModels.InstalledExtension> installed = indexInstalled();
        ZeroResult<Void> deps = ZeroExtensionResolver.verifyDependencies(manifest, installed);
        if (deps.isFailure()) {
            deleteRecursive(tempExtract);
            return ZeroResult.fail(deps.getError());
        }

        // Reject invalid/malformed declarative entrypoint BEFORE committing into active directory!
        ZeroResult<Void> payloadCheck = validateDeclarativeEntrypoint(tempExtract, manifest);
        if (payloadCheck.isFailure()) {
            deleteRecursive(tempExtract);
            return ZeroResult.fail(payloadCheck.getError());
        }

        ZeroExtensionModels.InstalledExtension existing = installed.get(manifest.extensionId);
        File activeDir = activeVersionDir(manifest.extensionId, manifest.version);
        if (activeDir.exists()) deleteRecursive(activeDir);

        // If updating an existing version, archive the previous version into rollback directory!
        String prevVersion = null;
        if (existing != null && existing.activeVersion != null) {
            prevVersion = existing.activeVersion;
            File oldDir = activeVersionDir(manifest.extensionId, existing.activeVersion);
            File rbDir = rollbackVersionDir(manifest.extensionId);
            if (rbDir.exists()) deleteRecursive(rbDir);
            if (oldDir.isDirectory()) copyDirectory(oldDir, rbDir);
            mJsonStore.writeVersioned(new File(rbDir, "prev_record.json"),
                    "zero.extension.installed", 1, existing);
        }

        if (activeDir.getParentFile() != null && !activeDir.getParentFile().exists()) {
            //noinspection ResultOfMethodCallIgnored
            activeDir.getParentFile().mkdirs();
        }
        if (!tempExtract.renameTo(activeDir)) {
            copyDirectory(tempExtract, activeDir);
            deleteRecursive(tempExtract);
        }

        long now = System.currentTimeMillis();
        ZeroExtensionModels.InstalledExtension rec = new ZeroExtensionModels.InstalledExtension();
        rec.extensionId = manifest.extensionId;
        rec.activeVersion = manifest.version;
        rec.previousVersion = prevVersion;
        rec.state = ExtensionContracts.LifecycleState.INSTALLED_DISABLED;
        rec.trustStatus = pkg.trustStatus;
        rec.installedSizeBytes = pkg.totalBytes;
        rec.installedAtEpochMs = existing != null ? existing.installedAtEpochMs : now;
        rec.updatedAtEpochMs = now;
        rec.packageSha256 = pkg.packageSha256;
        rec.manifest = manifest;

        mJsonStore.writeVersioned(recordFile(rec.extensionId), "zero.extension.installed", 1, rec);
        ZeroOperationLog.global().info(COMP, "install",
                "Installed .zex " + rec.extensionId + "@" + rec.activeVersion + " (" + rec.trustStatus + ")");
        return ZeroResult.ok(rec);
    }

    @NonNull
    public ZeroResult<ZeroExtensionModels.InstalledExtension> enableExtension(@NonNull String extensionId) {
        ZeroResult<ZeroExtensionModels.InstalledExtension> loaded = getInstalled(extensionId);
        if (loaded.isFailure()) return loaded;

        ZeroExtensionModels.InstalledExtension rec = loaded.requireValue();
        File activeDir = activeVersionDir(rec.extensionId, rec.activeVersion);
        // Contain runtime failures cleanly: validate payload again before enabling; quarantine on failure!
        ZeroResult<Void> check = validateDeclarativeEntrypoint(activeDir, rec.manifest);
        if (check.isFailure()) {
            rec.state = ExtensionContracts.LifecycleState.FAILED_QUARANTINED;
            rec.lastErrorMessage = check.getError().toString();
            rec.updatedAtEpochMs = System.currentTimeMillis();
            mJsonStore.writeVersioned(recordFile(rec.extensionId), "zero.extension.installed", 1, rec);
            ZeroOperationLog.global().error(check.getError(), "quarantine");
            return ZeroResult.fail(check.getError());
        }

        rec.state = ExtensionContracts.LifecycleState.ENABLED;
        rec.lastErrorMessage = null;
        rec.updatedAtEpochMs = System.currentTimeMillis();
        mJsonStore.writeVersioned(recordFile(rec.extensionId), "zero.extension.installed", 1, rec);
        return ZeroResult.ok(rec);
    }

    @NonNull
    public ZeroResult<ZeroExtensionModels.InstalledExtension> disableExtension(@NonNull String extensionId) {
        ZeroResult<ZeroExtensionModels.InstalledExtension> loaded = getInstalled(extensionId);
        if (loaded.isFailure()) return loaded;
        ZeroExtensionModels.InstalledExtension rec = loaded.requireValue();
        rec.state = ExtensionContracts.LifecycleState.INSTALLED_DISABLED;
        rec.updatedAtEpochMs = System.currentTimeMillis();
        mJsonStore.writeVersioned(recordFile(rec.extensionId), "zero.extension.installed", 1, rec);
        return ZeroResult.ok(rec);
    }

    @NonNull
    public ZeroResult<ZeroExtensionModels.InstalledExtension> rollbackExtension(@NonNull String extensionId) {
        File rbDir = rollbackVersionDir(extensionId);
        File prevMeta = new File(rbDir, "prev_record.json");
        ZeroResult<ZeroExtensionModels.InstalledExtension> prevRes = mJsonStore.readVersioned(
                prevMeta, "zero.extension.installed", 1, ZeroExtensionModels.InstalledExtension.class, null);
        if (prevRes.isFailure()) {
            return ZeroResult.fail(ZeroError.Code.NOT_FOUND, COMP,
                    "No previous version backup available for rollback: " + extensionId);
        }
        ZeroExtensionModels.InstalledExtension prev = prevRes.requireValue();
        File targetDir = activeVersionDir(extensionId, prev.activeVersion);
        if (targetDir.exists()) deleteRecursive(targetDir);
        copyDirectory(rbDir, targetDir);
        // Remove prev_record.json from restored version folder
        //noinspection ResultOfMethodCallIgnored
        new File(targetDir, "prev_record.json").delete();

        prev.state = ExtensionContracts.LifecycleState.ROLLED_BACK;
        prev.updatedAtEpochMs = System.currentTimeMillis();
        mJsonStore.writeVersioned(recordFile(extensionId), "zero.extension.installed", 1, prev);
        ZeroOperationLog.global().info(COMP, "rollback",
                "Rolled back extension " + extensionId + " to v" + prev.activeVersion);
        return ZeroResult.ok(prev);
    }

    @NonNull
    public ZeroResult<Void> uninstallExtension(@NonNull String extensionId) {
        ZeroResult<ZeroExtensionModels.InstalledExtension> loaded = getInstalled(extensionId);
        if (loaded.isFailure()) return ZeroResult.fail(loaded.getError());
        deleteRecursive(new File(mRoots.extensionsInstalledDir(), ZeroId.sanitizeSlug(extensionId, "ext")));
        deleteRecursive(rollbackVersionDir(extensionId));
        File rec = recordFile(extensionId);
        if (rec.exists()) //noinspection ResultOfMethodCallIgnored
            rec.delete();
        return ZeroResult.ok(null);
    }

    @NonNull
    public ZeroResult<ZeroExtensionModels.DeclarativeThemePayload> loadActiveThemePayload(@NonNull String extensionId) {
        ZeroResult<ZeroExtensionModels.InstalledExtension> loaded = getInstalled(extensionId);
        if (loaded.isFailure()) return ZeroResult.fail(loaded.getError());
        ZeroExtensionModels.InstalledExtension rec = loaded.requireValue();
        if (rec.state != ExtensionContracts.LifecycleState.ENABLED) {
            return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP, "Extension is not enabled");
        }
        if (rec.manifest.type != ExtensionContracts.ExtensionType.THEME_PACK) {
            return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP, "Extension is not a THEME_PACK");
        }
        if (rec.manifest.permissions == null
                || !rec.manifest.permissions.contains(ExtensionContracts.ExtensionPermission.APPLY_THEME_TOKENS)) {
            return ZeroResult.fail(ZeroError.Code.SECURITY_VIOLATION, COMP,
                    "Missing APPLY_THEME_TOKENS capability");
        }

        File activeDir = activeVersionDir(rec.extensionId, rec.activeVersion);
        ZeroResult<File> ep = ZeroArchiveSafety.resolveSafeChild(activeDir, rec.manifest.entrypoint);
        if (ep.isFailure() || !ep.requireValue().isFile()) {
            return ZeroResult.fail(ZeroError.Code.NOT_FOUND, COMP, "Theme entrypoint missing");
        }
        try {
            String raw = readUtf8(ep.requireValue());
            ZeroExtensionModels.DeclarativeThemePayload theme =
                    GSON.fromJson(raw, ZeroExtensionModels.DeclarativeThemePayload.class);
            ZeroResult<Void> checked = validateThemeColors(theme);
            if (checked.isFailure()) {
                // Quarantine malformed theme safely
                rec.state = ExtensionContracts.LifecycleState.FAILED_QUARANTINED;
                rec.lastErrorMessage = checked.getError().message;
                mJsonStore.writeVersioned(recordFile(rec.extensionId), "zero.extension.installed", 1, rec);
                return ZeroResult.fail(checked.getError());
            }
            return ZeroResult.ok(theme);
        } catch (Throwable t) {
            rec.state = ExtensionContracts.LifecycleState.FAILED_QUARANTINED;
            rec.lastErrorMessage = t.getMessage();
            mJsonStore.writeVersioned(recordFile(rec.extensionId), "zero.extension.installed", 1, rec);
            return ZeroResult.fail(ZeroError.fromException(ZeroError.Code.MALFORMED_DATA, COMP,
                    "Quarantined broken theme payload", t));
        }
    }

    @NonNull
    public static ZeroResult<ZeroExtensionModels.StaticCatalogueIndex> parseStaticCatalogue(@Nullable String jsonText) {
        if (jsonText == null || jsonText.trim().isEmpty()) {
            return ZeroResult.fail(ZeroError.Code.MALFORMED_DATA, COMP, "Empty catalogue JSON");
        }
        try {
            ZeroExtensionModels.StaticCatalogueIndex idx =
                    GSON.fromJson(jsonText, ZeroExtensionModels.StaticCatalogueIndex.class);
            if (idx == null || idx.schemaVersion <= 0 || idx.schemaVersion > 1) {
                return ZeroResult.fail(ZeroError.Code.UNSUPPORTED_SCHEMA_VERSION, COMP, "Unsupported catalogue version");
            }
            return ZeroResult.ok(idx);
        } catch (Throwable t) {
            return ZeroResult.fail(ZeroError.fromException(ZeroError.Code.MALFORMED_DATA, COMP, "Invalid catalogue JSON", t));
        }
    }

    @NonNull
    public ZeroResult<ZeroExtensionModels.InstalledExtension> getInstalled(@NonNull String extensionId) {
        if (!ZeroId.isValidExtensionId(extensionId)) {
            return ZeroResult.fail(ZeroError.Code.INVALID_ARGUMENT, COMP, "Invalid extensionId");
        }
        return mJsonStore.readVersioned(recordFile(extensionId), "zero.extension.installed", 1,
                ZeroExtensionModels.InstalledExtension.class, null);
    }

    @NonNull
    public List<ZeroExtensionModels.InstalledExtension> listInstalledExtensions() {
        return new ArrayList<>(indexInstalled().values());
    }

    @NonNull
    private Map<String, ZeroExtensionModels.InstalledExtension> indexInstalled() {
        Map<String, ZeroExtensionModels.InstalledExtension> map = new LinkedHashMap<>();
        File dir = recordsDir();
        if (!dir.exists()) return map;
        File[] files = dir.listFiles((d, n) -> n.endsWith(".json"));
        if (files == null) return map;
        Arrays.sort(files);
        for (File f : files) {
            ZeroResult<ZeroExtensionModels.InstalledExtension> r = mJsonStore.readVersioned(
                    f, "zero.extension.installed", 1, ZeroExtensionModels.InstalledExtension.class, null);
            if (r.isSuccess()) {
                ZeroExtensionModels.InstalledExtension ext = r.requireValue();
                map.put(ext.extensionId, ext);
            }
        }
        return map;
    }

    @NonNull
    private ZeroResult<Void> validateDeclarativeEntrypoint(@NonNull File baseDir,
                                                           @NonNull ZeroExtensionModels.ZexManifest m) {
        ZeroResult<File> epRes = ZeroArchiveSafety.resolveSafeChild(baseDir, m.entrypoint);
        if (epRes.isFailure() || !epRes.requireValue().isFile()) {
            return ZeroResult.fail(ZeroError.Code.MALFORMED_DATA, COMP, "Missing entrypoint file: " + m.entrypoint);
        }
        try {
            String raw = readUtf8(epRes.requireValue());
            if (m.type == ExtensionContracts.ExtensionType.THEME_PACK) {
                ZeroExtensionModels.DeclarativeThemePayload t =
                        GSON.fromJson(raw, ZeroExtensionModels.DeclarativeThemePayload.class);
                return validateThemeColors(t);
            }
            // All JSON entrypoints must parse cleanly.
            if (m.entrypoint.endsWith(".json")) {
                com.google.gson.JsonParser.parseString(raw);
            }
            return ZeroResult.ok(null);
        } catch (Throwable t) {
            return ZeroResult.fail(ZeroError.fromException(ZeroError.Code.MALFORMED_DATA, COMP,
                    "Declarative entrypoint payload failed validation", t));
        }
    }

    @NonNull
    private static ZeroResult<Void> validateThemeColors(@Nullable ZeroExtensionModels.DeclarativeThemePayload theme) {
        if (theme == null) {
            return ZeroResult.fail(ZeroError.Code.MALFORMED_DATA, COMP, "Theme JSON parsed to null");
        }
        for (String hex : new String[]{theme.bgHex, theme.surfaceHex, theme.accentHex, theme.textPrimaryHex, theme.textSecondaryHex}) {
            if (hex != null && !hex.trim().isEmpty() && !HEX_COLOR.matcher(hex.trim()).matches()) {
                return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP, "Invalid hex color in theme: " + hex);
            }
        }
        return ZeroResult.ok(null);
    }

    // ── ZeroSystemServices.ExtensionsService implementation ──────────────────

    @NonNull
    @Override
    public ZeroResult<List<ExtensionContracts.ExtensionLifecycleRecord>> listExtensions() {
        List<ExtensionContracts.ExtensionLifecycleRecord> out = new ArrayList<>();
        for (ZeroExtensionModels.InstalledExtension ext : listInstalledExtensions()) {
            ExtensionContracts.ExtensionLifecycleRecord lr = new ExtensionContracts.ExtensionLifecycleRecord();
            lr.extensionId = ext.extensionId;
            lr.activeVersion = ext.activeVersion;
            lr.previousVersion = ext.previousVersion;
            lr.type = ext.manifest != null ? ext.manifest.type : null;
            lr.state = ext.state;
            lr.installedAtEpochMs = ext.installedAtEpochMs;
            lr.updatedAtEpochMs = ext.updatedAtEpochMs;
            lr.lastErrorCode = ext.lastErrorMessage;
            lr.packageSha256 = ext.packageSha256;
            out.add(lr);
        }
        return ZeroResult.ok(out);
    }

    @NonNull
    @Override
    public ZeroResult<ExtensionContracts.ExtensionManifest> validateManifest(
            @NonNull ExtensionContracts.ExtensionManifest manifest) {
        return ZeroContractValidator.validateExtensionManifest(manifest);
    }

    @NonNull
    private File recordsDir() {
        return new File(mRoots.extensionsDir(), "records");
    }

    @NonNull
    private File recordFile(@NonNull String extensionId) {
        return new File(recordsDir(), ZeroId.sanitizeSlug(extensionId, "ext") + ".json");
    }

    @NonNull
    private File activeVersionDir(@NonNull String extensionId, @NonNull String version) {
        return new File(new File(mRoots.extensionsInstalledDir(),
                ZeroId.sanitizeSlug(extensionId, "ext")), ZeroId.sanitizeSlug(version, "0"));
    }

    @NonNull
    private File rollbackVersionDir(@NonNull String extensionId) {
        return new File(mRoots.extensionsRollbackDir(), ZeroId.sanitizeSlug(extensionId, "ext"));
    }

    @NonNull
    private static String readUtf8(@NonNull File f) throws IOException {
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[(int) Math.min(f.length(), 4L * 1024 * 1024)];
            int read = in.read(buf);
            return read <= 0 ? "" : new String(buf, 0, read, StandardCharsets.UTF_8);
        }
    }

    private static void copyDirectory(@NonNull File src, @NonNull File dst) {
        if (!src.isDirectory()) return;
        if (!dst.exists()) //noinspection ResultOfMethodCallIgnored
            dst.mkdirs();
        File[] children = src.listFiles();
        if (children == null) return;
        for (File f : children) {
            File target = new File(dst, f.getName());
            if (f.isDirectory()) {
                copyDirectory(f, target);
            } else if (f.isFile()) {
                try (FileInputStream in = new FileInputStream(f);
                     FileOutputStream out = new FileOutputStream(target)) {
                    byte[] buf = new byte[4096];
                    int n;
                    while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                } catch (IOException ignored) {}
            }
        }
    }

    private static void deleteRecursive(@NonNull File f) {
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) for (File c : children) deleteRecursive(c);
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }
}
