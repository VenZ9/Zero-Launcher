package net.kdt.pojavlaunch.zero.profiles;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.kdt.pojavlaunch.zero.core.ZeroArchiveSafety;
import net.kdt.pojavlaunch.zero.core.ZeroError;
import net.kdt.pojavlaunch.zero.core.ZeroId;
import net.kdt.pojavlaunch.zero.core.ZeroJsonEnvelope;
import net.kdt.pojavlaunch.zero.core.ZeroJsonMigrator;
import net.kdt.pojavlaunch.zero.core.ZeroOperationLog;
import net.kdt.pojavlaunch.zero.core.ZeroResult;
import net.kdt.pojavlaunch.zero.core.ZeroSecretRedactor;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Safe versioned {@code .zprofile} archive importer and exporter.
 * Enforces path-traversal rejection, checksum verification, zip-bomb limits,
 * lightweight vs. full selection semantics, and strict secret exclusion.
 */
public final class ZProfileArchiveService {

    public static final int MANIFEST_SCHEMA_VERSION = 1;
    public static final String CONTRACT_ARCHIVE_MANIFEST = "zero.profile.archive_manifest";
    public static final String FILE_EXTENSION = ".zprofile";
    private static final String ENTRY_MANIFEST = "manifest.json";
    private static final String ENTRY_PROFILE = "profile.json";
    private static final String ENTRY_FILES_PREFIX = "files/";
    private static final int MAX_ZIP_ENTRIES = 4096;
    private static final long MAX_LIGHTWEIGHT_SINGLE_FILE_BYTES = 2L * 1024L * 1024L;
    private static final String COMP = "zero.profiles.archive";
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    @Keep
    public enum ExportMode {
        LIGHTWEIGHT,
        FULL
    }

    @Keep
    public static final class ArchiveManifest {
        public int schemaVersion = MANIFEST_SCHEMA_VERSION;
        public ExportMode exportMode = ExportMode.LIGHTWEIGHT;
        public String profileId;
        public long createdAtEpochMs;
        public long totalPayloadBytes;
        public Map<String, String> fileSha256 = new LinkedHashMap<>();
    }

    public static final class ExportRequest {
        @NonNull public final ZeroProfileData.ProfileRecord profile;
        @NonNull public final ExportMode mode;
        @Nullable public final File sourceGameDir;
        @NonNull public final List<String> selectedRelativeFiles = new ArrayList<>();

        public ExportRequest(@NonNull ZeroProfileData.ProfileRecord profile,
                             @NonNull ExportMode mode,
                             @Nullable File sourceGameDir) {
            this.profile = profile;
            this.mode = mode;
            this.sourceGameDir = sourceGameDir;
        }
    }

    public static final class ImportResult {
        @NonNull public final ArchiveManifest manifest;
        @NonNull public final ZeroProfileData.ProfileRecord profile;
        @NonNull public final List<String> extractedRelativeFiles;

        public ImportResult(@NonNull ArchiveManifest manifest,
                            @NonNull ZeroProfileData.ProfileRecord profile,
                            @NonNull List<String> extractedRelativeFiles) {
            this.manifest = manifest;
            this.profile = profile;
            this.extractedRelativeFiles = extractedRelativeFiles;
        }
    }

    private ZProfileArchiveService() {}

    @NonNull
    public static ZeroResult<ArchiveManifest> exportArchive(@NonNull ExportRequest request,
                                                            @NonNull File outputArchiveFile) {
        ZeroProfileData.ProfileRecord cleanProfile = sanitizeForExport(request.profile);
        ZeroProfileValidator.ValidationReport validation =
                ZeroProfileValidator.validate(cleanProfile, null, null, false);
        if (validation.hasErrors()) {
            return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP,
                    "Cannot export invalid profile", validation.formatSummary());
        }

        Map<String, byte[]> filesToPack = new LinkedHashMap<>();
        long totalBytes = 0L;

