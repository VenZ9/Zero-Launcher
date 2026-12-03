package net.kdt.pojavlaunch.zero.diagnostics;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import net.kdt.pojavlaunch.zero.core.ZeroError;
import net.kdt.pojavlaunch.zero.core.ZeroId;
import net.kdt.pojavlaunch.zero.core.ZeroJsonStore;
import net.kdt.pojavlaunch.zero.core.ZeroOperationLog;
import net.kdt.pojavlaunch.zero.core.ZeroResult;
import net.kdt.pojavlaunch.zero.core.ZeroSecretRedactor;
import net.kdt.pojavlaunch.zero.core.ZeroStorageRoots;
import net.kdt.pojavlaunch.zero.core.contracts.DiagnosticsContracts;
import net.kdt.pojavlaunch.zero.core.contracts.ZeroContractValidator;
import net.kdt.pojavlaunch.zero.core.contracts.ZeroSystemServices;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Bounded, non-blocking, secret-redacting structured diagnostic event store.
 * Writes events asynchronously onto a low-priority daemon thread, supports
 * multi-dimensional filtering/search, copy/export formatting, and configurable
 * retention rotation.
 */
public final class ZeroDiagnosticsStore implements ZeroSystemServices.DiagnosticsService {

    private static final String COMP = "zero.diagnostics.store";
    private static final String EVENTS_FILE = "events.jsonl";
    private static final String RETENTION_FILE = "retention_policy.json";
    private static final Gson LINE_GSON = new GsonBuilder().create();

    @Keep
    public static final class RetentionPolicy {
        public int schemaVersion = 1;
        public int maxEvents = 2500;
        public long maxFileBytes = 2L * 1024L * 1024L;
        public long maxAgeMs = 14L * 24L * 60L * 60L * 1000L;
    }

    public static final class EventFilter {
        @Nullable public DiagnosticsContracts.Severity minSeverity;
        @Nullable public String componentContains;
        @Nullable public String profileKey;
        @Nullable public String sessionId;
        @Nullable public String searchText;
        public long fromEpochMs;
        public long toEpochMs;
        public int limit = 250;
    }

    private final ZeroStorageRoots mRoots;
    private final ZeroJsonStore mJsonStore = new ZeroJsonStore();
    private final Object mFileLock = new Object();
    private final BlockingQueue<Runnable> mQueue = new LinkedBlockingQueue<>(4096);
    private final ExecutorService mWriter = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Zero-DiagWriter");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    private volatile RetentionPolicy mPolicy;

    public ZeroDiagnosticsStore(@NonNull ZeroStorageRoots roots) {
        this.mRoots = roots;
        this.mPolicy = loadRetentionPolicy();
    }

    @NonNull
    public ZeroStorageRoots getRoots() {
        return mRoots;
    }

    @NonNull
    public RetentionPolicy getRetentionPolicy() {
        return mPolicy;
    }

