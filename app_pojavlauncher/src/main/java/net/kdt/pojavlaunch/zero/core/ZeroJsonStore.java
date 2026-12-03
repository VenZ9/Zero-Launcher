package net.kdt.pojavlaunch.zero.core;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Atomic, versioned JSON persistence utility shared by all Zero modules.
 * Uses temporary write + backup rotation (.bak) + fallback recovery on corruption.
 */
public final class ZeroJsonStore {

    private static final String COMP = "zero.json.store";
    private static final Gson DEFAULT_GSON = new GsonBuilder().setPrettyPrinting().create();

    private final Gson mGson;

    public ZeroJsonStore() {
        this(DEFAULT_GSON);
    }

    public ZeroJsonStore(@NonNull Gson gson) {
        this.mGson = gson;
    }

    @NonNull
    public Gson gson() {
        return mGson;
    }

    @NonNull
    public <T> ZeroResult<Void> writeVersioned(@NonNull File targetFile,
                                               @NonNull String contractType,
                                               int schemaVersion,
                                               @NonNull T payload) {
        if (schemaVersion <= 0) {
            return ZeroResult.fail(ZeroError.Code.INVALID_ARGUMENT, COMP, "schemaVersion must be > 0");
        }
        try {
            JsonElement payloadTree = mGson.toJsonTree(payload);
            if (payloadTree != null && payloadTree.isJsonObject()) {
                payloadTree.getAsJsonObject().addProperty("schemaVersion", schemaVersion);
            }
            ZeroJsonEnvelope env = new ZeroJsonEnvelope(
                    contractType,
                    schemaVersion,
                    System.currentTimeMillis(),
                    payloadTree
            );
            String json = mGson.toJson(env);
            writeAtomic(targetFile, json);
            ZeroOperationLog.global().info(COMP, "write", contractType + " v" + schemaVersion + " -> " + targetFile.getName());
            return ZeroResult.ok(null);
        } catch (Throwable t) {
            ZeroError err = ZeroError.fromException(ZeroError.Code.IO_ERROR, COMP,
                    "Failed writing versioned JSON " + targetFile.getName(), t);
            ZeroOperationLog.global().error(err, "write");
            return ZeroResult.fail(err);
        }
    }

    @NonNull
    public <T> ZeroResult<T> readVersioned(@NonNull File targetFile,
                                           @NonNull String expectedContractType,
                                           int expectedSchemaVersion,
                                           @NonNull Class<T> payloadClass,
                                           @Nullable ZeroJsonMigrator migrator) {
        if (!targetFile.isFile()) {
            File backup = backupFile(targetFile);
            if (backup.isFile()) {
                return readFromCandidateFile(backup, expectedContractType, expectedSchemaVersion, payloadClass, migrator);
            }
            return ZeroResult.fail(ZeroError.Code.NOT_FOUND, COMP, "File not found: " + targetFile.getName());
        }

        ZeroResult<T> primary = readFromCandidateFile(targetFile, expectedContractType, expectedSchemaVersion, payloadClass, migrator);
        if (primary.isSuccess()) {
            return primary;
        }
        ZeroError primaryErr = primary.getError();
        if (primaryErr != null && primaryErr.code == ZeroError.Code.UNSUPPORTED_SCHEMA_VERSION) {
            return primary;
        }

        File backup = backupFile(targetFile);
        if (backup.isFile()) {
            ZeroResult<T> restored = readFromCandidateFile(backup, expectedContractType, expectedSchemaVersion, payloadClass, migrator);
            if (restored.isSuccess()) {
                ZeroOperationLog.global().warn(COMP, "backup_fallback",
                        "Primary file damaged for " + targetFile.getName() + "; recovered from backup");
                return restored;
            }
        }
        return primary;
    }

