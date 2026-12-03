package net.kdt.pojavlaunch.zero.extensions;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import net.kdt.pojavlaunch.zero.core.ZeroArchiveSafety;
import net.kdt.pojavlaunch.zero.core.ZeroError;
import net.kdt.pojavlaunch.zero.core.ZeroId;
import net.kdt.pojavlaunch.zero.core.ZeroResult;
import net.kdt.pojavlaunch.zero.core.contracts.ExtensionContracts;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Validates, packs, and unpacks declarative {@code .zex} packages.
 * Rejects path traversal, executable payloads (.dex/.jar/.so/.sh/.js/etc.),
 * tampered digests, and invalid cryptographic signatures.
 */
public final class ZexPackageService {

    private static final String COMP = "zero.extensions.package";
    public static final String ENTRY_MANIFEST = "manifest.json";
    private static final int MAX_ENTRIES = 512;
    private static final long MAX_UNCOMPRESSED_BYTES = 32L * 1024L * 1024L;
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static final Set<String> ALLOWED_ASSET_EXTENSIONS = new HashSet<>(Arrays.asList(
            ".json", ".txt", ".png", ".webp", ".jpg", ".jpeg", ".xml"
    ));

    public static final class TrustedKeyStore {
        private final Map<String, PublicKey> keysById = new HashMap<>();

        public void registerX509PublicKey(@NonNull String keyId,
                                           @NonNull String algorithm,
                                           @NonNull byte[] encodedX509) throws Exception {
            KeyFactory kf = KeyFactory.getInstance(algorithm);
            keysById.put(keyId, kf.generatePublic(new X509EncodedKeySpec(encodedX509)));
        }

        @Nullable
        public PublicKey findKey(@Nullable String keyId) {
            return keyId == null ? null : keysById.get(keyId);
        }
    }

    public static final class ValidatedPackage {
        @NonNull public final ZeroExtensionModels.ZexManifest manifest;
        @NonNull public final ZeroExtensionModels.TrustStatus trustStatus;
        @NonNull public final String packageSha256;
        public final long totalBytes;

        ValidatedPackage(@NonNull ZeroExtensionModels.ZexManifest manifest,
                         @NonNull ZeroExtensionModels.TrustStatus trustStatus,
                         @NonNull String packageSha256,
                         long totalBytes) {
            this.manifest = manifest;
            this.trustStatus = trustStatus;
            this.packageSha256 = packageSha256;
            this.totalBytes = totalBytes;
        }
    }

    private ZexPackageService() {}

