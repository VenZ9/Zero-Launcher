package net.kdt.pojavlaunch.zero.sync;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.kdt.pojavlaunch.zero.core.ZeroArchiveSafety;
import net.kdt.pojavlaunch.zero.core.ZeroError;
import net.kdt.pojavlaunch.zero.core.ZeroIo;
import net.kdt.pojavlaunch.zero.core.ZeroResult;
import net.kdt.pojavlaunch.zero.core.ZeroSecretRedactor;
import net.kdt.pojavlaunch.zero.core.contracts.SyncContracts;
import net.kdt.pojavlaunch.zero.core.contracts.ZeroContractValidator;

import java.io.File;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Handles Sync Conflict Resolution (Keep Local, Take Incoming with backup, Compare
 * text/metadata preview, Safe Merge for supported text/JSON configs) and strictly
 * blocks merging binary files such as worlds or archives.
 */
public final class ZeroSyncConflictResolver {

    private static final String COMP = "zero.sync.conflict";
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public static final class ComparePreview {
        @NonNull public final String relativePath;
        public final boolean binary;
        @NonNull public final String localSnippet;
        @NonNull public final String incomingSnippet;

        public ComparePreview(@NonNull String relativePath,
                              boolean binary,
                              @NonNull String localSnippet,
                              @NonNull String incomingSnippet) {
            this.relativePath = relativePath;
            this.binary = binary;
            this.localSnippet = localSnippet;
            this.incomingSnippet = incomingSnippet;
        }
    }

    private ZeroSyncConflictResolver() {}

    @NonNull
    public static ZeroResult<ComparePreview> buildComparePreview(@NonNull SyncContracts.SyncConflict conflict,
                                                                 @Nullable File localFile,
                                                                 @Nullable File stagedIncomingFile) {
        if (conflict.binary) {
            String lInfo = localFile != null && localFile.isFile()
                    ? "Binary file (" + localFile.length() + " bytes, sha=" + shortSha(conflict.localSha256) + ")"
                    : "Missing locally";
            String rInfo = stagedIncomingFile != null && stagedIncomingFile.isFile()
                    ? "Binary file (" + stagedIncomingFile.length() + " bytes, sha=" + shortSha(conflict.incomingSha256) + ")"
                    : "Not staged";
            return ZeroResult.ok(new ComparePreview(conflict.relativePath, true, lInfo, rInfo));
        }
        return ZeroResult.ok(new ComparePreview(
                conflict.relativePath,
                false,
                readPreviewSnippet(localFile),
                readPreviewSnippet(stagedIncomingFile)
        ));
    }

    @NonNull
    public static ZeroResult<Void> applyConflictResolution(@NonNull SyncContracts.SyncConflict conflict,
                                                           @NonNull SyncContracts.ConflictResolution choice,
                                                           @Nullable File localDestFile,
                                                           @Nullable File stagedIncomingFile,
                                                           @Nullable File backupTargetFile) {
        conflict.resolution = choice;
        ZeroResult<SyncContracts.SyncConflict> validated = ZeroContractValidator.validateSyncConflict(conflict);
        if (validated.isFailure()) return ZeroResult.fail(validated.getError());

        if (choice == SyncContracts.ConflictResolution.UNRESOLVED
                || choice == SyncContracts.ConflictResolution.COMPARE) {
            return ZeroResult.fail(ZeroError.Code.CONFLICT, COMP,
                    "Conflict requires KEEP_LOCAL, TAKE_INCOMING, or SAFE_MERGE decision", conflict.relativePath);
        }

        if (choice == SyncContracts.ConflictResolution.KEEP_LOCAL) {
            conflict.resolvedAtEpochMs = System.currentTimeMillis();
            return ZeroResult.ok(null);
        }

        if (stagedIncomingFile == null || !stagedIncomingFile.isFile()) {
            return ZeroResult.fail(ZeroError.Code.NOT_FOUND, COMP,
                    "Incoming staged file missing for resolution: " + conflict.relativePath);
        }
        if (localDestFile == null) {
            return ZeroResult.fail(ZeroError.Code.INVALID_ARGUMENT, COMP, "Destination file is null");
        }

        // Preserve backup before altering any existing local file!
        if (localDestFile.isFile() && backupTargetFile != null) {
            try {
                ZeroIo.copyFile(localDestFile, backupTargetFile);
            } catch (IOException e) {
                return ZeroResult.fail(ZeroError.fromException(ZeroError.Code.IO_ERROR, COMP,
                        "Failed writing pre-sync backup", e));
            }
        }

        if (choice == SyncContracts.ConflictResolution.TAKE_INCOMING) {
            try {
                ZeroIo.copyFile(stagedIncomingFile, localDestFile);
                conflict.resolvedAtEpochMs = System.currentTimeMillis();
                return ZeroResult.ok(null);
            } catch (IOException e) {
                return ZeroResult.fail(ZeroError.fromException(ZeroError.Code.IO_ERROR, COMP,
                        "Failed taking incoming file", e));
            }
        }

        // SAFE_MERGE: only supported for key:value options.txt or JSON object files (never binary/worlds).
        if (conflict.binary || !isMergeableTextFormat(conflict.relativePath)) {
            return ZeroResult.fail(ZeroError.Code.UNSUPPORTED_OPERATION, COMP,
                    "Safe text merge unsupported for binary or world file; choose KEEP_LOCAL or TAKE_INCOMING",
                    conflict.relativePath);
        }

        try {
            String localRaw = localDestFile.isFile() ? ZeroIo.readUtf8(localDestFile) : "";
            String incomingRaw = ZeroIo.readUtf8(stagedIncomingFile);

            String mergedText;
            if (conflict.relativePath.toLowerCase(Locale.ROOT).endsWith(".json")) {
                mergedText = mergeJsonObjects(localRaw, incomingRaw);
            } else {
                mergedText = mergeColonProperties(localRaw, incomingRaw);
            }
            mergedText = ZeroSecretRedactor.redact(mergedText);

            ZeroIo.writeUtf8(localDestFile, mergedText);
            conflict.resolvedAtEpochMs = System.currentTimeMillis();
            return ZeroResult.ok(null);
        } catch (Throwable t) {
            return ZeroResult.fail(ZeroError.fromException(ZeroError.Code.CONFLICT, COMP,
                    "Failed merging text config cleanly: " + conflict.relativePath, t));
        }
    }

