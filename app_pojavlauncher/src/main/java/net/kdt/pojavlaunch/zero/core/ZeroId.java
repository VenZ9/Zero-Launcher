package net.kdt.pojavlaunch.zero.core;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Locale;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Stable identifier generators, canonical slug sanitizers, and semantic version
 * helpers shared across Zero Profiles, Sync, Diagnostics, and Extensions.
 */
public final class ZeroId {

    private static final Pattern SAFE_SLUG_PATTERN = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,79}$");
    private static final Pattern EXTENSION_ID_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9._-]{2,63}$");
    private static final Pattern SHA256_PATTERN = Pattern.compile("^[0-9a-fA-F]{64}$");
    private static final Pattern SEMVER_PATTERN = Pattern.compile("^(\\d+)\\.(\\d+)\\.(\\d+)(?:-([A-Za-z0-9.-]+))?$");

    private ZeroId() {}

    @NonNull
    public static String newUuid() {
        return UUID.randomUUID().toString();
    }

    @NonNull
    public static String newRevisionId() {
        return "rev_" + UUID.randomUUID().toString().replace("-", "");
    }

    @NonNull
    public static String newSyncId() {
        return "sync_" + UUID.randomUUID().toString().replace("-", "");
    }

    @NonNull
    public static String newSessionId() {
        return "sess_" + UUID.randomUUID().toString().replace("-", "");
    }

    @NonNull
    public static String newReportId() {
        return "rep_" + UUID.randomUUID().toString().replace("-", "");
    }

    @NonNull
    public static String newConflictId() {
        return "conf_" + UUID.randomUUID().toString().replace("-", "");
    }

    @NonNull
    public static String newEventId() {
        return "evt_" + UUID.randomUUID().toString().replace("-", "");
    }

    /**
     * Converts an arbitrary user/profile key into a filesystem-safe slug without changing
     * valid simple identifiers. Never yields empty or "." / "..".
     */
    @NonNull
    public static String sanitizeSlug(@Nullable String raw, @NonNull String fallback) {
        if (raw == null) return fallback;
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return fallback;
        String cleaned = trimmed.replaceAll("[^A-Za-z0-9._-]", "_");
        while (cleaned.contains("..")) {
            cleaned = cleaned.replace("..", "_");
        }
        while (!cleaned.isEmpty() && !Character.isLetterOrDigit(cleaned.charAt(0))) {
            cleaned = cleaned.substring(1);
        }
        if (cleaned.length() > 80) {
            cleaned = cleaned.substring(0, 80);
        }
        if (cleaned.isEmpty() || !isSafeIdentifier(cleaned)) {
            return fallback;
        }
        return cleaned;
    }

    public static boolean isSafeIdentifier(@Nullable String value) {
        if (value == null || ".".equals(value) || "..".equals(value)) return false;
        return SAFE_SLUG_PATTERN.matcher(value).matches() && !value.contains("..");
    }

    public static boolean isValidExtensionId(@Nullable String extensionId) {
        if (extensionId == null || "..".equals(extensionId) || extensionId.contains("..")) {
            return false;
        }
        return EXTENSION_ID_PATTERN.matcher(extensionId).matches();
    }

    public static boolean isValidSha256(@Nullable String hex) {
        return hex != null && SHA256_PATTERN.matcher(hex).matches();
    }

    public static boolean isValidSemVer(@Nullable String version) {
        return version != null && SEMVER_PATTERN.matcher(version.trim()).matches();
    }

    /**
     * Compares strict major.minor.patch versions (with optional pre-release treated
     * as lower precedence than a plain release with identical numeric tuple).
     */
    public static int compareSemVer(@NonNull String a, @NonNull String b) {
        Matcher ma = SEMVER_PATTERN.matcher(a.trim());
        Matcher mb = SEMVER_PATTERN.matcher(b.trim());
        if (!ma.matches() || !mb.matches()) {
            throw new IllegalArgumentException("Invalid SemVer string: " + (!ma.matches() ? a : b));
        }
        for (int i = 1; i <= 3; i++) {
            int va = Integer.parseInt(ma.group(i));
            int vb = Integer.parseInt(mb.group(i));
            if (va != vb) return Integer.compare(va, vb);
        }
        String pa = ma.group(4);
        String pb = mb.group(4);
        if (pa == null && pb == null) return 0;
        if (pa == null) return 1;
        if (pb == null) return -1;
        return pa.toLowerCase(Locale.ROOT).compareTo(pb.toLowerCase(Locale.ROOT));
    }
}
