package net.kdt.pojavlaunch.zero.profiles;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.zero.core.ZeroError;
import net.kdt.pojavlaunch.zero.core.ZeroId;
import net.kdt.pojavlaunch.zero.core.ZeroJsonStore;
import net.kdt.pojavlaunch.zero.core.ZeroOperationLog;
import net.kdt.pojavlaunch.zero.core.ZeroResult;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure-Java bridge handling linking, pre-apply validation, reversible backup,
 * and safe application of Zero Profiles onto launcher instances via an abstracted
 * {@link InstanceStore}. Does not duplicate instance management logic.
 */
public final class ZeroProfileLinkService {

    private static final String COMP = "zero.profiles.link";
    public static final String CONTRACT_INSTANCE_BACKUP = "zero.profile.instance_backup";

    @Keep
    public static final class InstanceDescriptor {
        public String instanceKey;
        public String name;
        public String lastVersionId;
        @Nullable public String javaDir;
        @Nullable public String javaArgs;
        @Nullable public String rendererName;
        @Nullable public String controlFile;
        @Nullable public String gameDirPath;
        public Map<String, String> optionsSnapshot = new LinkedHashMap<>();

        public InstanceDescriptor deepCopy() {
            InstanceDescriptor d = new InstanceDescriptor();
            d.instanceKey = instanceKey;
            d.name = name;
            d.lastVersionId = lastVersionId;
            d.javaDir = javaDir;
            d.javaArgs = javaArgs;
            d.rendererName = rendererName;
            d.controlFile = controlFile;
            d.gameDirPath = gameDirPath;
            d.optionsSnapshot.putAll(optionsSnapshot);
            return d;
        }
    }

    @Keep
    public static final class InstanceBackup {
        public int schemaVersion = 1;
        public String instanceKey;
        public String appliedProfileId;
        public long capturedAtEpochMs;
        public InstanceDescriptor previousState;
    }

    public interface InstanceStore {
        @Nullable InstanceDescriptor findInstance(@NonNull String instanceKey);
        @NonNull List<InstanceDescriptor> listInstances();
        @NonNull ZeroResult<InstanceDescriptor> createCompatibleInstance(@NonNull ZeroProfileData.ProfileRecord profile);
        @NonNull ZeroResult<Void> updateInstanceFields(@NonNull InstanceDescriptor updated);
    }

    private final ZeroProfileManager mProfileManager;
    private final ZeroJsonStore mJsonStore;

    public ZeroProfileLinkService(@NonNull ZeroProfileManager profileManager) {
        this(profileManager, new ZeroJsonStore());
    }

    public ZeroProfileLinkService(@NonNull ZeroProfileManager profileManager,
                                  @NonNull ZeroJsonStore jsonStore) {
        this.mProfileManager = profileManager;
        this.mJsonStore = jsonStore;
    }

    @NonNull
    public ZeroResult<ZeroProfileData.ProfileRecord> linkToExistingInstance(@NonNull String profileId,
                                                                            @NonNull String instanceKey,
                                                                            @NonNull InstanceStore store) {
        ZeroResult<ZeroProfileData.ProfileRecord> profRes = mProfileManager.getProfile(profileId);
        if (profRes.isFailure()) return profRes;
        InstanceDescriptor inst = store.findInstance(instanceKey);
        if (inst == null) {
            return ZeroResult.fail(ZeroError.Code.NOT_FOUND, COMP,
                    "Target instance not found: " + instanceKey);
        }
        ZeroProfileData.ProfileRecord updated = profRes.requireValue().deepCopy();
        updated.linkedInstanceKey = inst.instanceKey;
        ZeroOperationLog.global().info(COMP, "link",
                "Linked profile " + profileId + " -> instance " + instanceKey);
        return mProfileManager.updateProfile(updated);
    }

    @NonNull
    public ZeroResult<InstanceDescriptor> createAndLinkCompatibleInstance(@NonNull String profileId,
                                                                          @NonNull InstanceStore store) {
        ZeroResult<ZeroProfileData.ProfileRecord> profRes = mProfileManager.getProfile(profileId);
        if (profRes.isFailure()) return ZeroResult.fail(profRes.getError());
        ZeroProfileData.ProfileRecord profile = profRes.requireValue();

        ZeroResult<InstanceDescriptor> created = store.createCompatibleInstance(profile);
        if (created.isFailure()) return created;

        InstanceDescriptor inst = created.requireValue();
        ZeroProfileData.ProfileRecord updated = profile.deepCopy();
        updated.linkedInstanceKey = inst.instanceKey;
        ZeroResult<ZeroProfileData.ProfileRecord> saved = mProfileManager.updateProfile(updated);
        if (saved.isFailure()) return ZeroResult.fail(saved.getError());
        return ZeroResult.ok(inst);
    }

