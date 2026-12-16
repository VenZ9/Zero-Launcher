package net.kdt.pojavlaunch.utils;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import net.kdt.pojavlaunch.BuildConfig;
import net.kdt.pojavlaunch.PojavApplication;
import net.kdt.pojavlaunch.R;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Checks GitHub Releases once per app launch and prompts with an Obsidian/Violet
 * themed AlertDialog when a newer release tag is published.
 */
public final class UpdateChecker {
    private static final String TAG = "UpdateChecker";
    private static final String LATEST_RELEASE_API =
            "https://api.github.com/repos/VenZ9/Zero-Launcher/releases/latest";
    private static final String FALLBACK_RELEASE_URL =
            "https://github.com/VenZ9/Zero-Launcher/releases/latest";
    private static final String PREFS_NAME = "zero_update_checker";
    private static final String KEY_DISMISSED_VERSION = "dismissed_version";
    private static final int TIMEOUT_MS = 8000;

    private static final AtomicBoolean sCheckedThisLaunch = new AtomicBoolean(false);

    private UpdateChecker() {}

    /** Runs the GitHub latest-release check on a background thread once per app launch. */
    public static void checkForUpdates(@NonNull Activity activity) {
        if (!sCheckedThisLaunch.compareAndSet(false, true)) return;
        final WeakReference<Activity> activityRef = new WeakReference<>(activity);
        final Context appContext = activity.getApplicationContext();

        PojavApplication.sExecutorService.execute(() -> fetchAndPrompt(appContext, activityRef));
    }

    private static void fetchAndPrompt(@NonNull Context appContext,
                                       @NonNull WeakReference<Activity> activityRef) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(LATEST_RELEASE_API);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            conn.setRequestProperty("User-Agent", "ZeroLauncherX/" + BuildConfig.VERSION_NAME);

            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                Log.w(TAG, "GitHub release check returned HTTP " + code);
                return;
            }

            StringBuilder sb = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line);
                }
            }

            JSONObject json = new JSONObject(sb.toString());
            if (json.optBoolean("draft", false)) return;

            final String tagName = json.optString("tag_name", "").trim();
            if (tagName.isEmpty()) return;

            final String normalizedRemote = normalizeVersion(tagName);
            if (!isNewerVersion(normalizedRemote, BuildConfig.VERSION_NAME)) return;

            SharedPreferences prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            String dismissed = prefs.getString(KEY_DISMISSED_VERSION, "");
            if (normalizedRemote.equalsIgnoreCase(normalizeVersion(dismissed))) {
                Log.i(TAG, "Update " + tagName + " dismissed previously; skipping dialog");
                return;
            }

            final String rawBody = json.optString("body", "").trim();
            final String rawHtmlUrl = json.optString("html_url", "").trim();
            final String downloadUrl = (rawHtmlUrl.startsWith("https://") || rawHtmlUrl.startsWith("http://"))
                    ? rawHtmlUrl
                    : FALLBACK_RELEASE_URL;
            final String message = rawBody.isEmpty()
                    ? ("Version " + tagName + " is available for download.")
                    : (tagName + "\n\n" + rawBody);

            Activity act = activityRef.get();
            if (act == null || act.isFinishing() || act.isDestroyed()) return;

            act.runOnUiThread(() -> showUpdateDialog(activityRef, prefs, normalizedRemote, message, downloadUrl));
        } catch (Throwable t) {
            Log.w(TAG, "Failed to check for updates: " + t.getMessage());
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static void showUpdateDialog(@NonNull WeakReference<Activity> activityRef,
                                         @NonNull SharedPreferences prefs,
                                         @NonNull String remoteVersion,
                                         @NonNull String message,
                                         @NonNull String downloadUrl) {
        Activity act = activityRef.get();
        if (act == null || act.isFinishing() || act.isDestroyed()) return;

        new AlertDialog.Builder(act, R.style.ZeroAlertDialog)
                .setTitle("Update Available!")
                .setMessage(message)
                .setPositiveButton("Download", (dialog, which) -> openDownloadUrl(act, downloadUrl))
                .setNegativeButton("Later", (dialog, which) ->
                        prefs.edit().putString(KEY_DISMISSED_VERSION, remoteVersion).apply())
                .show();
    }

    private static void openDownloadUrl(@NonNull Activity activity, @NonNull String url) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            activity.startActivity(intent);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(activity, "No browser found to open " + url, Toast.LENGTH_LONG).show();
        }
    }

    @NonNull
    static String normalizeVersion(@Nullable String version) {
        if (version == null) return "";
        String v = version.trim();
        if (v.startsWith("v") || v.startsWith("V")) {
            v = v.substring(1).trim();
        }
        return v;
    }

    static boolean isNewerVersion(@Nullable String remote, @Nullable String local) {
        String r = normalizeVersion(remote);
        String l = normalizeVersion(local);
        if (r.isEmpty() || l.isEmpty() || r.equalsIgnoreCase(l)) return false;

        int rDash = r.indexOf('-');
        int lDash = l.indexOf('-');
        String rCore = rDash >= 0 ? r.substring(0, rDash) : r;
        String lCore = lDash >= 0 ? l.substring(0, lDash) : l;

        String[] rParts = rCore.split("\\.");
        String[] lParts = lCore.split("\\.");
        int maxLen = Math.max(rParts.length, lParts.length);

        for (int i = 0; i < maxLen; i++) {
            int rNum = parseLeadingInt(i < rParts.length ? rParts[i] : "0");
            int lNum = parseLeadingInt(i < lParts.length ? lParts[i] : "0");
            if (rNum > lNum) return true;
            if (rNum < lNum) return false;
        }
        // If numeric cores are equal, a stable release (no suffix) is newer than a pre-release.
        return rDash < 0 && lDash >= 0;
    }

    private static int parseLeadingInt(@NonNull String segment) {
        StringBuilder digits = new StringBuilder();
        for (int i = 0; i < segment.length(); i++) {
            char c = segment.charAt(i);
            if (Character.isDigit(c)) {
                digits.append(c);
            } else {
                break;
            }
        }
        if (digits.length() == 0) return 0;
        try {
            return Integer.parseInt(digits.toString());
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }
}
