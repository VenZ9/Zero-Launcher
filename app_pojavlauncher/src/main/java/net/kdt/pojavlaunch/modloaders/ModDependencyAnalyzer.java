package net.kdt.pojavlaunch.modloaders;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.text.method.ScrollingMovementMethod;
import android.util.TypedValue;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import androidx.annotation.NonNull;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Reads mod metadata out of the installed jars and reports the dependency
 * graph: what each mod needs, what requires it, and what is missing,
 * duplicated, or disabled while still required.
 *
 * <p>Supports Fabric ({@code fabric.mod.json}), Quilt ({@code quilt.mod.json}),
 * Forge/NeoForge ({@code mods.toml} / {@code neoforge.mods.toml}) and legacy
 * {@code mcmod.info}. The result is shown as a scrollable dialog.</p>
 */
public final class ModDependencyAnalyzer {

    /** Ids that are provided by the game or the loader itself, never by a mod jar. */
    private static final Set<String> PLATFORM_IDS = new HashSet<>(Arrays.asList(
            "minecraft", "java", "forge", "neoforge", "fml", "javafml", "lowcodefml",
            "fabricloader", "fabric-loader", "quilt_loader", "quilt-loader", "modlauncher"));

    private static final Pattern TOML_MOD_ID = Pattern.compile("^\\s*modId\\s*=\\s*[\"']([^\"']+)[\"']");
    private static final Pattern TOML_MANDATORY = Pattern.compile("^\\s*mandatory\\s*=\\s*(true|false)");
    private static final Pattern TOML_TYPE = Pattern.compile("^\\s*type\\s*=\\s*[\"']required[\"']");

    private ModDependencyAnalyzer() {}

    public static final class Node {
        public final String modId;
        public final String fileName;
        public final boolean enabled;
        public String name;
        public String version = "";
        public final Map<String, String> depends = new LinkedHashMap<>();
        public final List<String> requiredBy = new ArrayList<>();

        Node(String modId, String fileName, boolean enabled) {
            this.modId = modId;
            this.fileName = fileName;
            this.enabled = enabled;
            this.name = modId;
        }
    }

    public static final class Report {
        public final Map<String, Node> nodes = new LinkedHashMap<>();
        public final List<String> issues = new ArrayList<>();
        public int jarCount;
    }

    @NonNull
    public static Report analyze(@NonNull File modsDir) {
        Report report = new Report();
        File[] files = modsDir.listFiles((dir, name) -> name.endsWith(".jar") || name.endsWith(".jar.disabled"));
        if (files == null) return report;
        Arrays.sort(files, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));

        for (File jar : files) {
            report.jarCount++;
            boolean enabled = !jar.getName().endsWith(".disabled");
            try {
                parseJar(jar, enabled, report);
            } catch (Throwable ignored) {
                // A broken jar must not take the whole report down.
            }
        }

