package net.kdt.pojavlaunch.zero.core;

import androidx.annotation.NonNull;

import com.google.gson.JsonObject;

import java.util.HashMap;
import java.util.Map;

/**
 * Deterministic step-by-step JSON payload migration registry. Each migration step
 * upgrades a contract payload from {@code fromVersion} to {@code fromVersion + 1}.
 */
public final class ZeroJsonMigrator {

    public interface Step {
        @NonNull
        JsonObject migrate(@NonNull JsonObject payload) throws Exception;
    }

    private final Map<Integer, Step> mSteps = new HashMap<>();

    @NonNull
    public ZeroJsonMigrator registerStep(int fromVersion, @NonNull Step step) {
        if (fromVersion < 0) {
            throw new IllegalArgumentException("fromVersion must be >= 0");
        }
        mSteps.put(fromVersion, step);
        return this;
    }

    @NonNull
    public ZeroResult<JsonObject> migrateToTarget(@NonNull String contractType,
                                                  int foundVersion,
                                                  int targetVersion,
                                                  @NonNull JsonObject payload) {
        if (foundVersion < 0) {
            return ZeroResult.fail(ZeroError.Code.MALFORMED_DATA, "zero.json.migrator",
                    "Negative schemaVersion in " + contractType + ": " + foundVersion);
        }
        if (foundVersion > targetVersion) {
            return ZeroResult.fail(ZeroError.Code.UNSUPPORTED_SCHEMA_VERSION, "zero.json.migrator",
                    "Schema version " + foundVersion + " exceeds supported " + targetVersion + " for " + contractType);
        }
        JsonObject current = payload.deepCopy();
        int v = foundVersion;
        while (v < targetVersion) {
            Step step = mSteps.get(v);
            if (step == null) {
                return ZeroResult.fail(ZeroError.Code.MIGRATION_FAILED, "zero.json.migrator",
                        "Missing migration step from v" + v + " to v" + (v + 1) + " for " + contractType);
            }
            try {
                current = step.migrate(current);
                if (current == null) {
                    return ZeroResult.fail(ZeroError.Code.MIGRATION_FAILED, "zero.json.migrator",
                            "Migration step returned null for " + contractType + " v" + v);
                }
                v++;
                current.addProperty("schemaVersion", v);
            } catch (Throwable t) {
                return ZeroResult.fail(ZeroError.fromException(
                        ZeroError.Code.MIGRATION_FAILED,
                        "zero.json.migrator",
                        "Migration failed for " + contractType + " at v" + v,
                        t
                ));
            }
        }
        return ZeroResult.ok(current);
    }
}
