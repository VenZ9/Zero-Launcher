package net.kdt.pojavlaunch.zero.core;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic scrubber that removes authentication tokens, session secrets,
 * API keys, and sensitive local account paths from logs, diagnostics, and reports.
 */
public final class ZeroSecretRedactor {

    public static final String REDACTED_TOKEN = "[REDACTED_SECRET]";
    public static final String REDACTED_PATH = "[REDACTED_PATH]";

    private static final Pattern JSON_SECRET_FIELD = Pattern.compile(
            "(\"(?:accessToken|clientToken|msaRefreshToken|refresh_token|access_token|xuid|session|sessionToken|password|apiKey|curseforge_api_key|fcmToken)\"\\s*:\\s*\")([^\"]*)(\")",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern KV_SECRET_FIELD = Pattern.compile(
            "(?i)\\b(accessToken|clientToken|msaRefreshToken|refresh_token|access_token|password|x-api-key|api_key|apiKey|token)\\b(\\s*[=:]\\s*)([^\\s,;\"'&]+)"
    );

    private static final Pattern AUTH_HEADER = Pattern.compile(
            "(?i)(Authorization\\s*:\\s*(?:Bearer|Basic|XboxLive3\\.0\\s+x=)\\s*)([^\\r\\n]+)"
    );

    private static final Pattern CLI_MC_TOKEN = Pattern.compile(
            "(--(?:accessToken|uuid|xuid)\\s+)([^\\s]+)"
    );

    private static final Pattern ACCOUNT_FILE_PATH = Pattern.compile(
            "(/[^\\s\"']+/accounts/[^\\s\"']+\\.json)"
    );

    private static final Set<String> SECRET_KEY_NAMES = new HashSet<>(Arrays.asList(
            "accesstoken", "clienttoken", "msarefreshtoken", "refresh_token",
            "access_token", "xuid", "session", "sessiontoken", "password",
            "apikey", "api_key", "x-api-key", "curseforge_api_key", "fcmtoken",
            "authorization"
    ));

    private ZeroSecretRedactor() {}

    @NonNull
    public static String redact(@Nullable String input) {
        if (input == null || input.isEmpty()) return "";
        String out = JSON_SECRET_FIELD.matcher(input).replaceAll("$1" + REDACTED_TOKEN + "$3");
        out = AUTH_HEADER.matcher(out).replaceAll("$1" + REDACTED_TOKEN);
        out = CLI_MC_TOKEN.matcher(out).replaceAll("$1" + REDACTED_TOKEN);
        out = KV_SECRET_FIELD.matcher(out).replaceAll("$1$2" + REDACTED_TOKEN);
        out = ACCOUNT_FILE_PATH.matcher(out).replaceAll(REDACTED_PATH);
        return out;
    }

    public static boolean isSensitiveKeyName(@Nullable String key) {
        if (key == null) return false;
        String lower = key.trim().toLowerCase(Locale.ROOT);
        if (SECRET_KEY_NAMES.contains(lower)) return true;
        return lower.contains("token") || lower.contains("secret") || lower.contains("password");
    }

    @Nullable
    public static String redactMetadataValue(@Nullable String key, @Nullable String value) {
        if (value == null) return null;
        if (isSensitiveKeyName(key)) return REDACTED_TOKEN;
        return redact(value);
    }

    public static boolean containsPotentialSecret(@Nullable String text) {
        if (text == null || text.isEmpty()) return false;
        Matcher m1 = JSON_SECRET_FIELD.matcher(text);
        if (m1.find() && !REDACTED_TOKEN.equals(m1.group(2)) && !"0".equals(m1.group(2))) {
            return true;
        }
        Matcher m2 = AUTH_HEADER.matcher(text);
        if (m2.find() && !REDACTED_TOKEN.equals(m2.group(2))) {
            return true;
        }
        Matcher m3 = CLI_MC_TOKEN.matcher(text);
        if (m3.find() && !REDACTED_TOKEN.equals(m3.group(2))) {
            return true;
        }
        Matcher m4 = KV_SECRET_FIELD.matcher(text);
        return m4.find() && !REDACTED_TOKEN.equals(m4.group(2));
    }
}
