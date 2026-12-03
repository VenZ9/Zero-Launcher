package net.kdt.pojavlaunch.zero.diagnostics;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.zero.core.ZeroError;
import net.kdt.pojavlaunch.zero.core.ZeroId;
import net.kdt.pojavlaunch.zero.core.ZeroJsonStore;
import net.kdt.pojavlaunch.zero.core.ZeroOperationLog;
import net.kdt.pojavlaunch.zero.core.ZeroResult;
import net.kdt.pojavlaunch.zero.core.ZeroStorageRoots;
import net.kdt.pojavlaunch.zero.profiles.ZeroProfileData;
import net.kdt.pojavlaunch.zero.profiles.ZeroProfileManager;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Repair Center for safe, narrowly scoped launcher fixes.
 * Enforces: preview -> backup -> user confirmation -> execute -> record -> rollback.
 */
public final class ZeroRepairCenter {

    private static final String COMP = "zero.diagnostics.repair";

    public static final String REPAIR_POINT_RUNTIME = "repair.point_runtime";
    public static final String REPAIR_CLEAN_JVM_ARGS = "repair.clean_jvm_args";
    public static final String REPAIR_SWITCH_SAFE_RENDERER = "repair.switch_safe_renderer";
    public static final String REPAIR_RESTORE_PROFILE_BACKUP = "repair.restore_profile_backup";
    public static final String REPAIR_CLEAR_STAGING = "repair.clear_staging";

    @Keep
    public static final class RepairPreview {
        public String repairId;
        public String actionType;
        public String targetProfileId;
        public String proposedChangeSummary;
        public boolean backupCreatedOnApply;
        public boolean reversible;
    }

    @Keep
    public static final class RepairRecord {
        public int schemaVersion = 1;
        public String recordId;
        public String actionType;
        public String targetProfileId;
        public long executedAtEpochMs;
        public boolean succeeded;
        public boolean rolledBack;
        @Nullable public String previousValue;
        @Nullable public String newValue;
        @Nullable public String summary;
    }

    private final ZeroStorageRoots mRoots;
    private final ZeroJsonStore mJsonStore = new ZeroJsonStore();

    public ZeroRepairCenter(@NonNull ZeroStorageRoots roots) {
        this.mRoots = roots;
    }

    @NonNull
    public RepairPreview previewCleanConflictingJvmArgs(@NonNull ZeroProfileData.ProfileRecord profile) {
        RepairPreview p = new RepairPreview();
        p.repairId = "rep_" + ZeroId.newUuid().substring(0, 8);
        p.actionType = REPAIR_CLEAN_JVM_ARGS;
        p.targetProfileId = profile.profileId;
        p.proposedChangeSummary = "Reset conflicting GC/JVM arguments on \"" + profile.name
                + "\" cleanly while backing up previous args (" + profile.jvmArgs + ").";
        p.backupCreatedOnApply = true;
        p.reversible = true;
        return p;
    }

    @NonNull
    public RepairPreview previewPointCompatibleRuntime(@NonNull ZeroProfileData.ProfileRecord profile,
                                                     @NonNull String installedRuntimeName) {
        RepairPreview p = new RepairPreview();
        p.repairId = "rep_" + ZeroId.newUuid().substring(0, 8);
        p.actionType = REPAIR_POINT_RUNTIME;
        p.targetProfileId = profile.profileId;
        p.proposedChangeSummary = "Point \"" + profile.name + "\" from '" + profile.runtimeName
                + "' to installed runtime '" + installedRuntimeName + "'.";
        p.backupCreatedOnApply = true;
        p.reversible = true;
        return p;
    }

    @NonNull
    public RepairPreview previewSwitchSafeRenderer(@NonNull ZeroProfileData.ProfileRecord profile,
                                                   @NonNull String safeRendererId) {
        RepairPreview p = new RepairPreview();
        p.repairId = "rep_" + ZeroId.newUuid().substring(0, 8);
        p.actionType = REPAIR_SWITCH_SAFE_RENDERER;
        p.targetProfileId = profile.profileId;
        p.proposedChangeSummary = "Switch \"" + profile.name + "\" renderer from '" + profile.rendererId
                + "' to safe fallback '" + safeRendererId + "'.";
        p.backupCreatedOnApply = true;
        p.reversible = true;
        return p;
    }

    @NonNull
    public ZeroResult<RepairRecord> executeConfirmedProfileRepair(
            @NonNull ZeroProfileManager profileManager,
            @NonNull String profileId,
            @NonNull String actionType,
            @Nullable String targetValue,
            boolean userConfirmed) {
        if (!userConfirmed) {
            return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP,
                    "User confirmation is required before executing repair");
        }
        ZeroResult<ZeroProfileData.ProfileRecord> loaded = profileManager.getProfile(profileId);
        if (loaded.isFailure()) return ZeroResult.fail(loaded.getError());

        ZeroProfileData.ProfileRecord current = loaded.requireValue().deepCopy();
        String prevValue;
        String nextValue;