    @NonNull
    public ZeroResult<InstanceBackup> applyProfileToInstance(@NonNull String profileId,
                                                             @NonNull String instanceKey,
                                                             @NonNull InstanceStore store,
                                                             @Nullable ZeroProfileValidator.EnvironmentProbe probe) {
        ZeroResult<ZeroProfileData.ProfileRecord> profRes = mProfileManager.getProfile(profileId);
        if (profRes.isFailure()) return ZeroResult.fail(profRes.getError());
        ZeroProfileData.ProfileRecord profile = profRes.requireValue();

        InstanceDescriptor current = store.findInstance(instanceKey);
        if (current == null) {
            return ZeroResult.fail(ZeroError.Code.NOT_FOUND, COMP,
                    "Target instance does not exist: " + instanceKey);
        }

        ZeroProfileValidator.ValidationReport report = ZeroProfileValidator.validate(
                profile, probe, current.gameDirPath, true);
        if (report.hasErrors()) {
            return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP,
                    "Pre-apply validation blocked applying profile", report.formatSummary());
        }

        // Capture a full reversible backup before touching the target instance.
        InstanceBackup backup = new InstanceBackup();
        backup.instanceKey = current.instanceKey;
        backup.appliedProfileId = profile.profileId;
        backup.capturedAtEpochMs = System.currentTimeMillis();
        backup.previousState = current.deepCopy();

        File backupFile = backupFile(current.instanceKey);
        ZeroResult<Void> backupWrite = mJsonStore.writeVersioned(
                backupFile, CONTRACT_INSTANCE_BACKUP, 1, backup);
        if (backupWrite.isFailure()) return ZeroResult.fail(backupWrite.getError());

        // Apply only explicit non-empty configuration overrides; unrelated instance files remain untouched.
        InstanceDescriptor next = current.deepCopy();
        if (profile.mcVersionId != null && !profile.mcVersionId.trim().isEmpty()) {
            next.lastVersionId = profile.mcVersionId.trim();
        }
        if (profile.runtimeName != null && !profile.runtimeName.trim().isEmpty()) {
            next.javaDir = profile.runtimeName.trim();
        }
        if (profile.jvmArgs != null) {
            next.javaArgs = profile.jvmArgs;
        }
        if (profile.rendererId != null && !profile.rendererId.trim().isEmpty()) {
            next.rendererName = profile.rendererId.trim();
        }
        if (profile.controlFileName != null && !profile.controlFileName.trim().isEmpty()) {
            next.controlFile = profile.controlFileName.trim();
        }
        if (profile.graphicsSettings != null && !profile.graphicsSettings.isEmpty()) {
            next.optionsSnapshot.putAll(profile.graphicsSettings);
        }

        ZeroResult<Void> applyRes;
        try {
            applyRes = store.updateInstanceFields(next);
        } catch (Throwable t) {
            applyRes = ZeroResult.fail(ZeroError.fromException(
                    ZeroError.Code.INTERNAL_ERROR, COMP, "Instance apply threw exception", t));
        }
        if (applyRes.isFailure()) {
            // Roll back target instance immediately so no partial configuration survives.
            try {
                store.updateInstanceFields(backup.previousState);
            } catch (Throwable ignored) {}
            ZeroOperationLog.global().error(applyRes.getError(), "apply_rollback");
            return ZeroResult.fail(applyRes.getError());
        }

        ZeroProfileData.ProfileRecord linked = profile.deepCopy();
        linked.linkedInstanceKey = current.instanceKey;
        linked.lastUsedAtEpochMs = System.currentTimeMillis();
        ZeroResult<ZeroProfileData.ProfileRecord> profUpdate = mProfileManager.updateProfile(linked);
        if (profUpdate.isFailure()) {
            try {
                store.updateInstanceFields(backup.previousState);
            } catch (Throwable ignored) {}
            return ZeroResult.fail(profUpdate.getError());
        }

        ZeroOperationLog.global().info(COMP, "apply",
                "Applied Zero profile " + profileId + " to instance " + instanceKey);
        return ZeroResult.ok(backup);
    }

    @NonNull
    public ZeroResult<InstanceDescriptor> restoreLastBackup(@NonNull String instanceKey,
                                                            @NonNull InstanceStore store) {
        File f = backupFile(instanceKey);
        ZeroResult<InstanceBackup> loaded = mJsonStore.readVersioned(
                f, CONTRACT_INSTANCE_BACKUP, 1, InstanceBackup.class, null);
        if (loaded.isFailure()) return ZeroResult.fail(loaded.getError());
        InstanceBackup backup = loaded.requireValue();
        if (backup.previousState == null) {
            return ZeroResult.fail(ZeroError.Code.MALFORMED_DATA, COMP, "Backup missing previousState");
        }
        ZeroResult<Void> restored = store.updateInstanceFields(backup.previousState);
        if (restored.isFailure()) return ZeroResult.fail(restored.getError());
        ZeroOperationLog.global().info(COMP, "restore", "Restored pre-apply backup for instance " + instanceKey);
        return ZeroResult.ok(backup.previousState);
    }

    @NonNull
    public File backupFile(@NonNull String instanceKey) {
        return new File(mProfileManager.getRoots().profileBackupsDir(),
                "inst_" + ZeroId.sanitizeSlug(instanceKey, "default") + ".json");
    }
}
