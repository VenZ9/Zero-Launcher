package net.kdt.pojavlaunch.zero.sync;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.zero.core.ZeroArchiveSafety;
import net.kdt.pojavlaunch.zero.core.ZeroError;
import net.kdt.pojavlaunch.zero.core.ZeroId;
import net.kdt.pojavlaunch.zero.core.ZeroIo;
import net.kdt.pojavlaunch.zero.core.ZeroJsonStore;
import net.kdt.pojavlaunch.zero.core.ZeroOperationLog;
import net.kdt.pojavlaunch.zero.core.ZeroResult;
import net.kdt.pojavlaunch.zero.core.ZeroStorageRoots;
import net.kdt.pojavlaunch.zero.core.contracts.SyncContracts;
import net.kdt.pojavlaunch.zero.core.contracts.ZeroSystemServices;
import net.kdt.pojavlaunch.zero.profiles.ZeroProfileData;
import net.kdt.pojavlaunch.zero.profiles.ZeroProfileManager;
import net.kdt.pojavlaunch.zero.profiles.ZeroProfileValidator;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Coordinates the Phase 5 Zero Sync migration pipeline:
 * fetch manifest -> resumable verified transfer into staging -> preview restore &
 * missing dependency report -> non-destructive import + history logging.
 */
public final class ZeroSyncMigrationEngine implements ZeroSystemServices.SyncService {

    private static final String COMP = "zero.sync.engine";

    public static final class StagedTransfer {
        @NonNull public final SyncContracts.SyncManifest manifest;
        @NonNull public final File stagingDir;
        public final long bytesTransferred;
        @NonNull public final SyncContracts.SyncHistoryRecord historyRecord;

        StagedTransfer(@NonNull SyncContracts.SyncManifest manifest,
                       @NonNull File stagingDir,
                       long bytesTransferred,
                       @NonNull SyncContracts.SyncHistoryRecord historyRecord) {
            this.manifest = manifest;
            this.stagingDir = stagingDir;
            this.bytesTransferred = bytesTransferred;
            this.historyRecord = historyRecord;
        }
    }

    public static final class MigrationPreview {
        @NonNull public final String syncId;
        public final int fileCount;
        public final long totalBytes;
        @NonNull public final List<ZeroProfileData.ProfileRecord> incomingProfiles = new ArrayList<>();
        @NonNull public final List<String> missingDependencyWarnings = new ArrayList<>();
        @NonNull public final List<String> stagedRelativeFiles = new ArrayList<>();

        MigrationPreview(@NonNull String syncId, int fileCount, long totalBytes) {
            this.syncId = syncId;
            this.fileCount = fileCount;
            this.totalBytes = totalBytes;
        }
    }

    public static final class RollbackIndex {
        public int schemaVersion = 1;
        public String syncId;
        public long capturedAtEpochMs;
        public Map<String, String> backupRelToDestAbsPath = new java.util.LinkedHashMap<>();
        public List<String> newlyCreatedAbsPaths = new ArrayList<>();
    }

    public static final class DeltaPullPlan {
        @NonNull public final String syncId;
        @NonNull public final SyncContracts.SyncDevice remoteDevice;
        @NonNull public final SyncContracts.SyncManifest localManifest;
        @NonNull public final SyncContracts.SyncManifest incomingManifest;
        @NonNull public final ZeroSyncDiffEngine.PreSyncSummary summary;

        DeltaPullPlan(@NonNull String syncId,
                      @NonNull SyncContracts.SyncDevice remoteDevice,
                      @NonNull SyncContracts.SyncManifest localManifest,
                      @NonNull SyncContracts.SyncManifest incomingManifest,
                      @NonNull ZeroSyncDiffEngine.PreSyncSummary summary) {
            this.syncId = syncId;
            this.remoteDevice = remoteDevice;
            this.localManifest = localManifest;
            this.incomingManifest = incomingManifest;
            this.summary = summary;
        }
    }

    private final ZeroStorageRoots mRoots;
    private final ZeroSyncPairingService mPairingService;
    private final ZeroJsonStore mJsonStore;
    private final ZeroSyncDiffEngine mDiffEngine;
    @Nullable private ZeroSyncManifestBuilder.CategorySourceRoot mLocalProfileSource;

    public ZeroSyncMigrationEngine(@NonNull ZeroStorageRoots roots,
                                   @NonNull ZeroSyncPairingService pairingService) {
        this.mRoots = roots;
        this.mPairingService = pairingService;
        this.mJsonStore = new ZeroJsonStore();
        this.mDiffEngine = new ZeroSyncDiffEngine(roots);
    }

