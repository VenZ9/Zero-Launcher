package net.kdt.pojavlaunch.zero.diagnostics;

import android.app.ActivityManager;
import android.content.Context;
import android.os.StatFs;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.Architecture;
import net.kdt.pojavlaunch.Logger;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.multirt.MultiRTUtils;
import net.kdt.pojavlaunch.multirt.Runtime;
import net.kdt.pojavlaunch.prefs.LauncherPreferences;
import net.kdt.pojavlaunch.zero.core.ZeroId;
import net.kdt.pojavlaunch.zero.core.ZeroOperationLog;
import net.kdt.pojavlaunch.zero.core.ZeroStorageRoots;
import net.kdt.pojavlaunch.zero.core.contracts.DiagnosticsContracts;
import net.kdt.pojavlaunch.zero.core.contracts.ZeroSystemServices;
import net.kdt.pojavlaunch.zero.profiles.ZeroProfileData;

import java.io.File;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Integrates existing launcher operation logs, native {@link Logger} output, and
 * launch lifecycle transitions into {@link ZeroDiagnosticsStore} without duplicating
 * log pipelines or blocking the render thread.
 */
public final class ZeroDiagnosticsLogBridge {

    private static volatile ZeroDiagnosticsStore sStore;
    private static volatile ZeroLaunchTimelineService sTimeline;
    private static volatile boolean sLauncherHooked;
    private static volatile String sActiveSessionId;
    private static volatile String sActiveProfileKey;

    private ZeroDiagnosticsLogBridge() {}

    @NonNull
    public static synchronized ZeroDiagnosticsStore getStore(@NonNull Context ctx) {
        if (sStore == null) {
            sStore = new ZeroDiagnosticsStore(ZeroStorageRoots.fromContext(ctx));
            ZeroSystemServices.Registry.registerDiagnostics(sStore);
        }
        return sStore;
    }

    @NonNull
    public static synchronized ZeroLaunchTimelineService getTimeline(@NonNull Context ctx) {
        if (sTimeline == null) {
            sTimeline = new ZeroLaunchTimelineService(ZeroStorageRoots.fromContext(ctx), getStore(ctx));
        }
        return sTimeline;
    }

    public static synchronized void installLauncherHooks(@NonNull Context ctx) {
        if (sLauncherHooked) return;
        final ZeroDiagnosticsStore store = getStore(ctx);
        ZeroOperationLog.global().setSink(entry -> {
            DiagnosticsContracts.DiagnosticEvent evt = new DiagnosticsContracts.DiagnosticEvent();
            evt.eventId = ZeroId.newEventId();
            evt.timestampEpochMs = entry.timestampEpochMs;
            evt.sessionId = sActiveSessionId;
            evt.profileKey = sActiveProfileKey;
            evt.processName = ":launcher";
            evt.component = entry.component;
            evt.code = entry.errorCode != null ? entry.errorCode.name() : entry.operation;
            evt.message = entry.message;
            evt.severity = mapLevel(entry.level);
            store.recordAsync(evt);
        });
        sLauncherHooked = true;
    }

    /** Hooks into native {@link Logger} inside {@code :game} via async spooling. */
    @NonNull
    public static Logger.eventLogListener attachGameLoggerHook(@NonNull Context ctx,
                                                               @Nullable String profileKey,
                                                               @Nullable String sessionId) {
        final File spoolFile = ZeroStorageRoots.fromContext(ctx).diagnosticsSpoolFile();
        final String effSession = sessionId != null ? sessionId : ZeroId.newSessionId();
        sActiveSessionId = effSession;
        sActiveProfileKey = profileKey;

        emitGameSpool(spoolFile, effSession, profileKey, "game.lifecycle",
                DiagnosticsContracts.Severity.INFO, "GAME_START",
                "Game process attached diagnostic hook", DiagnosticsContracts.LaunchStage.JVM_START);

        Logger.eventLogListener listener = line -> {
            if (line == null || line.trim().isEmpty()) return;
            DiagnosticsContracts.Severity sev = classifyLineSeverity(line);
            // Keep structured telemetry signal high while filtering noise unless warn/error or key stage marker.
            DiagnosticsContracts.LaunchStage stage = classifyLineStage(line);
            if (sev == DiagnosticsContracts.Severity.INFO && stage == null) return;

            emitGameSpool(spoolFile, effSession, profileKey, "minecraft.logger",
                    sev, stage != null ? stage.name() : "MC_LOG", line, stage);
        };
        Logger.addLogListener(listener);
        return listener;
    }

    private static void emitGameSpool(@NonNull File spool,
                                      @NonNull String sessionId,
                                      @Nullable String profileKey,
                                      @NonNull String component,
                                      @NonNull DiagnosticsContracts.Severity sev,
                                      @NonNull String code,
                                      @NonNull String message,
                                      @Nullable DiagnosticsContracts.LaunchStage stage) {
        DiagnosticsContracts.DiagnosticEvent evt = new DiagnosticsContracts.DiagnosticEvent();
        evt.eventId = ZeroId.newEventId();
        evt.timestampEpochMs = System.currentTimeMillis();
        evt.sessionId = sessionId;
        evt.profileKey = profileKey;
        evt.processName = ":game";
        evt.component = component;
        evt.severity = sev;
        evt.code = code;
        evt.message = message;
        if (stage != null) evt.metadata.put("stage", stage.name());
        ZeroDiagnosticsStore.appendToSpoolAsync(spool, evt);
    }

