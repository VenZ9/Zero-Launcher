package net.kdt.pojavlaunch.zero.diagnostics;

import static org.junit.Assert.*;

import net.kdt.pojavlaunch.zero.core.ZeroId;
import net.kdt.pojavlaunch.zero.core.ZeroSecretRedactor;
import net.kdt.pojavlaunch.zero.core.ZeroStorageRoots;
import net.kdt.pojavlaunch.zero.core.contracts.DiagnosticsContracts;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class ZeroDiagnosticsTimelineAndLoggingTest {

    @Rule
    public TemporaryFolder tempDir = new TemporaryFolder();

    @Test
    public void filtersSearchesExportsAndRedactsSecretsBeforeDiskWrite() throws Exception {
        ZeroStorageRoots roots = new ZeroStorageRoots(tempDir.newFolder("diag_1"));
        ZeroDiagnosticsStore store = new ZeroDiagnosticsStore(roots);

        DiagnosticsContracts.DiagnosticEvent e1 = new DiagnosticsContracts.DiagnosticEvent();
        e1.eventId = ZeroId.newEventId();
        e1.timestampEpochMs = 1700000001000L;
        e1.processName = ":launcher";
        e1.component = "zero.sync";
        e1.severity = DiagnosticsContracts.Severity.INFO;
        e1.code = "SYNC_OK";
        e1.message = "Transfer complete";

        DiagnosticsContracts.DiagnosticEvent e2 = new DiagnosticsContracts.DiagnosticEvent();
        e2.eventId = ZeroId.newEventId();
        e2.timestampEpochMs = 1700000002000L;
        e2.processName = ":game";
        e2.component = "renderer.zink";
        e2.profileKey = "prof_survival";
        e2.severity = DiagnosticsContracts.Severity.ERROR;
        e2.code = "GLFW_ERR";
        e2.message = "Authorization: Bearer super_secret_999 crashed with --accessToken cli_tok_abc";
        e2.metadata.put("msaRefreshToken", "refresh_secret_555");
        e2.stackTrace = "at Foo(/data/user/0/com.zerolauncher.app/accounts/Steve.json:10)";

        assertTrue(store.recordAsync(e1).isSuccess());
        assertTrue(store.recordAsync(e2).isSuccess());
        assertTrue(store.flush(3000));

        // Verify disk JSONL file contains zero unredacted secrets!
        String rawOnDisk = new String(Files.readAllBytes(
                new java.io.File(roots.diagnosticsDir(), "events.jsonl").toPath()), StandardCharsets.UTF_8);
        assertFalse(rawOnDisk.contains("super_secret_999"));
        assertFalse(rawOnDisk.contains("cli_tok_abc"));
        assertFalse(rawOnDisk.contains("refresh_secret_555"));
        assertFalse(rawOnDisk.contains("/accounts/Steve.json"));

        // Filter by minSeverity ERROR + searchText
        ZeroDiagnosticsStore.EventFilter f = new ZeroDiagnosticsStore.EventFilter();
        f.minSeverity = DiagnosticsContracts.Severity.ERROR;
        f.searchText = "zink";
        List<DiagnosticsContracts.DiagnosticEvent> hits = store.queryEvents(f).requireValue();
        assertEquals(1, hits.size());
        assertEquals("GLFW_ERR", hits.get(0).code);

        // Formatted copy/export text remains safe
        String exported = ZeroDiagnosticsStore.formatEventsForExport(hits);
        assertTrue(exported.contains("GLFW_ERR"));
        assertFalse(exported.contains("super_secret_999"));
    }

    @Test
    public void retentionBoundsAndExternalSpoolIngestionWorkProperly() throws Exception {
        ZeroStorageRoots roots = new ZeroStorageRoots(tempDir.newFolder("diag_ret"));
        ZeroDiagnosticsStore store = new ZeroDiagnosticsStore(roots);

        ZeroDiagnosticsStore.RetentionPolicy policy = new ZeroDiagnosticsStore.RetentionPolicy();
        policy.maxEvents = 60;
        policy.maxFileBytes = 256 * 1024L;
        assertTrue(store.updateRetentionPolicy(policy).isSuccess());

        for (int i = 0; i < 95; i++) {
            DiagnosticsContracts.DiagnosticEvent evt = new DiagnosticsContracts.DiagnosticEvent();
            evt.eventId = ZeroId.newEventId();
            evt.timestampEpochMs = System.currentTimeMillis();
            evt.processName = ":launcher";
            evt.component = "test.ret";
            evt.severity = DiagnosticsContracts.Severity.INFO;
            evt.code = "EVT_" + i;
            evt.message = "Message number " + i;
            store.recordAsync(evt);
        }
        assertTrue(store.flush(3000));
        store.enforceRetentionSync();
        assertEquals(60, store.countStoredEvents());

        // Cross-process :game spool ingestion
        DiagnosticsContracts.DiagnosticEvent spoolEvt = new DiagnosticsContracts.DiagnosticEvent();
        spoolEvt.eventId = ZeroId.newEventId();
        spoolEvt.timestampEpochMs = System.currentTimeMillis();
        spoolEvt.processName = ":game";
        spoolEvt.component = "gl.driver";
        spoolEvt.severity = DiagnosticsContracts.Severity.WARN;
        spoolEvt.code = "SHADER_WARN";
        spoolEvt.message = "Shader precision warning accessToken=leak_spool_1";
        ZeroDiagnosticsStore.appendToSpoolAsync(roots.diagnosticsSpoolFile(), spoolEvt);

        ZeroDiagnosticsStore.EventFilter spoolFilter = new ZeroDiagnosticsStore.EventFilter();
        spoolFilter.componentContains = "gl.driver";
        List<DiagnosticsContracts.DiagnosticEvent> ingested = store.queryEvents(spoolFilter).requireValue();
        assertEquals(1, ingested.size());
        assertFalse(ingested.get(0).message.contains("leak_spool_1"));
    }

    @Test
    public void launchTimelineGroupsStagesAndHandlesConcurrentWrites() throws Exception {
        ZeroStorageRoots roots = new ZeroStorageRoots(tempDir.newFolder("diag_tl"));
        ZeroDiagnosticsStore store = new ZeroDiagnosticsStore(roots);
        ZeroLaunchTimelineService timeline = new ZeroLaunchTimelineService(roots, store);

        DiagnosticsContracts.LaunchSession sess = timeline.beginSession("p_modded");
        timeline.recordStage(sess.sessionId, DiagnosticsContracts.LaunchStage.RUNTIME_CHECK, true, "Java 21 OK");
        timeline.recordStage(sess.sessionId, DiagnosticsContracts.LaunchStage.RENDERER_INIT, false, "Zink Vulkan init failed");
        timeline.completeSession(sess.sessionId, DiagnosticsContracts.SessionOutcome.NATIVE_CRASH, 139, true, "SIGSEGV");
        assertTrue(store.flush(3000));

        ZeroLaunchTimelineService.CoherentTimeline built =
                timeline.buildCoherentTimeline(sess.sessionId).requireValue();
        assertEquals(DiagnosticsContracts.LaunchStage.RENDERER_INIT, built.failureStage);
        assertNotNull(built.primaryFailureEvent);
        assertTrue(built.stageGroups.size() >= 3);

        // Concurrent non-blocking stress across 8 threads
        int threads = 8;
        int perThread = 25;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch latch = new CountDownLatch(threads);
        for (int t = 0; t < threads; t++) {
            final int tid = t;
            pool.execute(() -> {
                try {
                    for (int i = 0; i < perThread; i++) {
                        DiagnosticsContracts.DiagnosticEvent e = new DiagnosticsContracts.DiagnosticEvent();
                        e.eventId = ZeroId.newEventId();
                        e.timestampEpochMs = System.currentTimeMillis();
                        e.processName = ":launcher";
                        e.component = "conc." + tid;
                        e.severity = DiagnosticsContracts.Severity.DEBUG;
                        e.code = "C_" + tid + "_" + i;
                        e.message = "Concurrent log " + i;
                        store.recordAsync(e);
                    }
                } finally {
                    latch.countDown();
                }
            });
        }
        assertTrue(latch.await(5, TimeUnit.SECONDS));
        pool.shutdownNow();
        assertTrue(store.flush(5000));
        assertTrue(store.countStoredEvents() >= threads * perThread);
    }
}