    @NonNull
    public ZeroSyncDiffEngine getDiffEngine() {
        return mDiffEngine;
    }

    public void setLocalProfileSource(@Nullable ZeroSyncManifestBuilder.CategorySourceRoot src) {
        mLocalProfileSource = src;
    }

    @NonNull
    public ZeroResult<StagedTransfer> pullFromPeer(@NonNull SyncContracts.SyncDevice remoteDevice,
                                                   @NonNull ZeroSyncTransport transport,
                                                   @NonNull Set<SyncContracts.SyncCategory> categories,
                                                   @Nullable AtomicBoolean cancelSignal,
                                                   @Nullable ZeroSyncTransport.TransferProgressListener progressListener) {
        long startedAt = System.currentTimeMillis();
        if (!remoteDevice.trusted) {
            return ZeroResult.fail(ZeroError.Code.UNAUTHORIZED_PEER, COMP,
                    "Device trust has been revoked: " + remoteDevice.displayName);
        }

        SyncContracts.SyncCategory[] catArray = categories.toArray(new SyncContracts.SyncCategory[0]);
        ZeroResult<SyncContracts.SyncManifest> manifestRes = transport.fetchRemoteManifest(remoteDevice, catArray);
        if (manifestRes.isFailure()) {
            recordHistory(ZeroId.newSyncId(), remoteDevice.deviceId, SyncContracts.SyncDirection.RECEIVE,
                    SyncContracts.SyncStatus.FAILED, startedAt, categories, 0L, manifestRes.getError().message);
            return ZeroResult.fail(manifestRes.getError());
        }

        SyncContracts.SyncManifest manifest = manifestRes.requireValue();
        File stageRoot = new File(mRoots.syncStagingDir(), ZeroId.sanitizeSlug(manifest.syncId, ZeroId.newSyncId()));
        if (!stageRoot.exists() && !stageRoot.mkdirs() && !stageRoot.isDirectory()) {
            return ZeroResult.fail(ZeroError.Code.IO_ERROR, COMP, "Cannot create staging directory");
        }

        long totalBytes = 0L;
        for (SyncContracts.SyncFileEntry e : manifest.entries) totalBytes += e.sizeBytes;

        long transferredTotal = 0L;
        int totalFiles = manifest.entries.size();
        for (int i = 0; i < totalFiles; i++) {
            SyncContracts.SyncFileEntry entry = manifest.entries.get(i);
            if (cancelSignal != null && cancelSignal.get()) {
                SyncContracts.SyncHistoryRecord rec = recordHistory(
                        manifest.syncId, remoteDevice.deviceId, SyncContracts.SyncDirection.RECEIVE,
                        SyncContracts.SyncStatus.CANCELLED, startedAt, categories, transferredTotal,
                        "Cancelled after " + i + "/" + totalFiles + " files");
                return ZeroResult.fail(ZeroError.Code.UNSUPPORTED_OPERATION, COMP, "Sync cancelled", rec.summary);
            }

            ZeroResult<File> safeTargetRes = ZeroArchiveSafety.resolveSafeChild(stageRoot, entry.relativePath);
            if (safeTargetRes.isFailure()) {
                recordHistory(manifest.syncId, remoteDevice.deviceId, SyncContracts.SyncDirection.RECEIVE,
                        SyncContracts.SyncStatus.FAILED, startedAt, categories, transferredTotal, safeTargetRes.getError().message);
                return ZeroResult.fail(safeTargetRes.getError());
            }
            File finalFile = safeTargetRes.requireValue();
            File partFile = new File(finalFile.getParentFile(), finalFile.getName() + ".part");
            long resumeOffset = partFile.isFile() ? partFile.length() : 0L;

            final int fileIdx = i;
            final long completedBefore = transferredTotal;
            final long totalBytesFinal = totalBytes;
            ZeroResult<Void> dlRes = transport.downloadRemoteFile(
                    remoteDevice,
                    entry,
                    partFile,
                    resumeOffset,
                    cancelSignal,
                    (cf, tf, fileOffset, fileSize, currentName) -> {
                        if (progressListener != null) {
                            progressListener.onProgress(fileIdx, totalFiles, completedBefore + fileOffset, totalBytesFinal, currentName);
                        }
                    }
            );

            if (dlRes.isFailure()) {
                SyncContracts.SyncStatus status = (cancelSignal != null && cancelSignal.get())
                        ? SyncContracts.SyncStatus.CANCELLED
                        : SyncContracts.SyncStatus.FAILED;
                recordHistory(manifest.syncId, remoteDevice.deviceId, SyncContracts.SyncDirection.RECEIVE,
                        status, startedAt, categories, transferredTotal, dlRes.getError().message);
                return ZeroResult.fail(dlRes.getError());
            }

            try {
                ZeroIo.moveReplacing(partFile, finalFile);
            } catch (IOException e) {
                return ZeroResult.fail(ZeroError.fromException(ZeroError.Code.IO_ERROR, COMP,
                        "Failed finalizing staged file: " + entry.relativePath, e));
            }
            transferredTotal += entry.sizeBytes;
            if (progressListener != null) {
                progressListener.onProgress(i + 1, totalFiles, transferredTotal, totalBytes, entry.relativePath);
            }
        }

        // Persist manifest into staging root for preview & Phase 6 conflict inspection
        mJsonStore.writeVersioned(new File(stageRoot, "sync_manifest.json"),
                SyncContracts.CONTRACT_MANIFEST, SyncContracts.SCHEMA_VERSION, manifest);

        mPairingService.updateDeviceLastSync(remoteDevice.deviceId, remoteDevice.lastKnownLocalEndpoint);
        SyncContracts.SyncHistoryRecord hist = recordHistory(
                manifest.syncId, remoteDevice.deviceId, SyncContracts.SyncDirection.RECEIVE,
                SyncContracts.SyncStatus.COMPLETED, startedAt, categories, transferredTotal,
                "Transferred " + totalFiles + " verified files");
        return ZeroResult.ok(new StagedTransfer(manifest, stageRoot, transferredTotal, hist));
    }

