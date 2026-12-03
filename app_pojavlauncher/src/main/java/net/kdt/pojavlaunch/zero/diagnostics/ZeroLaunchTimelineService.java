package net.kdt.pojavlaunch.zero.diagnostics;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.zero.core.ZeroId;
import net.kdt.pojavlaunch.zero.core.ZeroJsonStore;
import net.kdt.pojavlaunch.zero.core.ZeroResult;
import net.kdt.pojavlaunch.zero.core.ZeroSecretRedactor;
import net.kdt.pojavlaunch.zero.core.ZeroStorageRoots;
import net.kdt.pojavlaunch.zero.core.contracts.DiagnosticsContracts;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Manages stage-by-stage launch session timelines and groups structured
 * diagnostic events into coherent stages, linking failures cleanly to the
 * failing stage.
 */
public final class ZeroLaunchTimelineService {

    public static final class TimelineStageGroup {
        @NonNull public final DiagnosticsContracts.LaunchStage stage;
        @Nullable public final DiagnosticsContracts.LaunchStageRecord stageRecord;
        @NonNull public final List<DiagnosticsContracts.DiagnosticEvent> events = new ArrayList<>();
        public boolean hasErrors;

        public TimelineStageGroup(@NonNull DiagnosticsContracts.LaunchStage stage,
                                  @Nullable DiagnosticsContracts.LaunchStageRecord stageRecord) {
            this.stage = stage;
            this.stageRecord = stageRecord;
        }
    }

    public static final class CoherentTimeline {
        @NonNull public final DiagnosticsContracts.LaunchSession session;
        @NonNull public final List<TimelineStageGroup> stageGroups = new ArrayList<>();
        @Nullable public DiagnosticsContracts.LaunchStage failureStage;
        @Nullable public DiagnosticsContracts.DiagnosticEvent primaryFailureEvent;

        public CoherentTimeline(@NonNull DiagnosticsContracts.LaunchSession session) {
            this.session = session;
        }
    }

    private final ZeroStorageRoots mRoots;
    private final ZeroDiagnosticsStore mEventStore;
    private final ZeroJsonStore mJsonStore = new ZeroJsonStore();

    public ZeroLaunchTimelineService(@NonNull ZeroStorageRoots roots,
                                     @NonNull ZeroDiagnosticsStore eventStore) {
        this.mRoots = roots;
        this.mEventStore = eventStore;
    }

    @NonNull
    public DiagnosticsContracts.LaunchSession beginSession(@NonNull String profileKey) {
        DiagnosticsContracts.LaunchSession s = new DiagnosticsContracts.LaunchSession();
        s.sessionId = ZeroId.newSessionId();
        s.profileKey = ZeroId.sanitizeSlug(profileKey, "default");
        s.startedAtEpochMs = System.currentTimeMillis();
        s.outcome = DiagnosticsContracts.SessionOutcome.IN_PROGRESS;
        saveSession(s);
        emitStageEvent(s, DiagnosticsContracts.LaunchStage.PREFLIGHT, DiagnosticsContracts.Severity.INFO,
                "SESSION_BEGIN", "Launch session started for profile " + s.profileKey);
        return s;
    }

    public synchronized void recordStage(@NonNull String sessionId,
                                         @NonNull DiagnosticsContracts.LaunchStage stage,
                                         boolean succeeded,
                                         @Nullable String note) {
        DiagnosticsContracts.LaunchSession s = loadSession(sessionId);
        if (s == null) return;
        DiagnosticsContracts.LaunchStageRecord rec = new DiagnosticsContracts.LaunchStageRecord();
        rec.stage = stage;
        rec.timestampEpochMs = System.currentTimeMillis();
        rec.succeeded = succeeded;
        rec.note = note != null ? ZeroSecretRedactor.redact(note) : null;
        s.stages.add(rec);
        saveSession(s);

        DiagnosticsContracts.Severity sev = succeeded
                ? DiagnosticsContracts.Severity.INFO
                : DiagnosticsContracts.Severity.ERROR;
        emitStageEvent(s, stage, sev, "STAGE_" + stage.name(),
                note != null ? note : ("Stage " + stage.name() + (succeeded ? " succeeded" : " failed")));
    }

