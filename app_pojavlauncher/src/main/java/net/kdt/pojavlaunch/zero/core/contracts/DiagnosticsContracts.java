package net.kdt.pojavlaunch.zero.core.contracts;

import androidx.annotation.Keep;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Versioned data contracts for Zero Diagnostics structured events,
 * launch sessions/timelines, environment findings, and sanitized reports.
 */
public final class DiagnosticsContracts {

    public static final int SCHEMA_VERSION = 1;
    public static final String CONTRACT_EVENT = "zero.diagnostics.event";
    public static final String CONTRACT_SESSION = "zero.diagnostics.session";
    public static final String CONTRACT_REPORT = "zero.diagnostics.report";

    private DiagnosticsContracts() {}

    @Keep
    public enum Severity {
        TRACE,
        DEBUG,
        INFO,
        WARN,
        ERROR,
        FATAL
    }

    @Keep
    public enum LaunchStage {
        PREFLIGHT,
        RUNTIME_CHECK,
        ASSET_CHECK,
        JVM_START,
        RENDERER_INIT,
        GAME_RUNNING,
        EXITED,
        CRASHED
    }

    @Keep
    public enum SessionOutcome {
        IN_PROGRESS,
        CLEAN_EXIT,
        NON_ZERO_EXIT,
        JAVA_CRASH,
        NATIVE_CRASH,
        KILLED_LOW_MEMORY,
        ABORTED_PREFLIGHT
    }

    @Keep
    public static final class DiagnosticEvent {
        public int schemaVersion = SCHEMA_VERSION;
        public String eventId;
        public long timestampEpochMs;
        @Nullable public String sessionId;
        @Nullable public String profileKey;
        public String processName;
        public String component;
        public Severity severity = Severity.INFO;
        public String code;
        public String message;
        public Map<String, String> metadata = new LinkedHashMap<>();
        @Nullable public String stackTrace;
    }

    @Keep
    public static final class LaunchStageRecord {
        public LaunchStage stage;
        public long timestampEpochMs;
        public boolean succeeded;
        @Nullable public String note;
    }

    @Keep
    public static final class LaunchSession {
        public int schemaVersion = SCHEMA_VERSION;
        public String sessionId;
        public String profileKey;
        public long startedAtEpochMs;
        public long finishedAtEpochMs;
        public SessionOutcome outcome = SessionOutcome.IN_PROGRESS;
        public int exitCode;
        public boolean nativeCrashSuspected;
        public List<LaunchStageRecord> stages = new ArrayList<>();
    }

    @Keep
    public static final class DiagnosticReport {
        public int schemaVersion = SCHEMA_VERSION;
        public String reportId;
        public long generatedAtEpochMs;
        public String launcherVersion;
        public String deviceSummary;
        public boolean sanitized;
        public String summary;
        @Nullable public LaunchSession session;
        public List<DiagnosticEvent> events = new ArrayList<>();
        public List<String> inspectionFindings = new ArrayList<>();
    }
}