    @NonNull
    public ZeroResult<MigrationPreview> previewStagedTransfer(@NonNull StagedTransfer transfer,
                                                              @Nullable ZeroProfileValidator.EnvironmentProbe probe) {
        long totalBytes = 0L;
        for (SyncContracts.SyncFileEntry e : transfer.manifest.entries) totalBytes += e.sizeBytes;
        MigrationPreview preview = new MigrationPreview(transfer.manifest.syncId, transfer.manifest.entries.size(), totalBytes);

        for (SyncContracts.SyncFileEntry entry : transfer.manifest.entries) {
            preview.stagedRelativeFiles.add(entry.relativePath);
            if (entry.category == SyncContracts.SyncCategory.PROFILES && entry.relativePath.endsWith(".json")
                    && entry.relativePath.contains("/records/")) {
                ZeroResult<File> stagedFile = ZeroArchiveSafety.resolveSafeChild(transfer.stagingDir, entry.relativePath);
                if (stagedFile.isSuccess() && stagedFile.requireValue().isFile()) {
                    ZeroResult<ZeroProfileData.ProfileRecord> profRes = mJsonStore.readVersioned(
                            stagedFile.requireValue(),
                            ZeroProfileData.CONTRACT_TYPE,
                            ZeroProfileData.SCHEMA_VERSION,
                            ZeroProfileData.ProfileRecord.class,
                            ZeroProfileManager.createDefaultMigrator()
                    );
                    if (profRes.isSuccess()) {
                        ZeroProfileData.ProfileRecord rec = profRes.requireValue();
                        preview.incomingProfiles.add(rec);
                        if (probe != null) {
                            ZeroProfileValidator.ValidationReport report =
                                    ZeroProfileValidator.validate(rec, probe, null, false);
                            for (ZeroProfileValidator.ValidationIssue issue : report.issues) {
                                preview.missingDependencyWarnings.add(rec.name + ": " + issue.message);
                            }
                        }
                    }
                }
            }
        }
        return ZeroResult.ok(preview);
    }