        for (Node node : report.nodes.values()) {
            for (Map.Entry<String, String> dep : node.depends.entrySet()) {
                String depId = dep.getKey();
                if (PLATFORM_IDS.contains(depId.toLowerCase())) continue;
                Node target = report.nodes.get(depId);
                if (target == null) {
                    report.issues.add("Missing: " + node.name + " needs " + depId
                            + (dep.getValue().isEmpty() ? "" : " (" + dep.getValue() + ")"));
                } else {
                    if (!target.requiredBy.contains(node.name)) target.requiredBy.add(node.name);
                    if (!target.enabled) {
                        report.issues.add("Disabled: " + target.name + " is required by " + node.name);
                    }
                }
            }
        }
        return report;
    }

    private static void parseJar(File jar, boolean enabled, Report report) throws Exception {
        String fileName = jar.getName();
        try (ZipFile zip = new ZipFile(jar)) {
            String fabric = readEntry(zip, "fabric.mod.json");
            if (fabric != null) {
                JsonObject root = JsonParser.parseString(fabric).getAsJsonObject();
                Node node = addNode(report, opt(root, "id"), opt(root, "name"), opt(root, "version"), fileName, enabled);
                if (node != null && root.has("depends") && root.get("depends").isJsonObject()) {
                    for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("depends").entrySet()) {
                        node.depends.put(e.getKey(), e.getValue().isJsonPrimitive() ? e.getValue().getAsString() : "");
                    }
                }
                return;
            }
            String quilt = readEntry(zip, "quilt.mod.json");
            if (quilt != null) {
                JsonObject root = JsonParser.parseString(quilt).getAsJsonObject();
                JsonObject ql = root.has("quilt_loader") ? root.getAsJsonObject("quilt_loader") : null;
                if (ql != null) {
                    String name = null;
                    if (ql.has("metadata") && ql.getAsJsonObject("metadata").has("name")) {
                        name = ql.getAsJsonObject("metadata").get("name").getAsString();
                    }
                    Node node = addNode(report, opt(ql, "id"), name, opt(ql, "version"), fileName, enabled);
                    if (node != null && ql.has("depends") && ql.get("depends").isJsonArray()) {
                        JsonArray deps = ql.getAsJsonArray("depends");
                        for (JsonElement el : deps) {
                            if (!el.isJsonObject()) continue;
                            JsonObject dep = el.getAsJsonObject();
                            String id = opt(dep, "id");
                            if (id != null) node.depends.put(id, opt(dep, "versions"));
                        }
                    }
                }
                return;
            }
            String modsToml = readEntry(zip, "META-INF/neoforge.mods.toml");
            if (modsToml == null) modsToml = readEntry(zip, "META-INF/mods.toml");
            if (modsToml != null) {
                parseToml(modsToml, fileName, enabled, report);
                return;
            }
            String mcmod = readEntry(zip, "mcmod.info");
            if (mcmod != null) {
                JsonElement el = JsonParser.parseString(mcmod);
                JsonArray arr = el.isJsonArray() ? el.getAsJsonArray()
                        : (el.isJsonObject() && el.getAsJsonObject().has("modList")
                            ? el.getAsJsonObject().getAsJsonArray("modList") : null);
                if (arr != null && arr.size() > 0 && arr.get(0).isJsonObject()) {
                    JsonObject first = arr.get(0).getAsJsonObject();
                    Node node = addNode(report, opt(first, "modid"), opt(first, "name"), opt(first, "version"), fileName, enabled);
                    if (node != null && first.has("requiredMods") && first.get("requiredMods").isJsonArray()) {
                        for (JsonElement dep : first.getAsJsonArray("requiredMods")) {
                            String raw = dep.getAsString();
                            int at = raw.indexOf('@');
                            node.depends.put(at > 0 ? raw.substring(0, at) : raw, at > 0 ? raw.substring(at + 1) : "");
                        }
                    }
                }
            }
        }
    }

    /** Minimal TOML scan: enough for Forge/NeoForge mod id + dependency blocks. */
    private static void parseToml(String toml, String fileName, boolean enabled, Report report) {
        Node node = null;
        String pendingDepId = null;
        boolean pendingDepRequired = true;
        String currentSection = "";

        for (String rawLine : toml.split("\n")) {
            String line = rawLine.trim();
            if (line.startsWith("#")) continue;
            if (line.startsWith("[[")) {
                // Close the previous dependency block.
                if (node != null && pendingDepId != null && pendingDepRequired) {
                    node.depends.put(pendingDepId, "");
                }
                pendingDepId = null;
                pendingDepRequired = true;
                currentSection = line;
                continue;
            }
            Matcher modId = TOML_MOD_ID.matcher(line);
            if (modId.find()) {
                String id = modId.group(1);
                if (currentSection.startsWith("[[dependencies")) {
                    pendingDepId = id;
                } else if (currentSection.startsWith("[[mods")) {
                    if (node == null) {
                        node = addNode(report, id, id, "", fileName, enabled);
                    }
                }
                continue;
            }
            if (currentSection.startsWith("[[dependencies") && pendingDepId != null) {
                Matcher mandatory = TOML_MANDATORY.matcher(line);
                if (mandatory.find()) pendingDepRequired = Boolean.parseBoolean(mandatory.group(1));
                if (TOML_TYPE.matcher(line).find()) pendingDepRequired = true;
            }
        }
        if (node != null && pendingDepId != null && pendingDepRequired) node.depends.put(pendingDepId, "");
    }

    private static Node addNode(Report report, String modId, String name, String version,
                                String fileName, boolean enabled) {
        if (modId == null || modId.trim().isEmpty()) return null;
        Node existing = report.nodes.get(modId);
        if (existing != null) {
            report.issues.add("Duplicate mod id '" + modId + "' in " + existing.fileName + " and " + fileName);
            return existing;
        }
        Node node = new Node(modId, fileName, enabled);
        if (name != null && !name.trim().isEmpty()) node.name = name;
        if (version != null) node.version = version;
        report.nodes.put(modId, node);
        return node;
    }

    private static String opt(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || obj.get(key).isJsonNull()) return null;
        try {
            return obj.get(key).getAsString();
        } catch (Throwable t) {
            return null;
        }
    }

    private static String readEntry(ZipFile zip, String path) {
        try {
            ZipEntry entry = zip.getEntry(path);
            if (entry == null) return null;
            try (InputStream in = zip.getInputStream(entry)) {
                StringBuilder sb = new StringBuilder();
                char[] buf = new char[4096];
                InputStreamReader reader = new InputStreamReader(in, StandardCharsets.UTF_8);
                int read;
                while ((read = reader.read(buf)) != -1) sb.append(buf, 0, read);
                return sb.toString();
            }
        } catch (Throwable t) {
            return null;
        }
    }

    /** Builds and shows the scrollable report dialog. */
    public static void showReport(@NonNull Activity activity, @NonNull File modsDir) {
        new Thread(() -> {
            Report report = analyze(modsDir);
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                LinearLayout content = new LinearLayout(activity);
                content.setOrientation(LinearLayout.VERTICAL);
                int pad = dp(activity, 20);
                int padH = dp(activity, 20);
                content.setPadding(padH, pad, padH, pad);

                TextView summary = new TextView(activity);
                summary.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                summary.setText(report.jarCount + " mod jars · " + report.nodes.size()
                        + " mod ids · " + report.issues.size() + " issue"
                        + (report.issues.size() == 1 ? "" : "s"));
                summary.setPadding(0, 0, 0, dp(activity, 10));
                content.addView(summary);

                for (String issue : report.issues) {
                    TextView tv = new TextView(activity);
                    tv.setText("!  " + issue);
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                    tv.setTextColor(0xFFF59E0B);
                    tv.setPadding(0, dp(activity, 3), 0, dp(activity, 3));
                    content.addView(tv);
                }

                for (Node node : report.nodes.values()) {
                    if (node.depends.isEmpty() && node.requiredBy.isEmpty()) continue;
                    TextView tv = new TextView(activity);
                    StringBuilder sb = new StringBuilder();
                    sb.append(node.name);
                    if (node.version != null && !node.version.isEmpty()) sb.append("  ").append(node.version);
                    if (!node.enabled) sb.append("  (disabled)");
                    if (!node.depends.isEmpty()) {
                        sb.append("\n   depends on: ");
                        boolean first = true;
                        for (String dep : node.depends.keySet()) {
                            if (!first) sb.append(", ");
                            sb.append(dep);
                            first = false;
                        }
                    }
                    if (!node.requiredBy.isEmpty()) {
                        sb.append("\n   required by: ").append(android.text.TextUtils.join(", ", node.requiredBy));
                    }
                    tv.setText(sb.toString());
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                    tv.setTypeface(Typeface.MONOSPACE);
                    tv.setPadding(0, dp(activity, 6), 0, dp(activity, 6));
                    content.addView(tv);
                }

                android.widget.ScrollView scroll = new android.widget.ScrollView(activity);
                scroll.addView(content);
                scroll.setVerticalScrollBarEnabled(true);

                new AlertDialog.Builder(activity)
                        .setTitle("Mod dependencies")
                        .setView(scroll)
                        .setPositiveButton("Close", null)
                        .show();
            });
        }, "ModDependencyAnalyzer").start();
    }

    private static int dp(Activity activity, int value) {
        return (int) (value * activity.getResources().getDisplayMetrics().density);
    }
}