    @NonNull
    public static ZeroResult<Void> buildPackage(@NonNull ZeroExtensionModels.ZexManifest manifest,
                                                @NonNull Map<String, byte[]> assetFiles,
                                                @NonNull File outputZexFile) {
        ZeroExtensionModels.ZexManifest copy = copyManifest(manifest);
        copy.fileSha256.clear();
        for (Map.Entry<String, byte[]> e : assetFiles.entrySet()) {
            String rel = e.getKey().replace('\\', '/');
            if (!isAllowedAssetPath(rel)) {
                return ZeroResult.fail(ZeroError.Code.SECURITY_VIOLATION, COMP,
                        "Disallowed asset or executable entry in .zex: " + rel);
            }
            copy.fileSha256.put(rel, ZeroArchiveSafety.sha256Hex(e.getValue()));
        }
        ZeroResult<Void> mValid = validateManifestStructure(copy);
        if (mValid.isFailure()) return mValid;

        File parent = outputZexFile.getParentFile();
        if (parent != null && !parent.exists()) //noinspection ResultOfMethodCallIgnored
            parent.mkdirs();

        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(outputZexFile))) {
            writeEntry(zos, ENTRY_MANIFEST, GSON.toJson(copy).getBytes(StandardCharsets.UTF_8));
            for (Map.Entry<String, byte[]> e : assetFiles.entrySet()) {
                writeEntry(zos, e.getKey().replace('\\', '/'), e.getValue());
            }
        } catch (IOException e) {
            return ZeroResult.fail(ZeroError.fromException(ZeroError.Code.IO_ERROR, COMP,
                    "Failed writing .zex package", e));
        }
        return ZeroResult.ok(null);
    }

    @NonNull
    public static ZeroResult<ValidatedPackage> unpackAndVerify(@NonNull File zexFile,
                                                               @NonNull File targetExtractDir,
                                                               @Nullable TrustedKeyStore trustedKeys) {
        if (!zexFile.isFile()) {
            return ZeroResult.fail(ZeroError.Code.NOT_FOUND, COMP, ".zex package not found");
        }
        String packageSha;
        try {
            packageSha = ZeroArchiveSafety.sha256File(zexFile);
        } catch (IOException e) {
            return ZeroResult.fail(ZeroError.fromException(ZeroError.Code.IO_ERROR, COMP,
                    "Failed hashing .zex package", e));
        }

        try (FileInputStream fis = new FileInputStream(zexFile)) {
            return unpackAndVerifyStream(fis, packageSha, targetExtractDir, trustedKeys);
        } catch (IOException e) {
            return ZeroResult.fail(ZeroError.fromException(ZeroError.Code.IO_ERROR, COMP,
                    "Failed opening .zex package", e));
        }
    }

    @NonNull
    public static ZeroResult<ValidatedPackage> unpackAndVerifyStream(@NonNull InputStream input,
                                                                     @NonNull String packageSha256,
                                                                     @NonNull File targetExtractDir,
                                                                     @Nullable TrustedKeyStore trustedKeys) {
        ZeroExtensionModels.ZexManifest manifest = null;
        Map<String, String> extractedHashes = new LinkedHashMap<>();
        long totalBytes = 0L;
        int entryCount = 0;

        try (ZipInputStream zis = new ZipInputStream(input)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                entryCount++;
                if (entryCount > MAX_ENTRIES) {
                    return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP, "Archive exceeds max entry limit");
                }
                if (entry.isDirectory()) {
                    zis.closeEntry();
                    continue;
                }
                String name = entry.getName().replace('\\', '/');
                if (!ZeroArchiveSafety.isSafeRelativePath(name)) {
                    return ZeroResult.fail(ZeroError.Code.PATH_TRAVERSAL, COMP,
                            "Unsafe .zex archive path rejected", name);
                }
                if (!isAllowedAssetPath(name)) {
                    return ZeroResult.fail(ZeroError.Code.SECURITY_VIOLATION, COMP,
                            "Disallowed executable or unknown file type in .zex package", name);
                }

                byte[] bytes = readBounded(zis, MAX_UNCOMPRESSED_BYTES - totalBytes);
                totalBytes += bytes.length;
                zis.closeEntry();

                if (ENTRY_MANIFEST.equals(name)) {
                    try {
                        manifest = GSON.fromJson(new String(bytes, StandardCharsets.UTF_8),
                                ZeroExtensionModels.ZexManifest.class);
                    } catch (Throwable t) {
                        return ZeroResult.fail(ZeroError.fromException(ZeroError.Code.MALFORMED_DATA, COMP,
                                "Malformed manifest.json inside .zex", t));
                    }
                } else {
                    ZeroResult<File> dstRes = ZeroArchiveSafety.resolveSafeChild(targetExtractDir, name);
                    if (dstRes.isFailure()) return ZeroResult.fail(dstRes.getError());
                    File dst = dstRes.requireValue();
                    if (dst.getParentFile() != null && !dst.getParentFile().exists()) //noinspection ResultOfMethodCallIgnored
                        dst.getParentFile().mkdirs();
                    try (FileOutputStream fos = new FileOutputStream(dst)) {
                        fos.write(bytes);
                    }
                    extractedHashes.put(name, ZeroArchiveSafety.sha256Hex(bytes));
                }
            }
        } catch (IOException e) {
            return ZeroResult.fail(ZeroError.fromException(ZeroError.Code.MALFORMED_DATA, COMP,
                    "Failed reading .zex zip stream", e));
        }

        if (manifest == null) {
            return ZeroResult.fail(ZeroError.Code.MALFORMED_DATA, COMP, ".zex missing manifest.json");
        }
        ZeroResult<Void> validManifest = validateManifestStructure(manifest);
        if (validManifest.isFailure()) return ZeroResult.fail(validManifest.getError());

        // Entrypoint must actually be extracted inside archive!
        if (!extractedHashes.containsKey(manifest.entrypoint.replace('\\', '/'))) {
            return ZeroResult.fail(ZeroError.Code.MALFORMED_DATA, COMP,
                    "Declared entrypoint missing from .zex archive: " + manifest.entrypoint);
        }

        // Verify SHA-256 of every declared file (tamper check)
        if (manifest.fileSha256 == null || manifest.fileSha256.isEmpty()) {
            return ZeroResult.fail(ZeroError.Code.CORRUPT_CHECKSUM, COMP,
                    "manifest.json must declare fileSha256 digests");
        }
        for (Map.Entry<String, String> exp : manifest.fileSha256.entrySet()) {
            String actual = extractedHashes.get(exp.getKey());
            if (actual == null || !actual.equalsIgnoreCase(exp.getValue())) {
                return ZeroResult.fail(ZeroError.Code.CORRUPT_CHECKSUM, COMP,
                        "Package integrity check failed for entry: " + exp.getKey());
            }
        }

        ZeroExtensionModels.TrustStatus trust = verifySignature(manifest, trustedKeys);
        if (trust == ZeroExtensionModels.TrustStatus.INVALID_SIGNATURE) {
            return ZeroResult.fail(ZeroError.Code.SECURITY_VIOLATION, COMP,
                    "Cryptographic signature invalid — refusing tampered extension");
        }

        return ZeroResult.ok(new ValidatedPackage(manifest, trust, packageSha256, totalBytes));
    }

    @NonNull
    public static ZeroResult<Void> validateManifestStructure(@Nullable ZeroExtensionModels.ZexManifest m) {
        if (m == null) {
            return ZeroResult.fail(ZeroError.Code.MALFORMED_DATA, COMP, "Manifest is null");
        }
        if (m.schemaVersion <= 0 || m.schemaVersion > ZeroExtensionModels.MANIFEST_SCHEMA_VERSION) {
            return ZeroResult.fail(ZeroError.Code.UNSUPPORTED_SCHEMA_VERSION, COMP,
                    "Unsupported .zex manifest schemaVersion: " + m.schemaVersion);
        }
        if (!ZeroId.isValidExtensionId(m.extensionId)) {
            return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP, "Invalid extensionId");
        }
        if (isBlank(m.name) || isBlank(m.developer) || !ZeroId.isValidSemVer(m.version)) {
            return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP,
                    "Extension requires non-empty name, developer, and SemVer version");
        }
        if (m.type == null) {
            return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP, "Declarative ExtensionType required");
        }
        if (!isAllowedAssetPath(m.entrypoint)) {
            return ZeroResult.fail(ZeroError.Code.SECURITY_VIOLATION, COMP,
                    "Unsafe or non-declarative entrypoint: " + m.entrypoint);
        }
        if (m.minLauncherVersionCode > m.maxLauncherVersionCode
                || m.minExtensionApiVersion > m.maxExtensionApiVersion) {
            return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP, "Invalid compatibility version bounds");
        }
        if (m.permissions != null) {
            for (ExtensionContracts.ExtensionPermission p : m.permissions) {
                if (p == null) {
                    return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP, "Null permission entry");
                }
            }
        }
        return ZeroResult.ok(null);
    }

    /**
     * Canonical digest string signed over canonical manifest metadata + per-file SHA-256 map.
     */
    @NonNull
    public static byte[] canonicalSigningPayload(@NonNull ZeroExtensionModels.ZexManifest m) {
        StringBuilder sb = new StringBuilder();
        sb.append(m.extensionId).append('|')
                .append(m.version).append('|')
                .append(m.developer).append('|')
                .append(m.type != null ? m.type.name() : "").append('|');
        if (m.fileSha256 != null) {
            java.util.List<String> keys = new java.util.ArrayList<>(m.fileSha256.keySet());
            Collections.sort(keys);
            for (String k : keys) {
                sb.append(k).append('=').append(m.fileSha256.get(k)).append(';');
            }
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    @NonNull
    private static ZeroExtensionModels.TrustStatus verifySignature(@NonNull ZeroExtensionModels.ZexManifest m,
                                                                   @Nullable TrustedKeyStore keyStore) {
        if (m.signatureBase64 == null || m.signatureBase64.trim().isEmpty()) {
            return ZeroExtensionModels.TrustStatus.UNVERIFIED_CHECKSUM_ONLY;
        }
        if (keyStore == null || m.signerKeyId == null) {
            return ZeroExtensionModels.TrustStatus.UNVERIFIED_CHECKSUM_ONLY;
        }
        PublicKey key = keyStore.findKey(m.signerKeyId);
        if (key == null) {
            return ZeroExtensionModels.TrustStatus.UNVERIFIED_CHECKSUM_ONLY;
        }
        try {
            String algo = (m.signatureAlgorithm == null || m.signatureAlgorithm.trim().isEmpty())
                    ? "SHA256withECDSA" : m.signatureAlgorithm.trim();
            Signature sig = Signature.getInstance(algo);
            sig.initVerify(key);
            sig.update(canonicalSigningPayload(m));
            byte[] sigBytes = androidSafeBase64Decode(m.signatureBase64.trim());
            return sig.verify(sigBytes)
                    ? ZeroExtensionModels.TrustStatus.VERIFIED_SIGNATURE
                    : ZeroExtensionModels.TrustStatus.INVALID_SIGNATURE;
        } catch (Throwable t) {
            return ZeroExtensionModels.TrustStatus.INVALID_SIGNATURE;
        }
    }

    public static boolean isAllowedAssetPath(@Nullable String relPath) {
        if (!ZeroArchiveSafety.isSafeRelativePath(relPath)) return false;
        if (ZeroArchiveSafety.isForbiddenExtensionPayload(relPath)) return false;
        String lower = relPath.trim().toLowerCase(Locale.ROOT);
        for (String ext : ALLOWED_ASSET_EXTENSIONS) {
            if (lower.endsWith(ext)) return true;
        }
        return false;
    }

    @NonNull
    private static ZeroExtensionModels.ZexManifest copyManifest(@NonNull ZeroExtensionModels.ZexManifest src) {
        return GSON.fromJson(GSON.toJson(src), ZeroExtensionModels.ZexManifest.class);
    }

    private static void writeEntry(@NonNull ZipOutputStream zos, @NonNull String name, @NonNull byte[] data) throws IOException {
        ZipEntry e = new ZipEntry(name);
        e.setSize(data.length);
        zos.putNextEntry(e);
        zos.write(data);
        zos.closeEntry();
    }

    @NonNull
    private static byte[] readBounded(@NonNull InputStream in, long maxBytes) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        long total = 0L;
        while ((n = in.read(buf)) != -1) {
            total += n;
            if (total > maxBytes) throw new IOException("Extension package exceeds uncompressed size quota");
            bos.write(buf, 0, n);
        }
        return bos.toByteArray();
    }

    @NonNull
    private static byte[] androidSafeBase64Decode(@NonNull String s) {
        return net.kdt.pojavlaunch.zero.core.ZeroBase64.decode(s);
    }

    private static boolean isBlank(@Nullable String s) {
        return s == null || s.trim().isEmpty();
    }
}