    @NonNull
    private static DiagnosticsContracts.Severity mapLevel(@NonNull ZeroOperationLog.Level level) {
        switch (level) {
            case DEBUG: return DiagnosticsContracts.Severity.DEBUG;
            case WARN: return DiagnosticsContracts.Severity.WARN;
            case ERROR: return DiagnosticsContracts.Severity.ERROR;
            default: return DiagnosticsContracts.Severity.INFO;
        }
    }

    @NonNull
    private static DiagnosticsContracts.Severity classifyLineSeverity(@NonNull String line) {
        String lower = line.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("fatal") || lower.contains("sigsegv") || lower.contains("outofmemoryerror")) {
            return DiagnosticsContracts.Severity.FATAL;
        }
        if (lower.contains("/error]") || lower.contains("exception") || lower.contains("failed")) {
            return DiagnosticsContracts.Severity.ERROR;
        }
        if (lower.contains("/warn]")) {
            return DiagnosticsContracts.Severity.WARN;
        }
        return DiagnosticsContracts.Severity.INFO;
    }

    @Nullable
    private static DiagnosticsContracts.LaunchStage classifyLineStage(@NonNull String line) {
        String lower = line.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("opengl") || lower.contains("vulkan") || lower.contains("mobileglues")
                || lower.contains("zink") || lower.contains("glfw")) {
            return DiagnosticsContracts.LaunchStage.RENDERER_INIT;
        }
        if (lower.contains("sound engine started") || lower.contains("openal initialized")
                || lower.contains("created: ")) {
            return DiagnosticsContracts.LaunchStage.GAME_RUNNING;
        }
        if (lower.contains("stopping!")) {
            return DiagnosticsContracts.LaunchStage.EXITED;
        }
        return null;
    }

    @NonNull
    public static ZeroEnvironmentInspector.EnvironmentSnapshot captureEnvironmentSnapshot(
            @NonNull Context ctx,
            @Nullable ZeroProfileData.ProfileRecord profile) {
        ZeroEnvironmentInspector.EnvironmentSnapshot s = new ZeroEnvironmentInspector.EnvironmentSnapshot();
        s.deviceArch = Architecture.archAsString(Tools.DEVICE_ARCHITECTURE);
        s.mcVersionId = profile != null ? profile.mcVersionId : net.kdt.pojavlaunch.value.launcherprofiles.MinecraftProfile.DEFAULT_VERSION;
        s.modLoader = profile != null ? profile.modLoader : "vanilla";
        s.jvmArgs = profile != null ? profile.jvmArgs : LauncherPreferences.PREF_CUSTOM_JAVA_ARGS;
        s.allocatedRamMb = profile != null && profile.memoryMb > 0 ? profile.memoryMb : LauncherPreferences.PREF_RAM_ALLOCATION;
        s.rendererId = profile != null && profile.rendererId != null ? profile.rendererId : LauncherPreferences.PREF_DEFAULT_RENDERER;

        try {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                s.freeRamMb = (int) (mi.availMem / (1024 * 1024));
            }
        } catch (Throwable ignored) {}

        String targetRt = profile != null && profile.runtimeName != null && !"auto".equalsIgnoreCase(profile.runtimeName)
                ? profile.runtimeName : LauncherPreferences.PREF_DEFAULT_RUNTIME;
        s.runtimeName = targetRt;
        try {
            List<Runtime> rts = MultiRTUtils.getInstalledRuntimes();
            for (Runtime rt : rts) {
                if (rt != null && rt.name != null && (targetRt == null || targetRt.equals(rt.name))) {
                    s.runtimeName = rt.name;
                    s.runtimeJavaMajor = rt.javaVersion;
                    s.runtimeArch = rt.arch;
                    File rtDir = new File(Tools.MULTIRT_HOME, rt.name);
                    File javaBin = new File(rtDir, "bin/java");
                    s.runtimeBinaryExists = javaBin.isFile();
                    s.runtimeBinaryExecutable = javaBin.canExecute();
                    break;
                }
            }
        } catch (Throwable ignored) {}

        try {
            if (s.rendererId != null && !"auto".equalsIgnoreCase(s.rendererId)) {
                Tools.RenderersList renderers = Tools.getCompatibleRenderers(ctx);
                if (renderers != null && renderers.rendererIds != null) {
                    s.rendererLibraryAvailable = renderers.rendererIds.contains(s.rendererId);
                }
            }
        } catch (Throwable ignored) {}

        if (Tools.DIR_GAME_NEW != null) {
            File gameRoot = new File(Tools.DIR_GAME_NEW);
            s.storageWritable = gameRoot.exists() ? gameRoot.canWrite() : Tools.checkStorageRoot(ctx);
            try {
                StatFs stat = new StatFs(gameRoot.exists() ? gameRoot.getAbsolutePath() : ctx.getFilesDir().getAbsolutePath());
                s.freeStorageBytes = stat.getAvailableBytes();
            } catch (Throwable ignored) {}

            Set<String> modIds = new HashSet<>();
            File[] jars = new File(gameRoot, "mods").listFiles((d, n) -> n.toLowerCase(Locale.ROOT).endsWith(".jar"));
            if (jars != null) {
                for (File f : jars) {
                    String lower = f.getName().toLowerCase(Locale.ROOT);
                    modIds.add(lower);
                    int dash = lower.indexOf('-');
                    if (dash > 0) modIds.add(lower.substring(0, dash));
                }
            }
            s.installedModIds = modIds;
            if (profile != null && profile.modReferences != null) {
                for (ZeroProfileData.ModRef m : profile.modReferences) {
                    if (m != null && m.required && m.modId != null) s.declaredDependencies.add(m.modId);
                }
            }
        }
        return s;
    }
}
