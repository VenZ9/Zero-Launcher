package net.kdt.pojavlaunch.zero.core;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Path-traversal defense, secret-path filtering, executable payload filtering,
 * and SHA-256 verification helpers shared across archive and transfer flows.
 */
public final class ZeroArchiveSafety {

    public static final long DEFAULT_MAX_ARCHIVE_BYTES = 512L * 1024L * 1024L;

    private static final Set<String> FORBIDDEN_EXECUTABLE_EXTENSIONS = new HashSet<>(Arrays.asList(
            ".dex", ".jar", ".class", ".so", ".apk", ".sh", ".bat", ".exe", ".dll",
            ".dylib", ".js", ".mjs", ".cjs", ".kt", ".kts", ".py"
    ));

    private ZeroArchiveSafety() {}

    public static boolean isSafeRelativePath(@Nullable String entryPath) {
        if (entryPath == null) return false;
        String normalized = entryPath.replace('\\', '/').trim();
        if (normalized.isEmpty()) return false;
        if (normalized.startsWith("/") || normalized.startsWith("~")) return false;
        if (normalized.length() >= 2 && Character.isLetter(normalized.charAt(0)) && normalized.charAt(1) == ':') {
            return false;
        }
        if (normalized.indexOf('\0') >= 0) return false;
        String[] parts = normalized.split("/");
        for (String part : parts) {
            if (part.isEmpty() || ".".equals(part) || "..".equals(part)) {
                return false;
            }
        }
        return true;
    }

    @NonNull
    public static ZeroResult<File> resolveSafeChild(@NonNull File baseDir, @Nullable String relativeEntry) {
        if (!isSafeRelativePath(relativeEntry)) {
            return ZeroResult.fail(
                    ZeroError.Code.PATH_TRAVERSAL,
                    "zero.security",
                    "Unsafe relative archive or sync path rejected",
                    relativeEntry
            );
        }
        try {
            File baseCanonical = baseDir.getCanonicalFile();
            File target = new File(baseCanonical, relativeEntry.replace('\\', '/')).getCanonicalFile();
            String basePath = baseCanonical.getPath();
            String targetPath = target.getPath();
            String expectedPrefix = basePath.endsWith(File.separator) ? basePath : basePath + File.separator;
            if (!targetPath.startsWith(expectedPrefix)) {
                return ZeroResult.fail(
                        ZeroError.Code.PATH_TRAVERSAL,
                        "zero.security",
                        "Canonical path escapes target root",
                        relativeEntry
                );
            }
            return ZeroResult.ok(target);
        } catch (IOException e) {
            return ZeroResult.fail(ZeroError.fromException(
                    ZeroError.Code.IO_ERROR,
                    "zero.security",
                    "Failed to canonicalize destination path",
                    e
            ));
        }
    }

    /**
     * Rejects known credential stores (e.g., Pojav/Zero account JSON directories)
     * from ever being packed into profiles or sync manifests.
     */
    public static boolean isForbiddenCredentialPath(@Nullable String relativePath) {
        if (relativePath == null) return true;
        String lower = relativePath.replace('\\', '/').toLowerCase(Locale.ROOT);
        return lower.equals("accounts")
                || lower.startsWith("accounts/")
                || lower.contains("/accounts/")
                || lower.endsWith("_accounts.json")
                || lower.contains("msalcache")
                || lower.contains("credentials")
                || lower.contains("oauth_token");
    }

    /**
     * Enforces Zero Extensions' declarative-only rule by blocking executable code files.
     */
    public static boolean isForbiddenExtensionPayload(@Nullable String relativePath) {
        if (relativePath == null) return true;
        String lower = relativePath.trim().toLowerCase(Locale.ROOT);
        for (String ext : FORBIDDEN_EXECUTABLE_EXTENSIONS) {
            if (lower.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }

    @NonNull
    public static String sha256Hex(@NonNull byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(bytes);
            return toHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    @NonNull
    public static String sha256Utf8(@NonNull String text) {
        return sha256Hex(text.getBytes(StandardCharsets.UTF_8));
    }

    @NonNull
    public static String sha256File(@NonNull File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                md.update(buf, 0, n);
            }
            return toHex(md.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    @NonNull
    private static String toHex(@NonNull byte[] digest) {
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            sb.append(String.format(Locale.ROOT, "%02x", b));
        }
        return sb.toString();
    }
}