    public static boolean isMergeableTextFormat(@NonNull String relPath) {
        String lower = relPath.toLowerCase(Locale.ROOT);
        if (lower.startsWith("worlds/") || lower.startsWith("saves/")
                || lower.endsWith(".dat") || lower.endsWith(".mca")
                || lower.endsWith(".zip") || lower.endsWith(".jar")) {
            return false;
        }
        return lower.endsWith(".json") || lower.endsWith("options.txt")
                || lower.endsWith(".properties") || lower.endsWith(".cfg");
    }

    @NonNull
    private static String mergeJsonObjects(@NonNull String localRaw, @NonNull String incomingRaw) {
        JsonObject loc = localRaw.trim().isEmpty() ? new JsonObject() : JsonParser.parseString(localRaw).getAsJsonObject();
        JsonObject inc = JsonParser.parseString(incomingRaw).getAsJsonObject();
        JsonObject out = loc.deepCopy();
        for (Map.Entry<String, JsonElement> e : inc.entrySet()) {
            // Preserve non-empty local keys while absorbing non-present incoming keys safely.
            if (!out.has(e.getKey())) {
                out.add(e.getKey(), e.getValue().deepCopy());
            } else if (out.get(e.getKey()).isJsonObject() && e.getValue().isJsonObject()) {
                JsonObject mergedNested = out.getAsJsonObject(e.getKey()).deepCopy();
                for (Map.Entry<String, JsonElement> child : e.getValue().getAsJsonObject().entrySet()) {
                    if (!mergedNested.has(child.getKey())) {
                        mergedNested.add(child.getKey(), child.getValue().deepCopy());
                    }
                }
                out.add(e.getKey(), mergedNested);
            }
        }
        return GSON.toJson(out);
    }

    @NonNull
    private static String mergeColonProperties(@NonNull String localRaw, @NonNull String incomingRaw) {
        Map<String, String> merged = new LinkedHashMap<>();
        parseColonLines(incomingRaw, merged);
        // Local values remain preserved on identical keys; incoming fills in new keys.
        parseColonLines(localRaw, merged);
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : merged.entrySet()) {
            sb.append(e.getKey()).append(':').append(e.getValue()).append('\n');
        }
        return sb.toString();
    }

    private static void parseColonLines(@NonNull String text, @NonNull Map<String, String> out) {
        for (String line : text.split("\\r?\\n")) {
            int idx = line.indexOf(':');
            if (idx <= 0) continue;
            out.put(line.substring(0, idx).trim(), line.substring(idx + 1).trim());
        }
    }

    @NonNull
    private static String readPreviewSnippet(@Nullable File f) {
        if (f == null || !f.isFile()) return "<missing>";
        try {
            String txt = ZeroSecretRedactor.redact(ZeroIo.readUtf8(f));
            return txt.length() > 600 ? txt.substring(0, 600) + "\n...(truncated)" : txt;
        } catch (IOException e) {
            return "<unreadable>";
        }
    }

    @NonNull
    private static String shortSha(@Nullable String sha) {
        if (sha == null || sha.length() < 8) return "?";
        return sha.substring(0, 8);
    }
}
