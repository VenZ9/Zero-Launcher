package net.kdt.pojavlaunch.zero.extensions;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.zero.core.ZeroError;
import net.kdt.pojavlaunch.zero.core.ZeroResult;
import net.kdt.pojavlaunch.zero.core.ZeroSecretRedactor;
import net.kdt.pojavlaunch.zero.core.contracts.DiagnosticsContracts;
import net.kdt.pojavlaunch.zero.core.contracts.ExtensionContracts;
import net.kdt.pojavlaunch.zero.core.contracts.ProfileContracts;
import net.kdt.pojavlaunch.zero.core.contracts.ZeroSystemServices;

import java.util.ArrayList;
import java.util.List;

/**
 * Versioned v1 capability-checked SDK contract exposed to active declarative extensions.
 * Enforces explicit declared permissions and exposes ZERO raw tokens, credentials,
 * or unrestricted filesystem access.
 */
public final class ZeroExtensionHostSdk {

    private static final String COMP = "zero.extensions.sdk";

    public static final class SafeProfileSummary {
        public final String name;
        public final String mcVersionId;
        @Nullable public final String modLoader;
        @Nullable public final String rendererId;

        public SafeProfileSummary(@NonNull String name,
                                  @NonNull String mcVersionId,
                                  @Nullable String modLoader,
                                  @Nullable String rendererId) {
            this.name = name;
            this.mcVersionId = mcVersionId;
            this.modLoader = modLoader;
            this.rendererId = rendererId;
        }
    }

    public static final class SafeDiagnosticsSummary {
        public final int recentEventCount;
        public final int recentErrorCount;

        public SafeDiagnosticsSummary(int recentEventCount, int recentErrorCount) {
            this.recentEventCount = recentEventCount;
            this.recentErrorCount = recentErrorCount;
        }
    }

    public interface NoticeSink {
        void postNotice(@NonNull String extensionId, @NonNull String title, @NonNull String body);
    }

    private final ZeroExtensionManager mManager;
    @Nullable private NoticeSink mNoticeSink;

    public ZeroExtensionHostSdk(@NonNull ZeroExtensionManager manager) {
        this.mManager = manager;
    }

    public void setNoticeSink(@Nullable NoticeSink sink) {
        this.mNoticeSink = sink;
    }

    @NonNull
    public ZeroResult<List<SafeProfileSummary>> readProfileSummaries(@NonNull String extensionId) {
        ZeroResult<ZeroExtensionModels.InstalledExtension> guard = requireCapability(
                extensionId, ExtensionContracts.ExtensionPermission.READ_PROFILE_METADATA);
        if (guard.isFailure()) return ZeroResult.fail(guard.getError());

        ZeroSystemServices.ProfilesService profSvc = ZeroSystemServices.Registry.profiles();
        List<SafeProfileSummary> out = new ArrayList<>();
        if (profSvc != null) {
            ZeroResult<List<ProfileContracts.ProfileSnapshot>> snaps = profSvc.listProfiles();
            if (snaps.isSuccess() && snaps.getValue() != null) {
                for (ProfileContracts.ProfileSnapshot s : snaps.getValue()) {
                    out.add(new SafeProfileSummary(s.name, s.mcVersionId, s.modLoader, s.rendererId));
                }
            }
        }
        return ZeroResult.ok(out);
    }

    @NonNull
    public ZeroResult<SafeDiagnosticsSummary> readDiagnosticsOverview(@NonNull String extensionId) {
        ZeroResult<ZeroExtensionModels.InstalledExtension> guard = requireCapability(
                extensionId, ExtensionContracts.ExtensionPermission.READ_RENDERER_INFO);
        if (guard.isFailure()) return ZeroResult.fail(guard.getError());

        ZeroSystemServices.DiagnosticsService diagSvc = ZeroSystemServices.Registry.diagnostics();
        int total = 0;
        int errs = 0;
        if (diagSvc != null) {
            ZeroResult<List<DiagnosticsContracts.DiagnosticEvent>> events = diagSvc.queryRecentEvents(100);
            if (events.isSuccess() && events.getValue() != null) {
                for (DiagnosticsContracts.DiagnosticEvent e : events.getValue()) {
                    total++;
                    if (e.severity == DiagnosticsContracts.Severity.ERROR
                            || e.severity == DiagnosticsContracts.Severity.FATAL) {
                        errs++;
                    }
                }
            }
        }
        return ZeroResult.ok(new SafeDiagnosticsSummary(total, errs));
    }

    @NonNull
    public ZeroResult<Void> postSanitizedNotification(@NonNull String extensionId,
                                                      @NonNull String title,
                                                      @NonNull String message) {
        ZeroResult<ZeroExtensionModels.InstalledExtension> extRes = requireEnabled(extensionId);
        if (extRes.isFailure()) return ZeroResult.fail(extRes.getError());

        if (mNoticeSink != null) {
            mNoticeSink.postNotice(extensionId, ZeroSecretRedactor.redact(title), ZeroSecretRedactor.redact(message));
        }
        return ZeroResult.ok(null);
    }

    @NonNull
    public ZeroResult<ZeroExtensionModels.InstalledExtension> requireCapability(
            @NonNull String extensionId,
            @NonNull ExtensionContracts.ExtensionPermission permission) {
        ZeroResult<ZeroExtensionModels.InstalledExtension> extRes = requireEnabled(extensionId);
        if (extRes.isFailure()) return extRes;
        ZeroExtensionModels.InstalledExtension ext = extRes.requireValue();
        if (ext.manifest == null || ext.manifest.permissions == null
                || !ext.manifest.permissions.contains(permission)) {
            return ZeroResult.fail(ZeroError.Code.SECURITY_VIOLATION, COMP,
                    "Extension '" + extensionId + "' lacks declared permission: " + permission.name());
        }
        return extRes;
    }

    @NonNull
    private ZeroResult<ZeroExtensionModels.InstalledExtension> requireEnabled(@NonNull String extensionId) {
        ZeroResult<ZeroExtensionModels.InstalledExtension> loaded = mManager.getInstalled(extensionId);
        if (loaded.isFailure()) return loaded;
        ZeroExtensionModels.InstalledExtension ext = loaded.requireValue();
        if (ext.state != ExtensionContracts.LifecycleState.ENABLED) {
            return ZeroResult.fail(ZeroError.Code.UNAUTHORIZED_PEER, COMP,
                    "Extension is not enabled: " + extensionId + " (state=" + ext.state + ")");
        }
        return ZeroResult.ok(ext);
    }
}
