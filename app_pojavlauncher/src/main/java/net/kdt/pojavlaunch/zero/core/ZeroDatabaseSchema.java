package net.kdt.pojavlaunch.zero.core;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure-Java SQL schema and migration planner for {@code zero_systems.db}.
 * Kept independent of Android framework stubs so schema DDL and migration paths
 * can be verified directly in fast JVM unit tests.
 */
public final class ZeroDatabaseSchema {

    public static final String DATABASE_NAME = "zero_systems.db";
    public static final int CURRENT_VERSION = 1;

    public interface SqlExecutor {
        void execSQL(@NonNull String sql);
    }

    public static final class MigrationStep {
        public final int fromVersion;
        public final int toVersion;
        @NonNull public final List<String> statements;

        public MigrationStep(int fromVersion, int toVersion, @NonNull List<String> statements) {
            if (toVersion != fromVersion + 1 || fromVersion < 1) {
                throw new IllegalArgumentException("Migration step must advance strictly by +1 from >= 1");
            }
            this.fromVersion = fromVersion;
            this.toVersion = toVersion;
            this.statements = Collections.unmodifiableList(new ArrayList<>(statements));
        }
    }

    private static final List<String> V1_STATEMENTS = Collections.unmodifiableList(Arrays.asList(
            "CREATE TABLE IF NOT EXISTS schema_meta (" +
                    "meta_key TEXT PRIMARY KEY, " +
                    "meta_value TEXT NOT NULL" +
                    ")",
            "CREATE TABLE IF NOT EXISTS profile_revisions (" +
                    "revision_id TEXT PRIMARY KEY, " +
                    "profile_key TEXT NOT NULL, " +
                    "parent_revision_id TEXT, " +
                    "schema_version INTEGER NOT NULL, " +
                    "bundle_type TEXT NOT NULL, " +
                    "created_at INTEGER NOT NULL, " +
                    "summary TEXT NOT NULL, " +
                    "snapshot_path TEXT NOT NULL, " +
                    "sha256 TEXT NOT NULL" +
                    ")",
            "CREATE INDEX IF NOT EXISTS idx_profile_rev_key_ts ON profile_revisions(profile_key, created_at DESC)",
            "CREATE TABLE IF NOT EXISTS sync_devices (" +
                    "device_id TEXT PRIMARY KEY, " +
                    "schema_version INTEGER NOT NULL, " +
                    "display_name TEXT NOT NULL, " +
                    "public_key_fingerprint TEXT NOT NULL, " +
                    "paired_at INTEGER NOT NULL, " +
                    "last_sync_at INTEGER NOT NULL, " +
                    "trusted INTEGER NOT NULL, " +
                    "last_endpoint TEXT" +
                    ")",
            "CREATE TABLE IF NOT EXISTS sync_history (" +
                    "sync_id TEXT PRIMARY KEY, " +
                    "schema_version INTEGER NOT NULL, " +
                    "device_id TEXT NOT NULL, " +
                    "direction TEXT NOT NULL, " +
                    "status TEXT NOT NULL, " +
                    "started_at INTEGER NOT NULL, " +
                    "finished_at INTEGER NOT NULL, " +
                    "categories_json TEXT NOT NULL, " +
                    "bytes_transferred INTEGER NOT NULL, " +
                    "summary TEXT" +
                    ")",
            "CREATE INDEX IF NOT EXISTS idx_sync_history_started ON sync_history(started_at DESC)",
            "CREATE TABLE IF NOT EXISTS sync_conflicts (" +
                    "conflict_id TEXT PRIMARY KEY, " +
                    "schema_version INTEGER NOT NULL, " +
                    "sync_id TEXT NOT NULL, " +
                    "category TEXT NOT NULL, " +
                    "relative_path TEXT NOT NULL, " +
                    "local_sha256 TEXT, " +
                    "incoming_sha256 TEXT, " +
                    "local_modified_at INTEGER NOT NULL, " +
                    "incoming_modified_at INTEGER NOT NULL, " +
                    "is_binary INTEGER NOT NULL, " +
                    "resolution TEXT NOT NULL, " +
                    "resolved_at INTEGER NOT NULL" +
                    ")",
            "CREATE INDEX IF NOT EXISTS idx_sync_conflicts_sync ON sync_conflicts(sync_id)",
            "CREATE TABLE IF NOT EXISTS diagnostic_events (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                    "event_id TEXT NOT NULL UNIQUE, " +
                    "schema_version INTEGER NOT NULL, " +
                    "ts INTEGER NOT NULL, " +
                    "session_id TEXT, " +
                    "profile_key TEXT, " +
                    "process_name TEXT NOT NULL, " +
                    "component TEXT NOT NULL, " +
                    "severity TEXT NOT NULL, " +
                    "code TEXT NOT NULL, " +
                    "message TEXT NOT NULL, " +
                    "metadata_json TEXT, " +
                    "stack_trace TEXT" +
                    ")",
            "CREATE INDEX IF NOT EXISTS idx_diag_events_ts ON diagnostic_events(ts DESC)",
            "CREATE INDEX IF NOT EXISTS idx_diag_events_session ON diagnostic_events(session_id, ts ASC)",
            "CREATE TABLE IF NOT EXISTS launch_timelines (" +
                    "session_id TEXT PRIMARY KEY, " +
                    "schema_version INTEGER NOT NULL, " +
                    "profile_key TEXT NOT NULL, " +
                    "started_at INTEGER NOT NULL, " +
                    "finished_at INTEGER NOT NULL, " +
                    "outcome TEXT NOT NULL, " +
                    "exit_code INTEGER NOT NULL, " +
                    "native_crash_suspected INTEGER NOT NULL, " +
                    "stages_json TEXT NOT NULL" +
                    ")",
            "CREATE INDEX IF NOT EXISTS idx_launch_timelines_profile ON launch_timelines(profile_key, started_at DESC)",
            "CREATE TABLE IF NOT EXISTS extensions (" +
                    "ext_id TEXT PRIMARY KEY, " +
                    "schema_version INTEGER NOT NULL, " +
                    "active_version TEXT NOT NULL, " +
                    "prev_version TEXT, " +
                    "ext_type TEXT NOT NULL, " +
                    "state TEXT NOT NULL, " +
                    "installed_at INTEGER NOT NULL, " +
                    "updated_at INTEGER NOT NULL, " +
                    "last_error_code TEXT, " +
                    "package_sha256 TEXT NOT NULL, " +
                    "manifest_json TEXT NOT NULL" +
                    ")"
    ));