    @NonNull
    private <T> ZeroResult<T> readFromCandidateFile(@NonNull File candidate,
                                                    @NonNull String expectedContractType,
                                                    int expectedSchemaVersion,
                                                    @NonNull Class<T> payloadClass,
                                                    @Nullable ZeroJsonMigrator migrator) {
        try {
            String raw = readUtf8(candidate);
            if (raw.trim().isEmpty()) {
                return ZeroResult.fail(ZeroError.Code.MALFORMED_DATA, COMP, "Empty JSON file: " + candidate.getName());
            }
            JsonElement rootEl = JsonParser.parseString(raw);
            if (!rootEl.isJsonObject()) {
                return ZeroResult.fail(ZeroError.Code.MALFORMED_DATA, COMP, "Root JSON is not an object");
            }
            JsonObject root = rootEl.getAsJsonObject();

            int foundVersion;
            JsonObject payloadObj;

            if (root.has("payload") && root.get("payload").isJsonObject()) {
                if (root.has("contractType") && !root.get("contractType").isJsonNull()) {
                    String foundType = root.get("contractType").getAsString();
                    if (!expectedContractType.equals(foundType)) {
                        return ZeroResult.fail(ZeroError.Code.MALFORMED_DATA, COMP,
                                "Contract type mismatch: expected " + expectedContractType + ", got " + foundType);
                    }
                }
                foundVersion = root.has("schemaVersion") && root.get("schemaVersion").isJsonPrimitive()
                        ? root.get("schemaVersion").getAsInt() : 0;
                payloadObj = root.getAsJsonObject("payload");
            } else {
                // Legacy unwrapped payload defaults to version 0 unless schemaVersion is explicitly present.
                foundVersion = root.has("schemaVersion") && root.get("schemaVersion").isJsonPrimitive()
                        ? root.get("schemaVersion").getAsInt() : 0;
                payloadObj = root;
            }

            if (foundVersion > expectedSchemaVersion) {
                return ZeroResult.fail(ZeroError.Code.UNSUPPORTED_SCHEMA_VERSION, COMP,
                        "Unsupported schemaVersion " + foundVersion + " > " + expectedSchemaVersion);
            }
            if (foundVersion < expectedSchemaVersion) {
                if (migrator == null) {
                    return ZeroResult.fail(ZeroError.Code.MIGRATION_FAILED, COMP,
                            "Older schemaVersion " + foundVersion + " has no registered migrator");
                }
                ZeroResult<JsonObject> migrated = migrator.migrateToTarget(
                        expectedContractType, foundVersion, expectedSchemaVersion, payloadObj);
                if (migrated.isFailure()) {
                    return ZeroResult.fail(migrated.getError());
                }
                payloadObj = migrated.requireValue();
            }

            T parsed = mGson.fromJson(payloadObj, payloadClass);
            if (parsed == null) {
                return ZeroResult.fail(ZeroError.Code.MALFORMED_DATA, COMP, "Deserialized payload is null");
            }
            return ZeroResult.ok(parsed);
        } catch (Throwable t) {
            return ZeroResult.fail(ZeroError.fromException(
                    ZeroError.Code.MALFORMED_DATA, COMP, "Failed reading JSON " + candidate.getName(), t));
        }
    }

    @NonNull
    public static File backupFile(@NonNull File targetFile) {
        return new File(targetFile.getParentFile(), targetFile.getName() + ".bak");
    }

    public static void writeAtomic(@NonNull File targetFile, @NonNull String content) throws IOException {
        File parent = targetFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory()) {
            throw new IOException("Unable to create parent directory: " + parent);
        }
        File tmp = new File(parent, targetFile.getName() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        }
        File backup = backupFile(targetFile);
        if (targetFile.exists()) {
            if (backup.exists() && !backup.delete()) {
                throw new IOException("Unable to clear old backup file: " + backup);
            }
            if (!targetFile.renameTo(backup)) {
                // Fall back to keeping original if backup swap fails on quirky filesystems.
                throw new IOException("Unable to rotate backup for: " + targetFile);
            }
        }
        if (!tmp.renameTo(targetFile)) {
            if (backup.exists() && !targetFile.exists()) {
                // Best-effort restore so existing data is never lost.
                //noinspection ResultOfMethodCallIgnored
                backup.renameTo(targetFile);
            }
            throw new IOException("Unable to rename temp file into place: " + targetFile);
        }
    }

    @NonNull
    private static String readUtf8(@NonNull File file) throws IOException {
        try (FileInputStream in = new FileInputStream(file);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) {
                bos.write(buf, 0, n);
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