    public synchronized void completeSession(@NonNull String sessionId,
                                             @NonNull DiagnosticsContracts.SessionOutcome outcome,
                                             int exitCode,
                                             boolean nativeCrashSuspected,
                                             @Nullable String note) {
        DiagnosticsContracts.LaunchSession s = loadSession(sessionId);
        if (s == null) return;
        s.finishedAtEpochMs = System.currentTimeMillis();
        s.outcome = outcome;
        s.exitCode = exitCode;
        s.nativeCrashSuspected = nativeCrashSuspected;
        DiagnosticsContracts.LaunchStage finalStage =
                (outcome == DiagnosticsContracts.SessionOutcome.CLEAN_EXIT)
                        ? DiagnosticsContracts.LaunchStage.EXITED
                        : DiagnosticsContracts.LaunchStage.CRASHED;
        DiagnosticsContracts.LaunchStageRecord rec = new DiagnosticsContracts.LaunchStageRecord();
        rec.stage = finalStage;
        rec.timestampEpochMs = s.finishedAtEpochMs;
        rec.succeeded = outcome == DiagnosticsContracts.SessionOutcome.CLEAN_EXIT;
        rec.note = note != null ? ZeroSecretRedactor.redact(note) : outcome.name();
        s.stages.add(rec);
        saveSession(s);

        emitStageEvent(s, finalStage,
                rec.succeeded ? DiagnosticsContracts.Severity.INFO : DiagnosticsContracts.Severity.FATAL,
                "SESSION_END",
                "Session ended: " + outcome.name() + " (exitCode=" + exitCode + ")");
    }

    @NonNull
    public List<DiagnosticsContracts.LaunchSession> listRecentSessions(int limit) {
        File dir = sessionsDir();
        if (!dir.exists()) return Collections.emptyList();
        File[] files = dir.listFiles((d, name) -> name.endsWith(".json"));
        if (files == null || files.length == 0) return Collections.emptyList();
        Arrays.sort(files);
        List<DiagnosticsContracts.LaunchSession> all = new ArrayList<>();
        for (File f : files) {
            ZeroResult<DiagnosticsContracts.LaunchSession> r = mJsonStore.readVersioned(
                    f, DiagnosticsContracts.CONTRACT_SESSION, DiagnosticsContracts.SCHEMA_VERSION,
                    DiagnosticsContracts.LaunchSession.class, null);
            if (r.isSuccess()) all.add(r.requireValue());
        }
        all.sort((a, b) -> Long.compare(b.startedAtEpochMs, a.startedAtEpochMs));
        if (limit > 0 && all.size() > limit) return all.subList(0, limit);
        return all;
    }

    @NonNull
    public ZeroResult<CoherentTimeline> buildCoherentTimeline(@NonNull String sessionId) {
        DiagnosticsContracts.LaunchSession session = loadSession(sessionId);
        if (session == null) {
            return ZeroResult.fail(net.kdt.pojavlaunch.zero.core.ZeroError.Code.NOT_FOUND,
                    "zero.diagnostics.timeline", "Launch session not found: " + sessionId);
        }

        ZeroDiagnosticsStore.EventFilter filter = new ZeroDiagnosticsStore.EventFilter();
        filter.sessionId = sessionId;
        filter.limit = 1000;
        List<DiagnosticsContracts.DiagnosticEvent> events = new ArrayList<>(mEventStore.queryEvents(filter).getValue());
        // Order chronologically inside timeline
        events.sort((a, b) -> Long.compare(a.timestampEpochMs, b.timestampEpochMs));

        CoherentTimeline timeline = new CoherentTimeline(session);
        Map<DiagnosticsContracts.LaunchStage, TimelineStageGroup> byStage = new LinkedHashMap<>();
        for (DiagnosticsContracts.LaunchStageRecord sr : session.stages) {
            if (!sr.succeeded && timeline.failureStage == null) {
                timeline.failureStage = sr.stage;
            }
            byStage.computeIfAbsent(sr.stage, st -> new TimelineStageGroup(st, sr));
        }

        for (DiagnosticsContracts.DiagnosticEvent evt : events) {
            DiagnosticsContracts.LaunchStage stage = inferStage(evt, session);
            TimelineStageGroup grp = byStage.computeIfAbsent(stage, st -> new TimelineStageGroup(st, null));
            grp.events.add(evt);
            if (evt.severity == DiagnosticsContracts.Severity.ERROR
                    || evt.severity == DiagnosticsContracts.Severity.FATAL) {
                grp.hasErrors = true;
                if (timeline.primaryFailureEvent == null) {
                    timeline.primaryFailureEvent = evt;
                    if (timeline.failureStage == null) timeline.failureStage = stage;
                }
            }
        }

        timeline.stageGroups.addAll(byStage.values());
        return ZeroResult.ok(timeline);
    }