    private ZeroDatabaseSchema() {}

    @NonNull
    public static List<String> getV1CreateStatements() {
        return V1_STATEMENTS;
    }

    public static void applyInitialSchema(@NonNull SqlExecutor executor) {
        for (String sql : V1_STATEMENTS) {
            executor.execSQL(sql);
        }
        executor.execSQL("INSERT OR REPLACE INTO schema_meta(meta_key, meta_value) VALUES ('schema_version', '" + CURRENT_VERSION + "')");
    }

    @NonNull
    public static ZeroResult<Void> applyMigrations(int oldVersion,
                                                   int newVersion,
                                                   @NonNull Map<Integer, MigrationStep> steps,
                                                   @NonNull SqlExecutor executor) {
        if (oldVersion < 1 || newVersion < oldVersion) {
            return ZeroResult.fail(ZeroError.Code.MIGRATION_FAILED, "zero.db.schema",
                    "Invalid DB migration bounds: " + oldVersion + " -> " + newVersion);
        }
        int cursor = oldVersion;
        while (cursor < newVersion) {
            MigrationStep step = steps.get(cursor);
            if (step == null || step.toVersion != cursor + 1) {
                return ZeroResult.fail(ZeroError.Code.MIGRATION_FAILED, "zero.db.schema",
                        "Missing contiguous DB migration step from v" + cursor + " to v" + (cursor + 1));
            }
            for (String stmt : step.statements) {
                if (stmt != null && !stmt.trim().isEmpty()) {
                    executor.execSQL(stmt);
                }
            }
            cursor++;
            executor.execSQL("INSERT OR REPLACE INTO schema_meta(meta_key, meta_value) VALUES ('schema_version', '" + cursor + "')");
        }
        return ZeroResult.ok(null);
    }

    @NonNull
    public static Map<Integer, MigrationStep> registeredMigrations() {
        // v1 is initial baseline; future schema bumps add contiguous steps here (1->2, 2->3, ...).
        return Collections.unmodifiableMap(new HashMap<>());
    }
}
