package net.kdt.pojavlaunch.zero.profiles;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.zero.core.ZeroError;
import net.kdt.pojavlaunch.zero.core.ZeroOperationLog;
import net.kdt.pojavlaunch.zero.core.ZeroResult;
import net.kdt.pojavlaunch.zero.core.contracts.ProfileContracts;

import java.util.List;

/**
 * Manages versioned profile revision snapshots, history inspection, revision-to-revision
 * diffs, restore previews, and transactional restore with automatic rollback on failure.
 */
public final class ZeroProfileRevisionService {

    private static final String COMP = "zero.profiles.revisions";

    public static final class RestorePreview {
        @NonNull public final String profileId;
        @NonNull public final ProfileContracts.ProfileRevision targetRevision;
        @NonNull public final ZeroProfileData.ProfileComparison diffFromCurrent;

        public RestorePreview(@NonNull String profileId,
                              @NonNull ProfileContracts.ProfileRevision targetRevision,
                              @NonNull ZeroProfileData.ProfileComparison diffFromCurrent) {
            this.profileId = profileId;
            this.targetRevision = targetRevision;
            this.diffFromCurrent = diffFromCurrent;
        }
    }

    public static final class RestoreOutcome {
        @NonNull public final ZeroProfileData.ProfileRecord restoredProfile;
        @NonNull public final ProfileContracts.ProfileRevision safetyBackupRevision;

        public RestoreOutcome(@NonNull ZeroProfileData.ProfileRecord restoredProfile,
                              @NonNull ProfileContracts.ProfileRevision safetyBackupRevision) {
            this.restoredProfile = restoredProfile;
            this.safetyBackupRevision = safetyBackupRevision;
        }
    }

    private final ZeroProfileManager mManager;

    public ZeroProfileRevisionService(@NonNull ZeroProfileManager manager) {
        this.mManager = manager;
    }

    @NonNull
    public ZeroResult<ProfileContracts.ProfileRevision> createSnapshot(@NonNull String profileId,
                                                                       @NonNull String summary,
                                                                       @Nullable String parentRevisionId) {
        return mManager.captureRevisionSnapshot(profileId, summary, parentRevisionId);
    }

    @NonNull
    public ZeroResult<List<ProfileContracts.ProfileRevision>> getHistory(@NonNull String profileId) {
        return mManager.listRevisions(profileId);
    }

    @NonNull
    public ZeroResult<ZeroProfileData.ProfileComparison> diffRevisions(@NonNull String profileId,
                                                                       @NonNull String leftRevisionId,
                                                                       @NonNull String rightRevisionId) {
        ZeroResult<ZeroProfileData.ProfileRecord> leftRes = mManager.readRevisionSnapshot(profileId, leftRevisionId);
        if (leftRes.isFailure()) return ZeroResult.fail(leftRes.getError());
        ZeroResult<ZeroProfileData.ProfileRecord> rightRes = mManager.readRevisionSnapshot(profileId, rightRevisionId);
        if (rightRes.isFailure()) return ZeroResult.fail(rightRes.getError());
        return ZeroResult.ok(ZeroProfileManager.compareRecords(leftRes.requireValue(), rightRes.requireValue()));
    }

    @NonNull
    public ZeroResult<RestorePreview> previewRestore(@NonNull String profileId, @NonNull String revisionId) {
        ZeroResult<ZeroProfileData.ProfileRecord> currentRes = mManager.getProfile(profileId);
        if (currentRes.isFailure()) return ZeroResult.fail(currentRes.getError());

        ZeroResult<ZeroProfileData.ProfileRecord> revDataRes = mManager.readRevisionSnapshot(profileId, revisionId);
        if (revDataRes.isFailure()) return ZeroResult.fail(revDataRes.getError());

        ZeroResult<List<ProfileContracts.ProfileRevision>> historyRes = mManager.listRevisions(profileId);
        ProfileContracts.ProfileRevision matchedMeta = null;
        if (historyRes.isSuccess()) {
            for (ProfileContracts.ProfileRevision r : historyRes.requireValue()) {
                if (revisionId.equals(r.revisionId)) {
                    matchedMeta = r;
                    break;
                }
            }
        }
        if (matchedMeta == null) {
            return ZeroResult.fail(ZeroError.Code.NOT_FOUND, COMP, "Revision metadata not found: " + revisionId);
        }
        ZeroProfileData.ProfileComparison diff = ZeroProfileManager.compareRecords(
                currentRes.requireValue(), revDataRes.requireValue());
        return ZeroResult.ok(new RestorePreview(profileId, matchedMeta, diff));
    }

    @NonNull
    public ZeroResult<RestoreOutcome> restoreRevisionWithBackup(@NonNull String profileId,
                                                                @NonNull String revisionId,
                                                                @Nullable PostRestoreHook postHook) {
        ZeroResult<ZeroProfileData.ProfileRecord> previousRes = mManager.getProfile(profileId);
        if (previousRes.isFailure()) return ZeroResult.fail(previousRes.getError());
        ZeroProfileData.ProfileRecord previousState = previousRes.requireValue().deepCopy();

        ZeroResult<ZeroProfileData.ProfileRecord> targetRes = mManager.readRevisionSnapshot(profileId, revisionId);
        if (targetRes.isFailure()) return ZeroResult.fail(targetRes.getError());

        // Capture a safety backup revision BEFORE overwriting active profile state.
        ZeroResult<ProfileContracts.ProfileRevision> backupRes = mManager.captureRevisionSnapshot(
                profileId, "Auto-backup before restoring " + revisionId, revisionId);
        if (backupRes.isFailure()) return ZeroResult.fail(backupRes.getError());

        ZeroProfileData.ProfileRecord candidate = targetRes.requireValue().deepCopy();
        candidate.profileId = profileId;
        ZeroResult<ZeroProfileData.ProfileRecord> saved = mManager.updateProfile(candidate);
        if (saved.isFailure()) {
            return ZeroResult.fail(saved.getError());
        }

        if (postHook != null) {
            ZeroResult<Void> hookRes = postHook.onRestored(saved.requireValue());
            if (hookRes.isFailure()) {
                // Roll back the active profile to exact pre-restore state.
                mManager.updateProfile(previousState);
                ZeroOperationLog.global().error(hookRes.getError(), "restore_rollback");
                return ZeroResult.fail(hookRes.getError());
            }
        }

        ZeroOperationLog.global().info(COMP, "restore",
                "Restored revision " + revisionId + " for profile " + profileId);
        return ZeroResult.ok(new RestoreOutcome(saved.requireValue(), backupRes.requireValue()));
    }

    public interface PostRestoreHook {
        @NonNull ZeroResult<Void> onRestored(@NonNull ZeroProfileData.ProfileRecord restored);
    }
}