        if (REPAIR_CLEAN_JVM_ARGS.equals(actionType)) {
            prevValue = current.jvmArgs;
            nextValue = "";
            current.jvmArgs = "";
        } else if (REPAIR_POINT_RUNTIME.equals(actionType)) {
            if (targetValue == null || targetValue.trim().isEmpty()) {
                return ZeroResult.fail(ZeroError.Code.INVALID_ARGUMENT, COMP, "Target runtime name required");
            }
            prevValue = current.runtimeName;
            nextValue = targetValue.trim();
            current.runtimeName = nextValue;
        } else if (REPAIR_SWITCH_SAFE_RENDERER.equals(actionType)) {
            prevValue = current.rendererId;
            nextValue = (targetValue == null || targetValue.trim().isEmpty()) ? "opengles_mobileglues" : targetValue.trim();
            current.rendererId = nextValue;
        } else {
            return ZeroResult.fail(ZeroError.Code.UNSUPPORTED_OPERATION, COMP, "Unsupported profile repair: " + actionType);
        }

        // Capture full backup revision BEFORE modifying profile
        ZeroResult<net.kdt.pojavlaunch.zero.core.contracts.ProfileContracts.ProfileRevision> revBak =
                profileManager.captureRevisionSnapshot(profileId, "Pre-repair backup (" + actionType + ")", null);
        if (revBak.isFailure()) return ZeroResult.fail(revBak.getError());

        ZeroResult<ZeroProfileData.ProfileRecord> saved = profileManager.updateProfile(current);
        if (saved.isFailure()) return ZeroResult.fail(saved.getError());

        RepairRecord rec = new RepairRecord();
        rec.recordId = "reprec_" + ZeroId.newUuid().substring(0, 8);
        rec.actionType = actionType;
        rec.targetProfileId = profileId;
        rec.executedAtEpochMs = System.currentTimeMillis();
        rec.succeeded = true;
        rec.rolledBack = false;
        rec.previousValue = prevValue;
        rec.newValue = nextValue;
        rec.summary = "Executed " + actionType + " (backup=" + revBak.requireValue().revisionId + ")";
        mJsonStore.writeVersioned(recordFile(rec.recordId), "zero.diagnostics.repair_record", 1, rec);
        ZeroOperationLog.global().info(COMP, "execute", rec.summary);
        return ZeroResult.ok(rec);
    }

    @NonNull
    public ZeroResult<Void> rollbackRepair(@NonNull ZeroProfileManager profileManager,
                                           @NonNull String repairRecordId) {
        ZeroResult<RepairRecord> loaded = mJsonStore.readVersioned(
                recordFile(repairRecordId), "zero.diagnostics.repair_record", 1, RepairRecord.class, null);
        if (loaded.isFailure()) return ZeroResult.fail(loaded.getError());
        RepairRecord rec = loaded.requireValue();
        if (rec.rolledBack) {
            return ZeroResult.fail(ZeroError.Code.CONFLICT, COMP, "Repair already rolled back");
        }
        ZeroResult<ZeroProfileData.ProfileRecord> profRes = profileManager.getProfile(rec.targetProfileId);
        if (profRes.isFailure()) return ZeroResult.fail(profRes.getError());

        ZeroProfileData.ProfileRecord prof = profRes.requireValue().deepCopy();
        if (REPAIR_CLEAN_JVM_ARGS.equals(rec.actionType)) {
            prof.jvmArgs = rec.previousValue;
        } else if (REPAIR_POINT_RUNTIME.equals(rec.actionType)) {
            prof.runtimeName = rec.previousValue;
        } else if (REPAIR_SWITCH_SAFE_RENDERER.equals(rec.actionType)) {
            prof.rendererId = rec.previousValue;
        } else {
            return ZeroResult.fail(ZeroError.Code.UNSUPPORTED_OPERATION, COMP, "Cannot rollback non-reversible repair");
        }

        ZeroResult<ZeroProfileData.ProfileRecord> saved = profileManager.updateProfile(prof);
        if (saved.isFailure()) return ZeroResult.fail(saved.getError());
        rec.rolledBack = true;
        mJsonStore.writeVersioned(recordFile(rec.recordId), "zero.diagnostics.repair_record", 1, rec);
        ZeroOperationLog.global().info(COMP, "rollback", "Rolled back repair " + rec.recordId);
        return ZeroResult.ok(null);
    }

    @NonNull
    public List<RepairRecord> listRepairHistory() {
        File dir = repairHistoryDir();
        if (!dir.exists()) return Collections.emptyList();
        File[] files = dir.listFiles((d, n) -> n.endsWith(".json"));
        if (files == null || files.length == 0) return Collections.emptyList();
        Arrays.sort(files);
        List<RepairRecord> out = new ArrayList<>();
        for (File f : files) {
            ZeroResult<RepairRecord> r = mJsonStore.readVersioned(f, "zero.diagnostics.repair_record", 1, RepairRecord.class, null);
            if (r.isSuccess()) out.add(r.requireValue());
        }
        out.sort((a, b) -> Long.compare(b.executedAtEpochMs, a.executedAtEpochMs));
        return out;
    }

    @NonNull
    private File repairHistoryDir() {
        return new File(mRoots.diagnosticsDir(), "repairs");
    }

    @NonNull
    private File recordFile(@NonNull String recordId) {
        return new File(repairHistoryDir(), ZeroId.sanitizeSlug(recordId, "rep") + ".json");
    }
}
