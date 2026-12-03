package net.kdt.pojavlaunch.zero.sync;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.zero.core.ZeroArchiveSafety;
import net.kdt.pojavlaunch.zero.core.ZeroError;
import net.kdt.pojavlaunch.zero.core.ZeroId;
import net.kdt.pojavlaunch.zero.core.ZeroResult;
import net.kdt.pojavlaunch.zero.core.ZeroSecretRedactor;
import net.kdt.pojavlaunch.zero.core.contracts.SyncContracts;
import net.kdt.pojavlaunch.zero.core.contracts.ZeroContractValidator;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Builds versioned {@link SyncContracts.SyncManifest} inventories for explicitly selected
 * categories, excluding all authentication credentials/tokens and validating path safety.
 * Read-only on source files.
 */
public final class ZeroSyncManifestBuilder {

    private static final String COMP = "zero.sync.manifest";

    public static final class CategorySourceRoot {
        @NonNull public final SyncContracts.SyncCategory category;
        @NonNull public final File baseDir;
        @NonNull public final String prefixInManifest;

        public CategorySourceRoot(@NonNull SyncContracts.SyncCategory category,
                                  @NonNull File baseDir,
                                  @NonNull String prefixInManifest) {
            this.category = category;
            this.baseDir = baseDir;
            this.prefixInManifest = prefixInManifest;
        }
    }

    public static final class BuiltManifestBundle {
        @NonNull public final SyncContracts.SyncManifest manifest;
        @NonNull public final Map<String, File> relativePathToSourceFile;

        BuiltManifestBundle(@NonNull SyncContracts.SyncManifest manifest,
                            @NonNull Map<String, File> map) {
            this.manifest = manifest;
            this.relativePathToSourceFile = Collections.unmodifiableMap(map);
        }
    }

    private ZeroSyncManifestBuilder() {}

    @NonNull
    public static ZeroResult<BuiltManifestBundle> build(@NonNull String sourceDeviceId,
                                                        @NonNull List<CategorySourceRoot> sources,
                                                        @NonNull Set<SyncContracts.SyncCategory> selectedCategories) {
        if (!ZeroId.isSafeIdentifier(sourceDeviceId)) {
            return ZeroResult.fail(ZeroError.Code.INVALID_ARGUMENT, COMP, "Invalid sourceDeviceId");
        }
        SyncContracts.SyncManifest manifest = new SyncContracts.SyncManifest();
        manifest.syncId = ZeroId.newSyncId();
        manifest.sourceDeviceId = sourceDeviceId;
        manifest.createdAtEpochMs = System.currentTimeMillis();
        manifest.selectedCategories.addAll(selectedCategories);

        Map<String, File> pathMap = new LinkedHashMap<>();

        for (CategorySourceRoot src : sources) {
            if (!selectedCategories.contains(src.category)) continue;
            if (!src.baseDir.exists()) continue;

            try {
                scanRecursive(src.baseDir, src.baseDir, src.prefixInManifest, src.category, manifest, pathMap);
            } catch (IOException e) {
                return ZeroResult.fail(ZeroError.fromException(ZeroError.Code.IO_ERROR, COMP,
                        "Failed indexing sync category " + src.category, e));
            }
        }

        ZeroResult<SyncContracts.SyncManifest> validated = ZeroContractValidator.validateSyncManifest(manifest);
        if (validated.isFailure()) return ZeroResult.fail(validated.getError());

        return ZeroResult.ok(new BuiltManifestBundle(manifest, pathMap));
    }

    private static void scanRecursive(@NonNull File root,
                                      @NonNull File current,
                                      @NonNull String prefix,
                                      @NonNull SyncContracts.SyncCategory category,
                                      @NonNull SyncContracts.SyncManifest manifest,
                                      @NonNull Map<String, File> pathMap) throws IOException {
        File[] children = current.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (child.isDirectory()) {
                scanRecursive(root, child, prefix, category, manifest, pathMap);
                continue;
            }
            if (!child.isFile()) continue;

            String relFromRoot = root.toURI().relativize(child.toURI()).getPath().replace('\\', '/');
            String manifestPath = (prefix.isEmpty() ? relFromRoot : prefix + "/" + relFromRoot)
                    .replaceAll("/+", "/");
            if (manifestPath.startsWith("/")) manifestPath = manifestPath.substring(1);

            if (!ZeroArchiveSafety.isSafeRelativePath(manifestPath)) continue;
            if (ZeroArchiveSafety.isForbiddenCredentialPath(manifestPath)) continue;
            if (isDisallowedAuthFilename(child.getName())) continue;
            if (isSmallTextFile(child) && fileContainsRawAuthSecret(child)) continue;

            SyncContracts.SyncFileEntry entry = new SyncContracts.SyncFileEntry();
            entry.category = category;
            entry.relativePath = manifestPath;
            entry.sizeBytes = child.length();
            entry.modifiedAtEpochMs = child.lastModified();
            entry.binary = isBinaryFile(manifestPath);
            entry.sha256 = ZeroArchiveSafety.sha256File(child);

            manifest.entries.add(entry);
            pathMap.put(manifestPath, child);
        }
    }

    public static boolean isBinaryFile(@NonNull String relPath) {
        String lower = relPath.toLowerCase(Locale.ROOT);
        return !(lower.endsWith(".json")
                || lower.endsWith(".txt")
                || lower.endsWith(".cfg")
                || lower.endsWith(".toml")
                || lower.endsWith(".properties")
                || lower.endsWith(".yml")
                || lower.endsWith(".yaml")
                || lower.endsWith(".xml"));
    }

    private static boolean isDisallowedAuthFilename(@NonNull String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.equals("launcher_accounts.json")
                || lower.contains("msal")
                || lower.contains("oauth")
                || lower.endsWith(".cookie")
                || lower.endsWith(".cookies");
    }

    private static boolean isSmallTextFile(@NonNull File f) {
        return !isBinaryFile(f.getName()) && f.length() <= 512 * 1024;
    }

    private static boolean fileContainsRawAuthSecret(@NonNull File f) {
        try {
            String txt = net.kdt.pojavlaunch.zero.core.ZeroIo.readUtf8(f);
            return ZeroSecretRedactor.containsPotentialSecret(txt);
        } catch (Throwable ignored) {
            return false;
        }
    }

    @NonNull
    public static Set<SyncContracts.SyncCategory> defaultSafeCategories() {
        return EnumSet.of(
                SyncContracts.SyncCategory.LAUNCHER_SETTINGS,
                SyncContracts.SyncCategory.PROFILES,
                SyncContracts.SyncCategory.CONTROLS,
                SyncContracts.SyncCategory.CURSORS_AND_THEMES
        );
    }
}