    @NonNull
    public ZeroResult<Void> updateRetentionPolicy(@NonNull RetentionPolicy policy) {
        if (policy.maxEvents < 50 || policy.maxFileBytes < 16 * 1024) {
            return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP,
                    "Retention limits too small (min 50 events / 16 KB)");
        }
        mPolicy = policy;
        mJsonStore.writeVersioned(new File(mRoots.diagnosticsDir(), RETENTION_FILE),
                "zero.diagnostics.retention", 1, policy);
        enforceRetentionSync();
        return ZeroResult.ok(null);
    }

    @NonNull
    @Override
    public ZeroResult<Void> recordEvent(@NonNull DiagnosticsContracts.DiagnosticEvent event) {
        return recordAsync(event);
    }

    /**
     * Validates and redacts secrets synchronously BEFORE enqueueing async persistence,
     * never blocking the caller/render thread on disk I/O.
     */
    @NonNull
    public ZeroResult<Void> recordAsync(@NonNull DiagnosticsContracts.DiagnosticEvent input) {
        DiagnosticsContracts.DiagnosticEvent copy = copyAndSanitize(input);
        ZeroResult<DiagnosticsContracts.DiagnosticEvent> valid = ZeroContractValidator.validateDiagnosticEvent(copy);
        if (valid.isFailure()) return ZeroResult.fail(valid.getError());

        if (mQueue.remainingCapacity() == 0) {
            // Drop under extreme backpressure instead of blocking render/launch threads.
            return ZeroResult.fail(ZeroError.Code.IO_ERROR, COMP, "Diagnostic async queue saturated");
        }
        mWriter.execute(() -> appendEventSync(copy));
        return ZeroResult.ok(null);
    }

    public boolean flush(long timeoutMs) {
        CountDownLatch latch = new CountDownLatch(1);
        mWriter.execute(latch::countDown);
        try {
            return latch.await(Math.max(100L, timeoutMs), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    @NonNull
    @Override
    public ZeroResult<List<DiagnosticsContracts.DiagnosticEvent>> queryRecentEvents(int limit) {
        EventFilter f = new EventFilter();
        f.limit = limit > 0 ? limit : 250;
        return queryEvents(f);
    }

    @NonNull
    public ZeroResult<List<DiagnosticsContracts.DiagnosticEvent>> queryEvents(@Nullable EventFilter filter) {
        ingestExternalSpoolIfPresent();
        List<DiagnosticsContracts.DiagnosticEvent> all = readAllStoredEvents();
        List<DiagnosticsContracts.DiagnosticEvent> matched = new ArrayList<>();

        EventFilter f = filter != null ? filter : new EventFilter();
        String compFilter = f.componentContains != null ? f.componentContains.trim().toLowerCase(Locale.ROOT) : "";
        String searchLower = f.searchText != null ? f.searchText.trim().toLowerCase(Locale.ROOT) : "";

        // Iterate newest first for responsive log browsing.
        for (int i = all.size() - 1; i >= 0; i--) {
            DiagnosticsContracts.DiagnosticEvent e = all.get(i);
            if (f.minSeverity != null && severityRank(e.severity) < severityRank(f.minSeverity)) continue;
            if (f.fromEpochMs > 0 && e.timestampEpochMs < f.fromEpochMs) continue;
            if (f.toEpochMs > 0 && e.timestampEpochMs > f.toEpochMs) continue;
            if (!compFilter.isEmpty() && (e.component == null || !e.component.toLowerCase(Locale.ROOT).contains(compFilter))) {
                continue;
            }
            if (f.profileKey != null && !f.profileKey.isEmpty() && !f.profileKey.equals(e.profileKey)) {
                continue;
            }
            if (f.sessionId != null && !f.sessionId.isEmpty() && !f.sessionId.equals(e.sessionId)) {
                continue;
            }
            if (!searchLower.isEmpty() && !matchesSearch(e, searchLower)) {
                continue;
            }
            matched.add(e);
            if (f.limit > 0 && matched.size() >= f.limit) break;
        }
        return ZeroResult.ok(matched);
    }

    @NonNull
    @Override
    public ZeroResult<DiagnosticsContracts.DiagnosticReport> buildSanitizedReport(@Nullable String sessionId) {
        EventFilter f = new EventFilter();
        f.sessionId = sessionId;
        f.limit = 400;
        List<DiagnosticsContracts.DiagnosticEvent> events = queryEvents(f).getValue();

        DiagnosticsContracts.DiagnosticReport report = new DiagnosticsContracts.DiagnosticReport();
        report.reportId = ZeroId.newReportId();
        report.generatedAtEpochMs = System.currentTimeMillis();
        report.launcherVersion = "Zero Launcher";
        report.deviceSummary = "Offline diagnostic summary";
        report.sanitized = true;
        if (events != null) report.events.addAll(events);
        report.summary = "Collected " + report.events.size() + " redacted diagnostic events.";
        return ZeroResult.ok(report);
    }

    @NonNull
    public static String formatEventsForExport(@NonNull List<DiagnosticsContracts.DiagnosticEvent> events) {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US);
        StringBuilder sb = new StringBuilder();
        for (DiagnosticsContracts.DiagnosticEvent e : events) {
            sb.append('[').append(fmt.format(new Date(e.timestampEpochMs))).append("] ")
                    .append('[').append(e.severity != null ? e.severity.name() : "INFO").append("] ")
                    .append('[').append(e.processName).append('/').append(e.component).append("] ")
                    .append(e.code).append(": ").append(ZeroSecretRedactor.redact(e.message));
            if (e.sessionId != null) sb.append(" (session=").append(e.sessionId).append(')');
            sb.append('\n');
            if (e.stackTrace != null && !e.stackTrace.isEmpty()) {
                sb.append(ZeroSecretRedactor.redact(e.stackTrace)).append('\n');
            }
        }
        return sb.toString();
    }

    public int countStoredEvents() {
        return readAllStoredEvents().size();
    }

    public void ingestExternalSpoolIfPresent() {
        File spool = mRoots.diagnosticsSpoolFile();
        if (!spool.isFile() || spool.length() == 0) return;
        File tempDrain = new File(mRoots.diagnosticsDir(), "spool_drain_" + System.nanoTime() + ".jsonl");
        synchronized (mFileLock) {
            if (!spool.renameTo(tempDrain)) return;
        }
        try (BufferedReader br = new BufferedReader(new InputStreamReader(
                new FileInputStream(tempDrain), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.trim().isEmpty()) continue;
                try {
                    DiagnosticsContracts.DiagnosticEvent evt =
                            LINE_GSON.fromJson(line, DiagnosticsContracts.DiagnosticEvent.class);
                    if (evt != null) {
                        DiagnosticsContracts.DiagnosticEvent safe = copyAndSanitize(evt);
                        if (ZeroContractValidator.validateDiagnosticEvent(safe).isSuccess()) {
                            appendEventSync(safe);
                        }
                    }
                } catch (Throwable ignored) {}
            }
        } catch (IOException ignored) {
        } finally {
            //noinspection ResultOfMethodCallIgnored
            tempDrain.delete();
        }
    }

    /** Non-blocking append directly to cross-process spool for use in {@code :game}. */
    public static void appendToSpoolAsync(@NonNull File spoolFile,
                                          @NonNull DiagnosticsContracts.DiagnosticEvent input) {
        DiagnosticsContracts.DiagnosticEvent safe = copyAndSanitize(input);
        if (ZeroContractValidator.validateDiagnosticEvent(safe).isFailure()) return;
        File parent = spoolFile.getParentFile();
        if (parent != null && !parent.exists()) //noinspection ResultOfMethodCallIgnored
            parent.mkdirs();
        try (BufferedWriter bw = new BufferedWriter(new OutputStreamWriter(
                new FileOutputStream(spoolFile, true), StandardCharsets.UTF_8))) {
            bw.write(LINE_GSON.toJson(safe));
            bw.newLine();
        } catch (IOException ignored) {}
    }

    private void appendEventSync(@NonNull DiagnosticsContracts.DiagnosticEvent event) {
        synchronized (mFileLock) {
            File file = eventsFile();
            File parent = file.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory()) {
                return;
            }
            try (BufferedWriter bw = new BufferedWriter(new OutputStreamWriter(
                    new FileOutputStream(file, true), StandardCharsets.UTF_8))) {
                bw.write(LINE_GSON.toJson(event));
                bw.newLine();
            } catch (IOException ignored) {
                return;
            }
            RetentionPolicy policy = mPolicy;
            if (file.length() > policy.maxFileBytes) {
                enforceRetentionSyncLocked(policy);
            }
        }
    }

    public void enforceRetentionSync() {
        synchronized (mFileLock) {
            enforceRetentionSyncLocked(mPolicy);
        }
    }

    private void enforceRetentionSyncLocked(@NonNull RetentionPolicy policy) {
        List<DiagnosticsContracts.DiagnosticEvent> all = readAllStoredEventsLocked();
        long minTs = System.currentTimeMillis() - policy.maxAgeMs;
        List<DiagnosticsContracts.DiagnosticEvent> kept = new ArrayList<>();
        for (DiagnosticsContracts.DiagnosticEvent e : all) {
            if (e.timestampEpochMs >= minTs) kept.add(e);
        }
        if (kept.size() > policy.maxEvents) {
            kept = kept.subList(kept.size() - policy.maxEvents, kept.size());
        }
        File file = eventsFile();
        File tmp = new File(file.getParentFile(), EVENTS_FILE + ".tmp");
        try (BufferedWriter bw = new BufferedWriter(new OutputStreamWriter(
                new FileOutputStream(tmp), StandardCharsets.UTF_8))) {
            // Trim further from oldest if serialized bytes still exceed maxFileBytes.
            int startIdx = 0;
            String[] lines = new String[kept.size()];
            long total = 0L;
            for (int i = kept.size() - 1; i >= 0; i--) {
                String json = LINE_GSON.toJson(kept.get(i));
                long len = json.getBytes(StandardCharsets.UTF_8).length + 1L;
                if (total + len > policy.maxFileBytes && total > 0) {
                    startIdx = i + 1;
                    break;
                }
                total += len;
                lines[i] = json;
            }
            for (int i = startIdx; i < lines.length; i++) {
                if (lines[i] != null) {
                    bw.write(lines[i]);
                    bw.newLine();
                }
            }
        } catch (IOException ignored) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            return;
        }
        if (file.exists()) //noinspection ResultOfMethodCallIgnored
            file.delete();
        //noinspection ResultOfMethodCallIgnored
        tmp.renameTo(file);
    }

    @NonNull
    private List<DiagnosticsContracts.DiagnosticEvent> readAllStoredEvents() {
        synchronized (mFileLock) {
            return readAllStoredEventsLocked();
        }
    }

    @NonNull
    private List<DiagnosticsContracts.DiagnosticEvent> readAllStoredEventsLocked() {
        File file = eventsFile();
        if (!file.isFile()) return Collections.emptyList();
        List<DiagnosticsContracts.DiagnosticEvent> list = new ArrayList<>();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(
                new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.trim().isEmpty()) continue;
                try {
                    DiagnosticsContracts.DiagnosticEvent e =
                            LINE_GSON.fromJson(line, DiagnosticsContracts.DiagnosticEvent.class);
                    if (e != null) list.add(e);
                } catch (Throwable ignored) {}
            }
        } catch (IOException ignored) {}
        return list;
    }

    @NonNull
    private File eventsFile() {
        return new File(mRoots.diagnosticsDir(), EVENTS_FILE);
    }

    @NonNull
    private RetentionPolicy loadRetentionPolicy() {
        ZeroResult<RetentionPolicy> res = mJsonStore.readVersioned(
                new File(mRoots.diagnosticsDir(), RETENTION_FILE),
                "zero.diagnostics.retention", 1, RetentionPolicy.class, null);
        return res.isSuccess() ? res.requireValue() : new RetentionPolicy();
    }

    @NonNull
    public static DiagnosticsContracts.DiagnosticEvent copyAndSanitize(
            @NonNull DiagnosticsContracts.DiagnosticEvent src) {
        DiagnosticsContracts.DiagnosticEvent dst = new DiagnosticsContracts.DiagnosticEvent();
        dst.schemaVersion = DiagnosticsContracts.SCHEMA_VERSION;
        dst.eventId = (src.eventId == null || src.eventId.isEmpty()) ? ZeroId.newEventId() : src.eventId;
        dst.timestampEpochMs = src.timestampEpochMs > 0 ? src.timestampEpochMs : System.currentTimeMillis();
        dst.sessionId = src.sessionId;
        dst.profileKey = src.profileKey;
        dst.processName = (src.processName == null || src.processName.isEmpty()) ? ":launcher" : src.processName;
        dst.component = (src.component == null || src.component.isEmpty()) ? "zero.launcher" : src.component;
        dst.severity = src.severity != null ? src.severity : DiagnosticsContracts.Severity.INFO;
        dst.code = (src.code == null || src.code.isEmpty()) ? "EVENT" : src.code;
        dst.message = ZeroSecretRedactor.redact(src.message);
        if (src.stackTrace != null) {
            dst.stackTrace = ZeroSecretRedactor.redact(src.stackTrace);
        }
        if (src.metadata != null) {
            for (Map.Entry<String, String> entry : src.metadata.entrySet()) {
                if (entry.getKey() != null) {
                    dst.metadata.put(entry.getKey(),
                            ZeroSecretRedactor.redactMetadataValue(entry.getKey(), entry.getValue()));
                }
            }
        }
        return dst;
    }

    private static int severityRank(@Nullable DiagnosticsContracts.Severity s) {
        if (s == null) return 0;
        switch (s) {
            case TRACE: return 0;
            case DEBUG: return 1;
            case INFO: return 2;
            case WARN: return 3;
            case ERROR: return 4;
            case FATAL: return 5;
        }
        return 0;
    }

    private static boolean matchesSearch(@NonNull DiagnosticsContracts.DiagnosticEvent e, @NonNull String needle) {
        if (e.message != null && e.message.toLowerCase(Locale.ROOT).contains(needle)) return true;
        if (e.code != null && e.code.toLowerCase(Locale.ROOT).contains(needle)) return true;
        if (e.component != null && e.component.toLowerCase(Locale.ROOT).contains(needle)) return true;
        if (e.stackTrace != null && e.stackTrace.toLowerCase(Locale.ROOT).contains(needle)) return true;
        if (e.metadata != null) {
            for (String v : e.metadata.values()) {
                if (v != null && v.toLowerCase(Locale.ROOT).contains(needle)) return true;
            }
        }
        return false;
    }
}
