package net.kdt.pojavlaunch.zero.core.contracts;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.zero.core.ZeroResult;

import java.util.List;

/**
 * Clean service boundary interfaces separating the four Zero subsystems cleanly
 * so UI layers and later implementation phases share stable contracts without
 * cross-module spaghetti.
 */
public final class ZeroSystemServices {

    private ZeroSystemServices() {}

    public interface ProfilesService {
        @NonNull ZeroResult<List<ProfileContracts.ProfileSnapshot>> listProfiles();
        @NonNull ZeroResult<ProfileContracts.ProfileSnapshot> validateProfileSnapshot(@NonNull ProfileContracts.ProfileSnapshot snapshot);
        @NonNull ZeroResult<List<ProfileContracts.ProfileRevision>> listRevisions(@NonNull String profileKey);
    }

    public interface SyncService {
        @NonNull ZeroResult<List<SyncContracts.SyncDevice>> listPairedDevices();
        @NonNull ZeroResult<SyncContracts.SyncManifest> buildLocalManifest(@NonNull List<SyncContracts.SyncCategory> categories);
        @NonNull ZeroResult<List<SyncContracts.SyncHistoryRecord>> listHistory();
    }

    public interface DiagnosticsService {
        @NonNull ZeroResult<Void> recordEvent(@NonNull DiagnosticsContracts.DiagnosticEvent event);
        @NonNull ZeroResult<List<DiagnosticsContracts.DiagnosticEvent>> queryRecentEvents(int limit);
        @NonNull ZeroResult<DiagnosticsContracts.DiagnosticReport> buildSanitizedReport(@Nullable String sessionId);
    }

    public interface ExtensionsService {
        @NonNull ZeroResult<List<ExtensionContracts.ExtensionLifecycleRecord>> listExtensions();
        @NonNull ZeroResult<ExtensionContracts.ExtensionManifest> validateManifest(@NonNull ExtensionContracts.ExtensionManifest manifest);
    }

    /**
     * Thread-safe foundation registry holding service implementations registered by
     * Phases 3–9 without hardwiring launch-path dependencies in Phase 2.
     */
    public static final class Registry {
        private static volatile ProfilesService sProfiles;
        private static volatile SyncService sSync;
        private static volatile DiagnosticsService sDiagnostics;
        private static volatile ExtensionsService sExtensions;

        private Registry() {}

        public static void registerProfiles(@Nullable ProfilesService service) { sProfiles = service; }
        public static void registerSync(@Nullable SyncService service) { sSync = service; }
        public static void registerDiagnostics(@Nullable DiagnosticsService service) { sDiagnostics = service; }
        public static void registerExtensions(@Nullable ExtensionsService service) { sExtensions = service; }

        @Nullable public static ProfilesService profiles() { return sProfiles; }
        @Nullable public static SyncService sync() { return sSync; }
        @Nullable public static DiagnosticsService diagnostics() { return sDiagnostics; }
        @Nullable public static ExtensionsService extensions() { return sExtensions; }

        public static void clearAll() {
            sProfiles = null;
            sSync = null;
            sDiagnostics = null;
            sExtensions = null;
        }
    }
}