    @Nullable
    public DiagnosticsContracts.LaunchSession loadSession(@NonNull String sessionId) {
        File f = sessionFile(sessionId);
        ZeroResult<DiagnosticsContracts.LaunchSession> res = mJsonStore.readVersioned(
                f, DiagnosticsContracts.CONTRACT_SESSION, DiagnosticsContracts.SCHEMA_VERSION,
                DiagnosticsContracts.LaunchSession.class, null);
        return res.isSuccess() ? res.requireValue() : null;
    }

    private void saveSession(@NonNull DiagnosticsContracts.LaunchSession s) {
        mJsonStore.writeVersioned(sessionFile(s.sessionId),
                DiagnosticsContracts.CONTRACT_SESSION, DiagnosticsContracts.SCHEMA_VERSION, s);
    }

    private void emitStageEvent(@NonNull DiagnosticsContracts.LaunchSession s,
                                @NonNull DiagnosticsContracts.LaunchStage stage,
                                @NonNull DiagnosticsContracts.Severity severity,
                                @NonNull String code,
                                @NonNull String msg) {
        DiagnosticsContracts.DiagnosticEvent evt = new DiagnosticsContracts.DiagnosticEvent();
        evt.eventId = ZeroId.newEventId();
        evt.timestampEpochMs = System.currentTimeMillis();
        evt.sessionId = s.sessionId;
        evt.profileKey = s.profileKey;
        evt.processName = ":launcher";
        evt.component = "launch.timeline";
        evt.severity = severity;
        evt.code = code;
        evt.message = msg;
        evt.metadata.put("stage", stage.name());
        mEventStore.recordAsync(evt);
    }

    @NonNull
    private static DiagnosticsContracts.LaunchStage inferStage(@NonNull DiagnosticsContracts.DiagnosticEvent evt,
                                                             @NonNull DiagnosticsContracts.LaunchSession session) {
        if (evt.metadata != null && evt.metadata.containsKey("stage")) {
            try {
                return DiagnosticsContracts.LaunchStage.valueOf(evt.metadata.get("stage"));
            } catch (IllegalArgumentException ignored) {}
        }
        String comp = evt.component != null ? evt.component.toLowerCase(java.util.Locale.ROOT) : "";
        if (comp.contains("runtime")) return DiagnosticsContracts.LaunchStage.RUNTIME_CHECK;
        if (comp.contains("download")) return DiagnosticsContracts.LaunchStage.ASSET_CHECK;
        if (comp.contains("renderer") || comp.contains("gl")) return DiagnosticsContracts.LaunchStage.RENDERER_INIT;
        if (!session.stages.isEmpty()) {
            return session.stages.get(session.stages.size() - 1).stage;
        }
        return DiagnosticsContracts.LaunchStage.PREFLIGHT;
    }

    @NonNull
    private File sessionsDir() {
        return new File(mRoots.diagnosticsDir(), "sessions");
    }

    @NonNull
    private File sessionFile(@NonNull String sessionId) {
        return new File(sessionsDir(), ZeroId.sanitizeSlug(sessionId, "sess") + ".json");
    }
}