        for (String rel : request.selectedRelativeFiles) {
            if (!ZeroArchiveSafety.isSafeRelativePath(rel)) {
                return ZeroResult.fail(ZeroError.Code.PATH_TRAVERSAL, COMP,
                        "Unsafe file path requested for export: " + rel);
            }
            if (ZeroArchiveSafety.isForbiddenCredentialPath(rel)) {
                return ZeroResult.fail(ZeroError.Code.SECRET_POLICY_VIOLATION, COMP,
                        "Authentication credential paths are forbidden in .zprofile exports: " + rel);
            }
            if (request.mode == ExportMode.LIGHTWEIGHT && isBinaryHeavyAsset(rel)) {
                // Lightweight exports carry references only, never heavy mod JARs/packs/worlds.
                continue;
            }
            if (request.sourceGameDir == null) continue;
            ZeroResult<File> resolved = ZeroArchiveSafety.resolveSafeChild(request.sourceGameDir, rel);
            if (resolved.isFailure()) return ZeroResult.fail(resolved.getError());
            File src = resolved.requireValue();
            if (!src.isFile()) continue;

            if (request.mode == ExportMode.LIGHTWEIGHT && src.length() > MAX_LIGHTWEIGHT_SINGLE_FILE_BYTES) {
                continue;
            }
            try {
                byte[] content = readBytesBounded(src, ZeroArchiveSafety.DEFAULT_MAX_ARCHIVE_BYTES - totalBytes);
                if (isTextConfigFile(rel)) {
                    String scrubbed = ZeroSecretRedactor.redact(new String(content, StandardCharsets.UTF_8));
                    content = scrubbed.getBytes(StandardCharsets.UTF_8);
                }
                totalBytes += content.length;
                if (totalBytes > ZeroArchiveSafety.DEFAULT_MAX_ARCHIVE_BYTES) {
                    return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP, "Export archive exceeds size limit");
                }
                filesToPack.put(rel.replace('\\', '/'), content);
            } catch (IOException e) {
                return ZeroResult.fail(ZeroError.fromException(ZeroError.Code.IO_ERROR, COMP,
                        "Failed reading asset for export: " + rel, e));
            }
        }

        byte[] profileBytes = wrapEnvelopeJson(
                ZeroProfileData.CONTRACT_TYPE, ZeroProfileData.SCHEMA_VERSION, cleanProfile)
                .getBytes(StandardCharsets.UTF_8);

        ArchiveManifest manifest = new ArchiveManifest();
        manifest.schemaVersion = MANIFEST_SCHEMA_VERSION;
        manifest.exportMode = request.mode;
        manifest.profileId = cleanProfile.profileId;
        manifest.createdAtEpochMs = System.currentTimeMillis();
        manifest.totalPayloadBytes = totalBytes + profileBytes.length;
        manifest.fileSha256.put(ENTRY_PROFILE, ZeroArchiveSafety.sha256Hex(profileBytes));
        for (Map.Entry<String, byte[]> entry : filesToPack.entrySet()) {
            manifest.fileSha256.put(ENTRY_FILES_PREFIX + entry.getKey(), ZeroArchiveSafety.sha256Hex(entry.getValue()));
        }

        byte[] manifestBytes = wrapEnvelopeJson(
                CONTRACT_ARCHIVE_MANIFEST, MANIFEST_SCHEMA_VERSION, manifest)
                .getBytes(StandardCharsets.UTF_8);

        File parent = outputArchiveFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory()) {
            return ZeroResult.fail(ZeroError.Code.IO_ERROR, COMP, "Cannot create archive directory");
        }
        File tmpFile = new File(parent, outputArchiveFile.getName() + ".tmp");
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(tmpFile))) {
            writeZipEntry(zos, ENTRY_MANIFEST, manifestBytes);
            writeZipEntry(zos, ENTRY_PROFILE, profileBytes);
            for (Map.Entry<String, byte[]> entry : filesToPack.entrySet()) {
                writeZipEntry(zos, ENTRY_FILES_PREFIX + entry.getKey(), entry.getValue());
            }
        } catch (IOException e) {
            //noinspection ResultOfMethodCallIgnored
            tmpFile.delete();
            return ZeroResult.fail(ZeroError.fromException(ZeroError.Code.IO_ERROR, COMP,
                    "Failed writing .zprofile archive", e));
        }
        if (outputArchiveFile.exists() && !outputArchiveFile.delete()) {
            //noinspection ResultOfMethodCallIgnored
            tmpFile.delete();
            return ZeroResult.fail(ZeroError.Code.IO_ERROR, COMP, "Cannot overwrite existing output archive");
        }
        if (!tmpFile.renameTo(outputArchiveFile)) {
            //noinspection ResultOfMethodCallIgnored
            tmpFile.delete();
            return ZeroResult.fail(ZeroError.Code.IO_ERROR, COMP, "Failed finalizing output archive");
        }
        ZeroOperationLog.global().info(COMP, "export",
                "Exported " + request.mode.name() + " .zprofile for " + cleanProfile.profileId);
        return ZeroResult.ok(manifest);
    }

    @NonNull
    public static ZeroResult<ImportResult> importArchive(@NonNull File archiveFile,
                                                         @NonNull File extractTargetDir,
                                                         @Nullable ZeroJsonMigrator profileMigrator) {
        if (!archiveFile.isFile()) {
            return ZeroResult.fail(ZeroError.Code.NOT_FOUND, COMP, "Archive does not exist");
        }
        try (FileInputStream fis = new FileInputStream(archiveFile)) {
            return importArchiveStream(fis, extractTargetDir, profileMigrator);
        } catch (IOException e) {
            return ZeroResult.fail(ZeroError.fromException(ZeroError.Code.IO_ERROR, COMP,
                    "Failed opening .zprofile archive", e));
        }
    }

    @NonNull
    public static ZeroResult<ImportResult> importArchiveStream(@NonNull InputStream inputStream,
                                                               @NonNull File extractTargetDir,
                                                               @Nullable ZeroJsonMigrator profileMigrator) {
        ArchiveManifest manifest = null;
        ZeroProfileData.ProfileRecord profile = null;
        Map<String, String> extractedInMemChecksums = new LinkedHashMap<>();
        List<String> extractedRelativeFiles = new ArrayList<>();

        int entriesSeen = 0;
        long bytesReadTotal = 0L;

        // Stage payload files next to the target and only move them in after the
        // manifest, every checksum, the unlisted-file check and the profile
        // validator have all passed. Writing straight to extractTargetDir left
        // unverified files on disk whenever an import failed halfway.
        File absoluteTarget = extractTargetDir.getAbsoluteFile();
        File stagingDir = new File(absoluteTarget.getParentFile(),
                "." + absoluteTarget.getName() + ".staging-" + System.nanoTime());

        try {
            try (ZipInputStream zis = new ZipInputStream(inputStream)) {
                ZipEntry entry;
                while ((entry = zis.getNextEntry()) != null) {
                    entriesSeen++;
                    if (entriesSeen > MAX_ZIP_ENTRIES) {
                        return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP, "Archive entry count exceeds safety limit");
                    }
                    if (entry.isDirectory()) {
                        zis.closeEntry();
                        continue;
                    }

                    String name = entry.getName().replace('\\', '/');
                    if (!ZeroArchiveSafety.isSafeRelativePath(name)) {
                        return ZeroResult.fail(ZeroError.Code.PATH_TRAVERSAL, COMP,
                                "Malformed or traversal zip entry rejected", name);
                    }
                    if (ZeroArchiveSafety.isForbiddenCredentialPath(name)) {
                        return ZeroResult.fail(ZeroError.Code.SECRET_POLICY_VIOLATION, COMP,
                                "Credential archive entry forbidden", name);
                    }

                    long remainingBudget = ZeroArchiveSafety.DEFAULT_MAX_ARCHIVE_BYTES - bytesReadTotal;
                    byte[] content = readEntryBounded(zis, remainingBudget);
                    bytesReadTotal += content.length;
                    zis.closeEntry();

                    if (ENTRY_MANIFEST.equals(name)) {
                        ZeroResult<ArchiveManifest> mRes = parseManifest(new String(content, StandardCharsets.UTF_8));
                        if (mRes.isFailure()) return ZeroResult.fail(mRes.getError());
                        manifest = mRes.requireValue();
                    } else if (ENTRY_PROFILE.equals(name)) {
                        ZeroResult<ZeroProfileData.ProfileRecord> pRes = parseProfile(
                                new String(content, StandardCharsets.UTF_8),
                                profileMigrator != null ? profileMigrator : ZeroProfileManager.createDefaultMigrator());
                        if (pRes.isFailure()) return ZeroResult.fail(pRes.getError());
                        profile = pRes.requireValue();
                        extractedInMemChecksums.put(ENTRY_PROFILE, ZeroArchiveSafety.sha256Hex(content));
                    } else if (name.startsWith(ENTRY_FILES_PREFIX)) {
                        String rel = name.substring(ENTRY_FILES_PREFIX.length());
                        if (!ZeroArchiveSafety.isSafeRelativePath(rel) || ZeroArchiveSafety.isForbiddenCredentialPath(rel)) {
                            return ZeroResult.fail(ZeroError.Code.PATH_TRAVERSAL, COMP,
                                    "Unsafe payload path inside archive", name);
                        }
                        ZeroResult<File> destRes = ZeroArchiveSafety.resolveSafeChild(stagingDir, rel);
                        if (destRes.isFailure()) return ZeroResult.fail(destRes.getError());
                        File dest = destRes.requireValue();
                        File parent = dest.getParentFile();
                        if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory()) {
                            return ZeroResult.fail(ZeroError.Code.IO_ERROR, COMP, "Failed creating extract directory");
                        }
                        try (OutputStream out = new FileOutputStream(dest)) {
                            out.write(content);
                        }
                        extractedInMemChecksums.put(name, ZeroArchiveSafety.sha256Hex(content));
                        extractedRelativeFiles.add(rel);
                    } else {
                        return ZeroResult.fail(ZeroError.Code.MALFORMED_DATA, COMP,
                                "Unexpected entry in .zprofile archive", name);
                    }
                }
            } catch (IOException e) {
                return ZeroResult.fail(ZeroError.fromException(ZeroError.Code.MALFORMED_DATA, COMP,
                        "Malformed .zprofile archive", e));
            }

            if (manifest == null || profile == null) {
                return ZeroResult.fail(ZeroError.Code.MALFORMED_DATA, COMP,
                        "Archive missing required manifest.json or profile.json");
            }
            if (manifest.schemaVersion <= 0 || manifest.schemaVersion > MANIFEST_SCHEMA_VERSION) {
                return ZeroResult.fail(ZeroError.Code.UNSUPPORTED_SCHEMA_VERSION, COMP,
                        "Unsupported .zprofile manifest schemaVersion: " + manifest.schemaVersion);
            }
            if (manifest.fileSha256 != null) {
                for (Map.Entry<String, String> expected : manifest.fileSha256.entrySet()) {
                    String actual = extractedInMemChecksums.get(expected.getKey());
                    if (actual == null || !actual.equalsIgnoreCase(expected.getValue())) {
                        return ZeroResult.fail(ZeroError.Code.CORRUPT_CHECKSUM, COMP,
                                "Checksum verification failed for archive entry: " + expected.getKey());
                    }
                }
            }

            ZeroProfileValidator.ValidationReport validation =
                    ZeroProfileValidator.validate(profile, null, null, false);
            if (validation.hasErrors()) {
                return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP,
                        "Imported profile failed validation", validation.formatSummary());
            }

            ZeroOperationLog.global().info(COMP, "import", "Imported .zprofile for " + profile.profileId);
            // Everything validated: publish the staged payload into the target.
            if (!absoluteTarget.exists() && !absoluteTarget.mkdirs() && !absoluteTarget.isDirectory()) {
                return ZeroResult.fail(ZeroError.Code.IO_ERROR, COMP, "Failed creating extract directory");
            }
            for (String rel : extractedRelativeFiles) {
                ZeroResult<File> srcRes = ZeroArchiveSafety.resolveSafeChild(stagingDir, rel);
                ZeroResult<File> dstRes = ZeroArchiveSafety.resolveSafeChild(absoluteTarget, rel);
                if (srcRes.isFailure()) return ZeroResult.fail(srcRes.getError());
                if (dstRes.isFailure()) return ZeroResult.fail(dstRes.getError());
                File src = srcRes.requireValue();
                File dst = dstRes.requireValue();
                File parent = dst.getParentFile();
                if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory()) {
                    return ZeroResult.fail(ZeroError.Code.IO_ERROR, COMP, "Failed creating extract directory");
                }
                if (!src.renameTo(dst)) {
                    try {
                        java.nio.file.Files.move(src.toPath(), dst.toPath(),
                                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    } catch (IOException moveError) {
                        return ZeroResult.fail(ZeroError.fromException(ZeroError.Code.IO_ERROR, COMP,
                                "Failed publishing extracted profile file", moveError));
                    }
                }
            }
            return ZeroResult.ok(new ImportResult(manifest, profile, extractedRelativeFiles));
        } finally {
            deleteRecursively(stagingDir);
        }
    }

    /** Best-effort recursive delete used to clean the import staging directory. */
    private static void deleteRecursively(@Nullable File file) {
        if (file == null || !file.exists()) return;
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) deleteRecursively(child);
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    @NonNull
    public static ZeroProfileData.ProfileRecord sanitizeForExport(@NonNull ZeroProfileData.ProfileRecord source) {
        ZeroProfileData.ProfileRecord copy = source.deepCopy();
        if (copy.jvmArgs != null) copy.jvmArgs = ZeroSecretRedactor.redact(copy.jvmArgs);
        if (copy.description != null) copy.description = ZeroSecretRedactor.redact(copy.description);
        if (copy.launcherSettings != null) {
            for (Map.Entry<String, String> e : copy.launcherSettings.entrySet()) {
                e.setValue(ZeroSecretRedactor.redactMetadataValue(e.getKey(), e.getValue()));
            }
        }
        copy.linkedInstanceKey = null; // Exported archives never assert ownership of a local instance UUID.
        return copy;
    }

    @NonNull
    private static ZeroResult<ArchiveManifest> parseManifest(@NonNull String rawJson) {
        try {
            JsonObject obj = JsonParser.parseString(rawJson).getAsJsonObject();
            JsonObject payload = obj.has("payload") && obj.get("payload").isJsonObject()
                    ? obj.getAsJsonObject("payload") : obj;
            ArchiveManifest m = GSON.fromJson(payload, ArchiveManifest.class);
            if (m == null) {
                return ZeroResult.fail(ZeroError.Code.MALFORMED_DATA, COMP, "Archive manifest is null");
            }
            return ZeroResult.ok(m);
        } catch (Throwable t) {
            return ZeroResult.fail(ZeroError.fromException(ZeroError.Code.MALFORMED_DATA, COMP,
                    "Corrupted archive manifest.json", t));
        }
    }

    @NonNull
    private static ZeroResult<ZeroProfileData.ProfileRecord> parseProfile(@NonNull String rawJson,
                                                                          @NonNull ZeroJsonMigrator migrator) {
        try {
            JsonElement el = JsonParser.parseString(rawJson);
            if (!el.isJsonObject()) {
                return ZeroResult.fail(ZeroError.Code.MALFORMED_DATA, COMP, "profile.json root is not an object");
            }
            JsonObject root = el.getAsJsonObject();
            int version = root.has("schemaVersion") && root.get("schemaVersion").isJsonPrimitive()
                    ? root.get("schemaVersion").getAsInt() : 0;
            JsonObject payload = root.has("payload") && root.get("payload").isJsonObject()
                    ? root.getAsJsonObject("payload") : root;
            if (version == 0 && payload.has("schemaVersion") && payload.get("schemaVersion").isJsonPrimitive()) {
                version = payload.get("schemaVersion").getAsInt();
            }
            if (version > ZeroProfileData.SCHEMA_VERSION) {
                return ZeroResult.fail(ZeroError.Code.UNSUPPORTED_SCHEMA_VERSION, COMP,
                        "Unsupported profile.json schemaVersion: " + version);
            }
            if (version < ZeroProfileData.SCHEMA_VERSION) {
                ZeroResult<JsonObject> migrated = migrator.migrateToTarget(
                        ZeroProfileData.CONTRACT_TYPE, version, ZeroProfileData.SCHEMA_VERSION, payload);
                if (migrated.isFailure()) return ZeroResult.fail(migrated.getError());
                payload = migrated.requireValue();
            }
            ZeroProfileData.ProfileRecord record = GSON.fromJson(payload, ZeroProfileData.ProfileRecord.class);
            if (record == null) {
                return ZeroResult.fail(ZeroError.Code.MALFORMED_DATA, COMP, "Parsed profile.json is null");
            }
            return ZeroResult.ok(record);
        } catch (Throwable t) {
            return ZeroResult.fail(ZeroError.fromException(ZeroError.Code.MALFORMED_DATA, COMP,
                    "Corrupted archive profile.json", t));
        }
    }

    @NonNull
    private static String wrapEnvelopeJson(@NonNull String type, int version, @NonNull Object payload) {
        JsonElement tree = GSON.toJsonTree(payload);
        return GSON.toJson(new ZeroJsonEnvelope(type, version, System.currentTimeMillis(), tree));
    }

    private static void writeZipEntry(@NonNull ZipOutputStream zos,
                                      @NonNull String name,
                                      @NonNull byte[] content) throws IOException {
        ZipEntry e = new ZipEntry(name);
        e.setSize(content.length);
        zos.putNextEntry(e);
        zos.write(content);
        zos.closeEntry();
    }

    @NonNull
    private static byte[] readBytesBounded(@NonNull File file, long maxBytes) throws IOException {
        if (file.length() > maxBytes) {
            throw new IOException("File exceeds archive budget: " + file.getName());
        }
        try (InputStream in = new FileInputStream(file)) {
            return readEntryBounded(in, maxBytes);
        }
    }

    @NonNull
    private static byte[] readEntryBounded(@NonNull InputStream in, long maxBytes) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        long total = 0L;
        while ((n = in.read(buf)) != -1) {
            total += n;
            if (total > maxBytes) {
                throw new IOException("Archive stream exceeded size limit (" + maxBytes + " bytes)");
            }
            bos.write(buf, 0, n);
        }
        return bos.toByteArray();
    }

    private static boolean isBinaryHeavyAsset(@NonNull String relPath) {
        String lower = relPath.toLowerCase(Locale.ROOT);
        return lower.startsWith("mods/")
                || lower.startsWith("resourcepacks/")
                || lower.startsWith("shaderpacks/")
                || lower.startsWith("saves/")
                || lower.endsWith(".jar")
                || lower.endsWith(".zip");
    }

    private static boolean isTextConfigFile(@NonNull String relPath) {
        String lower = relPath.toLowerCase(Locale.ROOT);
        return lower.endsWith(".txt")
                || lower.endsWith(".json")
                || lower.endsWith(".toml")
                || lower.endsWith(".cfg")
                || lower.endsWith(".properties");
    }
}
