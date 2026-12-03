package net.kdt.pojavlaunch.zero.core;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class ZeroDatabaseSchemaTest {

    @Test
    public void initialSchemaCreatesAllRequiredTablesAndSchemaMeta() {
        List<String> executed = new ArrayList<>();
        ZeroDatabaseSchema.applyInitialSchema(executed::add);

        String joined = String.join("\n", executed);
        assertTrue(joined.contains("CREATE TABLE IF NOT EXISTS schema_meta"));
        assertTrue(joined.contains("CREATE TABLE IF NOT EXISTS profile_revisions"));
        assertTrue(joined.contains("CREATE TABLE IF NOT EXISTS sync_devices"));
        assertTrue(joined.contains("CREATE TABLE IF NOT EXISTS sync_history"));
        assertTrue(joined.contains("CREATE TABLE IF NOT EXISTS sync_conflicts"));
        assertTrue(joined.contains("CREATE TABLE IF NOT EXISTS diagnostic_events"));
        assertTrue(joined.contains("CREATE TABLE IF NOT EXISTS launch_timelines"));
        assertTrue(joined.contains("CREATE TABLE IF NOT EXISTS extensions"));
        assertTrue(joined.contains("VALUES ('schema_version', '1')"));
    }

    @Test
    public void forwardMigrationAppliesContiguousStepsAndRejectsGaps() {
        Map<Integer, ZeroDatabaseSchema.MigrationStep> steps = new HashMap<>();
        steps.put(1, new ZeroDatabaseSchema.MigrationStep(1, 2,
                Collections.singletonList("ALTER TABLE extensions ADD COLUMN channel TEXT")));
        steps.put(2, new ZeroDatabaseSchema.MigrationStep(2, 3,
                Collections.singletonList("CREATE INDEX IF NOT EXISTS idx_ext_type ON extensions(ext_type)")));

        List<String> executed = new ArrayList<>();
        ZeroResult<Void> ok = ZeroDatabaseSchema.applyMigrations(1, 3, steps, executed::add);
        assertTrue(ok.isSuccess());
        assertEquals(4, executed.size());
        assertTrue(executed.get(1).contains("'schema_version', '2'"));
        assertTrue(executed.get(3).contains("'schema_version', '3'"));

        // Gap at version 3 -> 4 must fail cleanly.
        ZeroResult<Void> gap = ZeroDatabaseSchema.applyMigrations(1, 4, steps, executed::add);
        assertTrue(gap.isFailure());
        assertEquals(ZeroError.Code.MIGRATION_FAILED, gap.getError().code);
    }
}
