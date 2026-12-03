package net.kdt.pojavlaunch.zero.core.contracts;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.zero.core.ZeroArchiveSafety;
import net.kdt.pojavlaunch.zero.core.ZeroError;
import net.kdt.pojavlaunch.zero.core.ZeroId;
import net.kdt.pojavlaunch.zero.core.ZeroResult;
import net.kdt.pojavlaunch.zero.core.ZeroSecretRedactor;

import java.util.Map;

/**
 * Centralized validation for Phase 2 shared contracts. Prevents malformed,
 * secret-bearing, path-escaping, or unsupported-version payloads from crossing
 * storage or IPC boundaries.
 */
public final class ZeroContractValidator {

    private static final String COMP = "zero.contracts.validator";

    private ZeroContractValidator() {}

    @NonNull
    public static ZeroResult<ProfileContracts.ProfileSnapshot> validateProfileSnapshot(
            @Nullable ProfileContracts.ProfileSnapshot snap) {
        if (snap == null) {
            return ZeroResult.fail(ZeroError.Code.INVALID_ARGUMENT, COMP, "Profile snapshot is null");
        }
        if (snap.schemaVersion <= 0 || snap.schemaVersion > ProfileContracts.SCHEMA_VERSION) {
            return ZeroResult.fail(ZeroError.Code.UNSUPPORTED_SCHEMA_VERSION, COMP,
                    "Unsupported profile snapshot schemaVersion: " + snap.schemaVersion);
        }
        if (!ZeroId.isSafeIdentifier(snap.profileKey)) {
            return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP, "Invalid profileKey");
        }
        if (isBlank(snap.name) || isBlank(snap.mcVersionId)) {
            return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP, "Profile name and mcVersionId are required");
        }
        if (snap.bundleType == null) {
            return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP, "Profile bundleType is required");
        }
        if (snap.memoryMb < 0) {
            return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP, "Profile memoryMb cannot be negative");
        }
        if (ZeroSecretRedactor.containsPotentialSecret(snap.jvmArgs)
                || ZeroSecretRedactor.containsPotentialSecret(snap.name)) {
            return ZeroResult.fail(ZeroError.Code.SECRET_POLICY_VIOLATION, COMP,
                    "Profile fields must not contain authentication tokens or secrets");
        }
        if (snap.controlFileName != null && !snap.controlFileName.trim().isEmpty()
                && !ZeroArchiveSafety.isSafeRelativePath(snap.controlFileName)) {
            return ZeroResult.fail(ZeroError.Code.PATH_TRAVERSAL, COMP,
                    "Unsafe controlFileName path rejected", snap.controlFileName);
        }
        if (snap.contentSha256 != null && !ZeroId.isValidSha256(snap.contentSha256)) {
            return ZeroResult.fail(ZeroError.Code.CORRUPT_CHECKSUM, COMP, "Invalid profile content SHA-256");
        }
        return ZeroResult.ok(snap);
    }

    @NonNull
    public static ZeroResult<ProfileContracts.ProfileRevision> validateProfileRevision(
            @Nullable ProfileContracts.ProfileRevision rev) {
        if (rev == null) {
            return ZeroResult.fail(ZeroError.Code.INVALID_ARGUMENT, COMP, "Profile revision is null");
        }
        if (rev.schemaVersion <= 0 || rev.schemaVersion > ProfileContracts.SCHEMA_VERSION) {
            return ZeroResult.fail(ZeroError.Code.UNSUPPORTED_SCHEMA_VERSION, COMP,
                    "Unsupported profile revision schemaVersion: " + rev.schemaVersion);
        }
        if (!ZeroId.isSafeIdentifier(rev.revisionId) || !ZeroId.isSafeIdentifier(rev.profileKey)) {
            return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP, "Invalid revisionId or profileKey");
        }
        if (rev.bundleType == null || isBlank(rev.summary) || rev.createdAtEpochMs <= 0) {
            return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP, "Incomplete revision metadata");
        }
        if (!ZeroArchiveSafety.isSafeRelativePath(rev.snapshotRelativePath)) {
            return ZeroResult.fail(ZeroError.Code.PATH_TRAVERSAL, COMP, "Unsafe revision snapshot path");
        }
        if (!ZeroId.isValidSha256(rev.sha256)) {
            return ZeroResult.fail(ZeroError.Code.CORRUPT_CHECKSUM, COMP, "Revision SHA-256 is required");
        }
        return ZeroResult.ok(rev);
    }

    @NonNull
    public static ZeroResult<SyncContracts.SyncDevice> validateSyncDevice(
            @Nullable SyncContracts.SyncDevice device) {
        if (device == null) {
            return ZeroResult.fail(ZeroError.Code.INVALID_ARGUMENT, COMP, "Sync device is null");
        }
        if (device.schemaVersion <= 0 || device.schemaVersion > SyncContracts.SCHEMA_VERSION) {
            return ZeroResult.fail(ZeroError.Code.UNSUPPORTED_SCHEMA_VERSION, COMP,
                    "Unsupported sync device schemaVersion: " + device.schemaVersion);
        }
        if (!ZeroId.isSafeIdentifier(device.deviceId) || isBlank(device.displayName)) {
            return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP, "Device ID and displayName are required");
        }
        if (!ZeroId.isValidSha256(device.publicKeyFingerprint)) {
            return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP, "Valid SHA-256 key fingerprint required");
        }
        return ZeroResult.ok(device);
    }

    @NonNull
    public static ZeroResult<SyncContracts.SyncManifest> validateSyncManifest(
            @Nullable SyncContracts.SyncManifest manifest) {
        if (manifest == null) {
            return ZeroResult.fail(ZeroError.Code.INVALID_ARGUMENT, COMP, "Sync manifest is null");
        }
        if (manifest.schemaVersion <= 0 || manifest.schemaVersion > SyncContracts.SCHEMA_VERSION) {
            return ZeroResult.fail(ZeroError.Code.UNSUPPORTED_SCHEMA_VERSION, COMP,
                    "Unsupported sync manifest schemaVersion: " + manifest.schemaVersion);
        }
        if (!ZeroId.isSafeIdentifier(manifest.syncId) || !ZeroId.isSafeIdentifier(manifest.sourceDeviceId)) {
            return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP, "Invalid syncId or sourceDeviceId");
        }
        if (manifest.entries != null) {
            for (SyncContracts.SyncFileEntry entry : manifest.entries) {
                if (entry == null || entry.category == null) {
                    return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP, "Invalid sync file entry");
                }
                if (!ZeroArchiveSafety.isSafeRelativePath(entry.relativePath)) {
                    return ZeroResult.fail(ZeroError.Code.PATH_TRAVERSAL, COMP,
                            "Unsafe sync file path rejected", entry.relativePath);
                }
                if (ZeroArchiveSafety.isForbiddenCredentialPath(entry.relativePath)) {
                    return ZeroResult.fail(ZeroError.Code.SECRET_POLICY_VIOLATION, COMP,
                            "Credential paths must never enter sync manifests", entry.relativePath);
                }
                if (!ZeroId.isValidSha256(entry.sha256) || entry.sizeBytes < 0) {
                    return ZeroResult.fail(ZeroError.Code.CORRUPT_CHECKSUM, COMP,
                            "Invalid checksum or size in sync entry", entry.relativePath);
                }
            }
        }
        return ZeroResult.ok(manifest);
    }

    @NonNull
    public static ZeroResult<SyncContracts.SyncConflict> validateSyncConflict(
            @Nullable SyncContracts.SyncConflict conflict) {
        if (conflict == null) {
            return ZeroResult.fail(ZeroError.Code.INVALID_ARGUMENT, COMP, "Sync conflict is null");
        }
        if (conflict.schemaVersion <= 0 || conflict.schemaVersion > SyncContracts.SCHEMA_VERSION) {
            return ZeroResult.fail(ZeroError.Code.UNSUPPORTED_SCHEMA_VERSION, COMP,
                    "Unsupported conflict schemaVersion: " + conflict.schemaVersion);
        }
        if (!ZeroId.isSafeIdentifier(conflict.conflictId) || !ZeroId.isSafeIdentifier(conflict.syncId)) {
            return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP, "Invalid conflictId or syncId");
        }
        if (!ZeroArchiveSafety.isSafeRelativePath(conflict.relativePath)) {
            return ZeroResult.fail(ZeroError.Code.PATH_TRAVERSAL, COMP, "Unsafe conflict path");
        }
        if (conflict.binary && conflict.resolution != null && !conflict.resolution.isAllowedForBinary()) {
            return ZeroResult.fail(ZeroError.Code.CONFLICT, COMP,
                    "Binary files cannot use SAFE_MERGE strategy", conflict.relativePath);
        }
        return ZeroResult.ok(conflict);
    }

    @NonNull
    public static ZeroResult<DiagnosticsContracts.DiagnosticEvent> validateDiagnosticEvent(
            @Nullable DiagnosticsContracts.DiagnosticEvent event) {
        if (event == null) {
            return ZeroResult.fail(ZeroError.Code.INVALID_ARGUMENT, COMP, "Diagnostic event is null");
        }
        if (event.schemaVersion <= 0 || event.schemaVersion > DiagnosticsContracts.SCHEMA_VERSION) {
            return ZeroResult.fail(ZeroError.Code.UNSUPPORTED_SCHEMA_VERSION, COMP,
                    "Unsupported diagnostic event schemaVersion: " + event.schemaVersion);
        }
        if (!ZeroId.isSafeIdentifier(event.eventId)
                || isBlank(event.component)
                || isBlank(event.code)
                || isBlank(event.message)
                || isBlank(event.processName)
                || event.severity == null) {
            return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP, "Diagnostic event missing required fields");
        }
        event.message = ZeroSecretRedactor.redact(event.message);
        if (event.stackTrace != null) {
            event.stackTrace = ZeroSecretRedactor.redact(event.stackTrace);
        }
        if (event.metadata != null) {
            for (Map.Entry<String, String> entry : event.metadata.entrySet()) {
                entry.setValue(ZeroSecretRedactor.redactMetadataValue(entry.getKey(), entry.getValue()));
            }
        }
        return ZeroResult.ok(event);
    }

    @NonNull
    public static ZeroResult<DiagnosticsContracts.LaunchSession> validateLaunchSession(
            @Nullable DiagnosticsContracts.LaunchSession session) {
        if (session == null) {
            return ZeroResult.fail(ZeroError.Code.INVALID_ARGUMENT, COMP, "Launch session is null");
        }
        if (session.schemaVersion <= 0 || session.schemaVersion > DiagnosticsContracts.SCHEMA_VERSION) {
            return ZeroResult.fail(ZeroError.Code.UNSUPPORTED_SCHEMA_VERSION, COMP,
                    "Unsupported launch session schemaVersion: " + session.schemaVersion);
        }
        if (!ZeroId.isSafeIdentifier(session.sessionId)
                || !ZeroId.isSafeIdentifier(session.profileKey)
                || session.startedAtEpochMs <= 0
                || session.outcome == null) {
            return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP, "Invalid launch session fields");
        }
        return ZeroResult.ok(session);
    }

    @NonNull
    public static ZeroResult<ExtensionContracts.ExtensionManifest> validateExtensionManifest(
            @Nullable ExtensionContracts.ExtensionManifest manifest) {
        if (manifest == null) {
            return ZeroResult.fail(ZeroError.Code.INVALID_ARGUMENT, COMP, "Extension manifest is null");
        }
        if (manifest.schemaVersion <= 0 || manifest.schemaVersion > ExtensionContracts.SCHEMA_VERSION) {
            return ZeroResult.fail(ZeroError.Code.UNSUPPORTED_SCHEMA_VERSION, COMP,
                    "Unsupported extension manifest schemaVersion: " + manifest.schemaVersion);
        }
        if (!ZeroId.isValidExtensionId(manifest.extensionId)) {
            return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP, "Invalid extensionId");
        }
        if (isBlank(manifest.name) || isBlank(manifest.author) || !ZeroId.isValidSemVer(manifest.version)) {
            return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP, "Valid name, author, and SemVer version required");
        }
        if (manifest.type == null) {
            return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP, "Extension type is required");
        }
        if (manifest.compatibility != null
                && (manifest.compatibility.minExtensionApiVersion > ExtensionContracts.CURRENT_EXTENSION_API_VERSION
                || manifest.compatibility.minLauncherVersionCode > manifest.compatibility.maxLauncherVersionCode)) {
            return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP, "Incompatible extension compatibility range");
        }
        if (manifest.entryFiles != null) {
            for (String entry : manifest.entryFiles) {
                if (!ZeroArchiveSafety.isSafeRelativePath(entry)) {
                    return ZeroResult.fail(ZeroError.Code.PATH_TRAVERSAL, COMP,
                            "Unsafe extension entry file path", entry);
                }
                if (ZeroArchiveSafety.isForbiddenExtensionPayload(entry)) {
                    return ZeroResult.fail(ZeroError.Code.SECURITY_VIOLATION, COMP,
                            "Executable files are forbidden in declarative .zex extensions", entry);
                }
            }
        }
        if (manifest.packageSha256 != null && !ZeroId.isValidSha256(manifest.packageSha256)) {
            return ZeroResult.fail(ZeroError.Code.CORRUPT_CHECKSUM, COMP, "Invalid package SHA-256");
        }
        return ZeroResult.ok(manifest);
    }

    private static boolean isBlank(@Nullable String value) {
        return value == null || value.trim().isEmpty();
    }
}