    /**
     * Applies staged files into mapped destination directories safely without mutating source files.
     * Phase 6 extends this with interactive conflict prompts; in Phase 5, non-destructive apply
     * checks traversal safety and skips or backs up pre-existing targets safely.
     */
    @NonNull
    public ZeroResult<Integer> applyStagedToDestinations(@NonNull StagedTransfer transfer,
                                                         @NonNull Map<SyncContracts.SyncCategory, File> categoryDestDirs,
                                                         boolean overwriteExisting) {
        int applied = 0;
        for (SyncContracts.SyncFileEntry entry : transfer.manifest.entries) {
            File destRoot = categoryDestDirs.get(entry.category);
            if (destRoot == null) continue;

            ZeroResult<File> srcRes = ZeroArchiveSafety.resolveSafeChild(transfer.stagingDir, entry.relativePath);
            if (srcRes.isFailure()) return ZeroResult.fail(srcRes.getError());
            File src = srcRes.requireValue();
            if (!src.isFile()) continue;

            String stripped = stripCategoryPrefix(entry.relativePath, entry.category);
            ZeroResult<File> dstRes = ZeroArchiveSafety.resolveSafeChild(destRoot, stripped);
            if (dstRes.isFailure()) return ZeroResult.fail(dstRes.getError());
            File dst = dstRes.requireValue();

            if (dst.exists() && !overwriteExisting) {
                continue;
            }
            File parent = dst.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory()) {
                return ZeroResult.fail(ZeroError.Code.IO_ERROR, COMP, "Cannot create destination folder");
            }
            try {
                ZeroIo.copyFile(src, dst);
                applied++;
            } catch (IOException e) {
                return ZeroResult.fail(ZeroError.fromException(ZeroError.Code.IO_ERROR, COMP,
                        "Failed writing destination file: " + stripped, e));
            }
        }
        ZeroOperationLog.global().info(COMP, "apply_staged",
                "Applied " + applied + " staged files for sync " + transfer.manifest.syncId);
        return ZeroResult.ok(applied);
    }

    @NonNull
    public ZeroResult<DeltaPullPlan> prepareDeltaPullPlan(@NonNull SyncContracts.SyncDevice remoteDevice,
                                                          @NonNull ZeroSyncTransport transport,
                                                          @NonNull List<ZeroSyncManifestBuilder.CategorySourceRoot> localSources,
                                                          @NonNull Set<SyncContracts.SyncCategory> categories) {
        if (!remoteDevice.trusted) {
            return ZeroResult.fail(ZeroError.Code.UNAUTHORIZED_PEER, COMP,
                    "Device trust has been revoked: " + remoteDevice.displayName);
        }
        ZeroSyncPairingService.LocalIdentity self = mPairingService.getOrCreateLocalIdentity(null);
        ZeroResult<ZeroSyncManifestBuilder.BuiltManifestBundle> localBuilt =
                ZeroSyncManifestBuilder.build(self.deviceId, localSources, categories);
        if (localBuilt.isFailure()) return ZeroResult.fail(localBuilt.getError());

        ZeroResult<SyncContracts.SyncManifest> incomingRes = transport.fetchRemoteManifest(
                remoteDevice, categories.toArray(new SyncContracts.SyncCategory[0]));
        if (incomingRes.isFailure()) return ZeroResult.fail(incomingRes.getError());

        SyncContracts.SyncManifest incoming = incomingRes.requireValue();
        ZeroSyncDiffEngine.PreSyncSummary summary = mDiffEngine.computePullPlan(
                incoming.syncId, remoteDevice.deviceId, localBuilt.requireValue().manifest, incoming);
        return ZeroResult.ok(new DeltaPullPlan(
                incoming.syncId, remoteDevice, localBuilt.requireValue().manifest, incoming, summary));
    }

    @NonNull
    public ZeroResult<StagedTransfer> executeDeltaPull(@NonNull DeltaPullPlan plan,
                                                       @NonNull ZeroSyncTransport transport,
                                                       @Nullable AtomicBoolean cancelSignal,
                                                       @Nullable ZeroSyncTransport.TransferProgressListener progressListener) {
        long startedAt = System.currentTimeMillis();
        Set<SyncContracts.SyncCategory> cats = EnumSet.noneOf(SyncContracts.SyncCategory.class);
        if (plan.incomingManifest.selectedCategories != null) {
            cats.addAll(plan.incomingManifest.selectedCategories);
        }
        File stageRoot = new File(mRoots.syncStagingDir(), ZeroId.sanitizeSlug(plan.syncId, ZeroId.newSyncId()));
        if (!stageRoot.exists() && !stageRoot.mkdirs() && !stageRoot.isDirectory()) {
            return ZeroResult.fail(ZeroError.Code.IO_ERROR, COMP, "Cannot create delta staging directory");
        }

        List<SyncContracts.SyncFileEntry> toFetch = plan.summary.entriesToDownload;
        long totalBytes = plan.summary.estimatedTransferBytes;
        long transferred = 0L;

        for (int i = 0; i < toFetch.size(); i++) {
            SyncContracts.SyncFileEntry entry = toFetch.get(i);
            if (cancelSignal != null && cancelSignal.get()) {
                recordRichHistory(plan.syncId, plan.remoteDevice, SyncContracts.SyncDirection.RECEIVE,
                        SyncContracts.SyncStatus.CANCELLED, startedAt, cats,
                        0, 0, plan.summary.unchangedCount, plan.summary.conflicts.size(),
                        transferred, false, "Cancelled before file " + (i + 1) + "/" + toFetch.size());
                return ZeroResult.fail(ZeroError.Code.UNSUPPORTED_OPERATION, COMP, "Delta transfer cancelled");
            }

            ZeroResult<File> safeTargetRes = ZeroArchiveSafety.resolveSafeChild(stageRoot, entry.relativePath);
            if (safeTargetRes.isFailure()) return ZeroResult.fail(safeTargetRes.getError());
            File finalFile = safeTargetRes.requireValue();

            // Retry optimization: if file already completed & passes SHA-256 in staging, skip re-downloading it!
            try {
                if (finalFile.isFile() && ZeroArchiveSafety.sha256File(finalFile).equalsIgnoreCase(entry.sha256)) {
                    transferred += entry.sizeBytes;
                    continue;
                }
            } catch (IOException ignored) {}

            File partFile = new File(finalFile.getParentFile(), finalFile.getName() + ".part");
            long resumeOffset = partFile.isFile() ? partFile.length() : 0L;
            ZeroResult<Void> dlRes = transport.downloadRemoteFile(
                    plan.remoteDevice, entry, partFile, resumeOffset, cancelSignal, progressListener);
            if (dlRes.isFailure()) {
                SyncContracts.SyncStatus status = (cancelSignal != null && cancelSignal.get())
                        ? SyncContracts.SyncStatus.CANCELLED : SyncContracts.SyncStatus.FAILED;
                recordRichHistory(plan.syncId, plan.remoteDevice, SyncContracts.SyncDirection.RECEIVE,
                        status, startedAt, cats, 0, 0, plan.summary.unchangedCount,
                        plan.summary.conflicts.size(), transferred, false, dlRes.getError().message);
                return ZeroResult.fail(dlRes.getError());
            }

            try {
                ZeroIo.moveReplacing(partFile, finalFile);
            } catch (IOException e) {
                return ZeroResult.fail(ZeroError.fromException(ZeroError.Code.IO_ERROR, COMP,
                        "Failed finalizing delta staged file", e));
            }
            transferred += entry.sizeBytes;
        }

        mJsonStore.writeVersioned(new File(stageRoot, "sync_manifest.json"),
                SyncContracts.CONTRACT_MANIFEST, SyncContracts.SCHEMA_VERSION, plan.incomingManifest);
        mPairingService.updateDeviceLastSync(plan.remoteDevice.deviceId, plan.remoteDevice.lastKnownLocalEndpoint);

        SyncContracts.SyncHistoryRecord hist = recordRichHistory(
                plan.syncId, plan.remoteDevice, SyncContracts.SyncDirection.RECEIVE,
                SyncContracts.SyncStatus.IN_PROGRESS, startedAt, cats,
                plan.summary.additionCount, plan.summary.updateCount, plan.summary.unchangedCount,
                plan.summary.conflicts.size(), transferred, false,
                "Staged " + toFetch.size() + " changed files (" + plan.summary.unchangedCount + " unchanged skipped)");
        return ZeroResult.ok(new StagedTransfer(plan.incomingManifest, stageRoot, transferred, hist));
    }

    @NonNull
    public ZeroResult<SyncContracts.SyncHistoryRecord> commitDeltaWithResolutions(
            @NonNull DeltaPullPlan plan,
            @NonNull StagedTransfer transfer,
            @NonNull Map<SyncContracts.SyncCategory, File> categoryDestDirs,
            @Nullable Map<String, SyncContracts.ConflictResolution> resolutions) {

        for (SyncContracts.SyncConflict c : plan.summary.conflicts) {
            SyncContracts.ConflictResolution res = resolutions != null ? resolutions.get(c.relativePath) : null;
            if (res == null || res == SyncContracts.ConflictResolution.UNRESOLVED
                    || res == SyncContracts.ConflictResolution.COMPARE) {
                return ZeroResult.fail(ZeroError.Code.CONFLICT, COMP,
                        "Unresolved sync conflict requires explicit user decision", c.relativePath);
            }
            if (c.binary && !res.isAllowedForBinary()) {
                return ZeroResult.fail(ZeroError.Code.CONFLICT, COMP,
                        "Binary/world conflicts cannot be merged", c.relativePath);
            }
        }

        File backupDir = syncBackupDir(plan.syncId);
        RollbackIndex rollback = new RollbackIndex();
        rollback.syncId = plan.syncId;
        rollback.capturedAtEpochMs = System.currentTimeMillis();

        int added = 0;
        int updated = 0;
        for (ZeroSyncDiffEngine.DiffItem item : plan.summary.items) {
            if (item.kind == ZeroSyncDiffEngine.ChangeKind.UNCHANGED
                    || item.kind == ZeroSyncDiffEngine.ChangeKind.LOCAL_ONLY
                    || item.kind == ZeroSyncDiffEngine.ChangeKind.REMOTE_DELETED) {
                continue;
            }
            SyncContracts.SyncFileEntry incoming = item.incomingEntry;
            if (incoming == null) continue;
            File destRoot = categoryDestDirs.get(incoming.category);
            if (destRoot == null) continue;

            ZeroResult<File> srcRes = ZeroArchiveSafety.resolveSafeChild(transfer.stagingDir, incoming.relativePath);
            if (srcRes.isFailure()) return ZeroResult.fail(srcRes.getError());
            File src = srcRes.requireValue();

            String stripped = stripCategoryPrefix(incoming.relativePath, incoming.category);
            ZeroResult<File> dstRes = ZeroArchiveSafety.resolveSafeChild(destRoot, stripped);
            if (dstRes.isFailure()) return ZeroResult.fail(dstRes.getError());
            File dst = dstRes.requireValue();

            if (item.kind == ZeroSyncDiffEngine.ChangeKind.CONFLICT) {
                SyncContracts.SyncConflict matching = findConflict(plan.summary.conflicts, item.relativePath);
                SyncContracts.ConflictResolution choice = resolutions.get(item.relativePath);
                File bakFile = dst.isFile() ? new File(backupDir, incoming.relativePath) : null;
                ZeroResult<Void> resolved = ZeroSyncConflictResolver.applyConflictResolution(
                        matching, choice, dst, src, bakFile);
                if (resolved.isFailure()) return ZeroResult.fail(resolved.getError());
                if (choice != SyncContracts.ConflictResolution.KEEP_LOCAL) {
                    if (bakFile != null && bakFile.isFile()) {
                        rollback.backupRelToDestAbsPath.put(incoming.relativePath, dst.getAbsolutePath());
                    } else {
                        rollback.newlyCreatedAbsPaths.add(dst.getAbsolutePath());
                    }
                    updated++;
                }
            } else {
                // ADDITION or REMOTE_UPDATE -> back up pre-existing local file first before updating!
                if (dst.isFile()) {
                    File bakFile = new File(backupDir, incoming.relativePath);
                    File bp = bakFile.getParentFile();
                    if (bp != null && !bp.exists()) //noinspection ResultOfMethodCallIgnored
                        bp.mkdirs();
                    try {
                        ZeroIo.copyFile(dst, bakFile);
                        rollback.backupRelToDestAbsPath.put(incoming.relativePath, dst.getAbsolutePath());
                    } catch (IOException e) {
                        return ZeroResult.fail(ZeroError.fromException(ZeroError.Code.IO_ERROR, COMP,
                                "Failed creating sync backup", e));
                    }
                } else {
                    rollback.newlyCreatedAbsPaths.add(dst.getAbsolutePath());
                }
                try {
                    ZeroIo.copyFile(src, dst);
                    if (item.kind == ZeroSyncDiffEngine.ChangeKind.ADDITION) added++;
                    else updated++;
                } catch (IOException e) {
                    return ZeroResult.fail(ZeroError.fromException(ZeroError.Code.IO_ERROR, COMP,
                            "Failed writing synced file", e));
                }
            }
        }

        boolean hasRollback = !rollback.backupRelToDestAbsPath.isEmpty() || !rollback.newlyCreatedAbsPaths.isEmpty();
        if (hasRollback) {
            mJsonStore.writeVersioned(new File(backupDir, "rollback_index.json"),
                    "zero.sync.rollback_index", 1, rollback);
        }
        mDiffEngine.saveBaseline(plan.remoteDevice.deviceId, plan.incomingManifest);

        Set<SyncContracts.SyncCategory> cats = EnumSet.noneOf(SyncContracts.SyncCategory.class);
        if (plan.incomingManifest.selectedCategories != null) cats.addAll(plan.incomingManifest.selectedCategories);

        SyncContracts.SyncHistoryRecord hist = recordRichHistory(
                plan.syncId, plan.remoteDevice, SyncContracts.SyncDirection.RECEIVE,
                SyncContracts.SyncStatus.COMPLETED, transfer.historyRecord.startedAtEpochMs, cats,
                added, updated, plan.summary.unchangedCount, plan.summary.conflicts.size(),
                transfer.bytesTransferred, hasRollback,
                "Added " + added + ", updated " + updated + ", skipped " + plan.summary.unchangedCount + " unchanged");
        return ZeroResult.ok(hist);
    }

    @NonNull
    public ZeroResult<Void> rollbackAppliedSync(@NonNull String syncId) {
        File backupDir = syncBackupDir(syncId);
        File idxFile = new File(backupDir, "rollback_index.json");
        ZeroResult<RollbackIndex> idxRes = mJsonStore.readVersioned(
                idxFile, "zero.sync.rollback_index", 1, RollbackIndex.class, null);
        if (idxRes.isFailure()) {
            return ZeroResult.fail(ZeroError.Code.NOT_FOUND, COMP,
                    "Rollback unavailable: no original backup preserved for sync " + syncId);
        }
        RollbackIndex idx = idxRes.requireValue();
        try {
            for (Map.Entry<String, String> e : idx.backupRelToDestAbsPath.entrySet()) {
                ZeroResult<File> bak = ZeroArchiveSafety.resolveSafeChild(backupDir, e.getKey());
                if (bak.isSuccess() && bak.requireValue().isFile()) {
                    ZeroIo.copyFile(bak.requireValue(), new File(e.getValue()));
                }
            }
            for (String newPath : idx.newlyCreatedAbsPaths) {
                File f = new File(newPath);
                if (f.isFile()) //noinspection ResultOfMethodCallIgnored
                    f.delete();
            }
        } catch (IOException e) {
            return ZeroResult.fail(ZeroError.fromException(ZeroError.Code.IO_ERROR, COMP,
                    "Rollback failed mid-restore", e));
        }

        // Update history record accurately
        File hFile = new File(historyDir(), ZeroId.sanitizeSlug(syncId, "h") + ".json");
        ZeroResult<SyncContracts.SyncHistoryRecord> existingHist = mJsonStore.readVersioned(
                hFile, "zero.sync.history", SyncContracts.SCHEMA_VERSION,
                SyncContracts.SyncHistoryRecord.class, null);
        if (existingHist.isSuccess()) {
            SyncContracts.SyncHistoryRecord rec = existingHist.requireValue();
            rec.status = SyncContracts.SyncStatus.ROLLED_BACK;
            rec.rollbackAvailable = false;
            rec.summary = "Rolled back by user";
            mJsonStore.writeVersioned(hFile, "zero.sync.history", SyncContracts.SCHEMA_VERSION, rec);
        }
        ZeroOperationLog.global().info(COMP, "rollback", "Rolled back sync session " + syncId);
        return ZeroResult.ok(null);
    }

    @NonNull
    public SyncContracts.SyncHistoryRecord recordRichHistory(@NonNull String syncId,
                                                             @NonNull SyncContracts.SyncDevice device,
                                                             @NonNull SyncContracts.SyncDirection direction,
                                                             @NonNull SyncContracts.SyncStatus status,
                                                             long startedAt,
                                                             @NonNull Set<SyncContracts.SyncCategory> categories,
                                                             int added,
                                                             int updated,
                                                             int skippedUnchanged,
                                                             int conflicts,
                                                             long bytesTransferred,
                                                             boolean rollbackAvailable,
                                                             @Nullable String summary) {
        SyncContracts.SyncHistoryRecord rec = new SyncContracts.SyncHistoryRecord();
        rec.syncId = syncId;
        rec.deviceId = device.deviceId;
        rec.peerDisplayName = device.displayName;
        rec.direction = direction;
        rec.status = status;
        rec.startedAtEpochMs = startedAt;
        rec.finishedAtEpochMs = System.currentTimeMillis();
        rec.categories.addAll(categories);
        rec.addedCount = added;
        rec.updatedCount = updated;
        rec.skippedUnchangedCount = skippedUnchanged;
        rec.conflictCount = conflicts;
        rec.bytesTransferred = bytesTransferred;
        rec.rollbackAvailable = rollbackAvailable;
        rec.summary = summary;
        File hFile = new File(historyDir(), ZeroId.sanitizeSlug(syncId, "h") + ".json");
        mJsonStore.writeVersioned(hFile, "zero.sync.history", SyncContracts.SCHEMA_VERSION, rec);
        return rec;
    }

    @NonNull
    private File syncBackupDir(@NonNull String syncId) {
        return new File(new File(mRoots.syncDir(), "backups"), ZeroId.sanitizeSlug(syncId, "sync"));
    }

    @Nullable
    private static SyncContracts.SyncConflict findConflict(@NonNull List<SyncContracts.SyncConflict> list, @NonNull String relPath) {
        for (SyncContracts.SyncConflict c : list) {
            if (relPath.equals(c.relativePath)) return c;
        }
        return null;
    }

    @NonNull
    public SyncContracts.SyncHistoryRecord recordHistory(@NonNull String syncId,
                                                         @NonNull String deviceId,
                                                         @NonNull SyncContracts.SyncDirection direction,
                                                         @NonNull SyncContracts.SyncStatus status,
                                                         long startedAt,
                                                         @NonNull Set<SyncContracts.SyncCategory> categories,
                                                         long bytesTransferred,
                                                         @Nullable String summary) {
        SyncContracts.SyncHistoryRecord rec = new SyncContracts.SyncHistoryRecord();
        rec.syncId = syncId;
        rec.deviceId = deviceId;
        rec.direction = direction;
        rec.status = status;
        rec.startedAtEpochMs = startedAt;
        rec.finishedAtEpochMs = System.currentTimeMillis();
        rec.categories.addAll(categories);
        rec.bytesTransferred = bytesTransferred;
        rec.summary = summary;
        File hFile = new File(historyDir(), ZeroId.sanitizeSlug(syncId, "h") + ".json");
        mJsonStore.writeVersioned(hFile, "zero.sync.history", SyncContracts.SCHEMA_VERSION, rec);
        return rec;
    }

    @NonNull
    public File historyDir() {
        return new File(mRoots.syncDir(), "history");
    }

    @NonNull
    public static String stripCategoryPrefix(@NonNull String manifestRelPath,
                                             @NonNull SyncContracts.SyncCategory category) {
        String prefix = categoryPrefix(category);
        if (manifestRelPath.startsWith(prefix + "/")) {
            return manifestRelPath.substring(prefix.length() + 1);
        }
        return manifestRelPath;
    }

    @NonNull
    public static String categoryPrefix(@NonNull SyncContracts.SyncCategory category) {
        switch (category) {
            case PROFILES: return "profiles";
            case CONTROLS: return "controls";
            case CURSORS_AND_THEMES: return "cursors_themes";
            case LAUNCHER_SETTINGS: return "settings";
            case MODPACKS_AND_MODS: return "mods_meta";
            case WORLDS: return "worlds";
        }
        return "other";
    }

    // ── ZeroSystemServices.SyncService implementation ────────────────────────

    @NonNull
    @Override
    public ZeroResult<List<SyncContracts.SyncDevice>> listPairedDevices() {
        return ZeroResult.ok(mPairingService.listDevices(true));
    }

    @NonNull
    @Override
    public ZeroResult<SyncContracts.SyncManifest> buildLocalManifest(@NonNull List<SyncContracts.SyncCategory> categories) {
        if (mLocalProfileSource == null) {
            return ZeroResult.ok(new SyncContracts.SyncManifest());
        }
        ZeroSyncPairingService.LocalIdentity self = mPairingService.getOrCreateLocalIdentity(null);
        Set<SyncContracts.SyncCategory> set = EnumSet.noneOf(SyncContracts.SyncCategory.class);
        set.addAll(categories);
        ZeroResult<ZeroSyncManifestBuilder.BuiltManifestBundle> res = ZeroSyncManifestBuilder.build(
                self.deviceId, Collections.singletonList(mLocalProfileSource), set);
        return res.isSuccess() ? ZeroResult.ok(res.requireValue().manifest) : ZeroResult.fail(res.getError());
    }

    @NonNull
    @Override
    public ZeroResult<List<SyncContracts.SyncHistoryRecord>> listHistory() {
        File dir = historyDir();
        if (!dir.exists()) return ZeroResult.ok(Collections.emptyList());
        File[] files = dir.listFiles((d, n) -> n.endsWith(".json"));
        if (files == null || files.length == 0) return ZeroResult.ok(Collections.emptyList());
        Arrays.sort(files);
        List<SyncContracts.SyncHistoryRecord> list = new ArrayList<>();
        for (File f : files) {
            ZeroResult<SyncContracts.SyncHistoryRecord> r = mJsonStore.readVersioned(
                    f, "zero.sync.history", SyncContracts.SCHEMA_VERSION,
                    SyncContracts.SyncHistoryRecord.class, null);
            if (r.isSuccess()) list.add(r.requireValue());
        }
        list.sort((a, b) -> Long.compare(b.startedAtEpochMs, a.startedAtEpochMs));
        return ZeroResult.ok(list);
    }
}
