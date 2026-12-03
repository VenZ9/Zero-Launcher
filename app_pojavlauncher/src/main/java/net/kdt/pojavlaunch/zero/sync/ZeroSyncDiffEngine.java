package net.kdt.pojavlaunch.zero.sync;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.zero.core.ZeroJsonStore;
import net.kdt.pojavlaunch.zero.core.ZeroResult;
import net.kdt.pojavlaunch.zero.core.ZeroStorageRoots;
import net.kdt.pojavlaunch.zero.core.contracts.SyncContracts;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Computes three-way change detection across (last-synced baseline, local current,
 * and incoming remote manifests) so repeat syncs skip unchanged files and surface
 * explicit conflicts instead of overwriting local edits.
 */
public final class ZeroSyncDiffEngine {

    public enum ChangeKind {
        UNCHANGED,
        ADDITION,
        REMOTE_UPDATE,
        LOCAL_ONLY,
        REMOTE_DELETED,
        CONFLICT
    }

    public static final class DiffItem {
        @NonNull public final String relativePath;
        @NonNull public final ChangeKind kind;
        @Nullable public final SyncContracts.SyncFileEntry baselineEntry;
        @Nullable public final SyncContracts.SyncFileEntry localEntry;
        @Nullable public final SyncContracts.SyncFileEntry incomingEntry;

        public DiffItem(@NonNull String relativePath,
                        @NonNull ChangeKind kind,
                        @Nullable SyncContracts.SyncFileEntry baselineEntry,
                        @Nullable SyncContracts.SyncFileEntry localEntry,
                        @Nullable SyncContracts.SyncFileEntry incomingEntry) {
            this.relativePath = relativePath;
            this.kind = kind;
            this.baselineEntry = baselineEntry;
            this.localEntry = localEntry;
            this.incomingEntry = incomingEntry;
        }
    }

    public static final class PreSyncSummary {
        @NonNull public final List<DiffItem> items = new ArrayList<>();
        @NonNull public final List<SyncContracts.SyncFileEntry> entriesToDownload = new ArrayList<>();
        @NonNull public final List<SyncContracts.SyncConflict> conflicts = new ArrayList<>();
        public int unchangedCount;
        public int additionCount;
        public int updateCount;
        public int localOnlyCount;
        public int remoteDeletedCount;
        public long estimatedTransferBytes;

        @NonNull
        public String formatSummary() {
            return "Pre-Sync Summary:\n"
                    + "• Additions: " + additionCount + "\n"
                    + "• Updates: " + updateCount + "\n"
                    + "• Conflicts requiring choice: " + conflicts.size() + "\n"
                    + "• Unchanged (skipped): " + unchangedCount + "\n"
                    + "• Remote deletions noticed (kept locally): " + remoteDeletedCount + "\n"
                    + "• Estimated download size: " + (estimatedTransferBytes / 1024) + " KB";
        }
    }

    @Keep
    public static final class SyncBaseline {
        public int schemaVersion = 1;
        public String peerDeviceId;
        public long savedAtEpochMs;
        public Map<String, SyncContracts.SyncFileEntry> entriesByPath = new LinkedHashMap<>();
    }

    private final ZeroStorageRoots mRoots;
    private final ZeroJsonStore mJsonStore = new ZeroJsonStore();

    public ZeroSyncDiffEngine(@NonNull ZeroStorageRoots roots) {
        this.mRoots = roots;
    }

    @NonNull
    public SyncBaseline loadBaseline(@NonNull String peerDeviceId) {
        ZeroResult<SyncBaseline> res = mJsonStore.readVersioned(
                baselineFile(peerDeviceId), "zero.sync.baseline", 1, SyncBaseline.class, null);
        if (res.isSuccess()) return res.requireValue();
        SyncBaseline empty = new SyncBaseline();
        empty.peerDeviceId = peerDeviceId;
        return empty;
    }

    public void saveBaseline(@NonNull String peerDeviceId, @NonNull SyncContracts.SyncManifest mergedManifest) {
        SyncBaseline baseline = new SyncBaseline();
        baseline.peerDeviceId = peerDeviceId;
        baseline.savedAtEpochMs = System.currentTimeMillis();
        if (mergedManifest.entries != null) {
            for (SyncContracts.SyncFileEntry e : mergedManifest.entries) {
                baseline.entriesByPath.put(e.relativePath, e);
            }
        }
        mJsonStore.writeVersioned(baselineFile(peerDeviceId), "zero.sync.baseline", 1, baseline);
    }

    @NonNull
    public PreSyncSummary computePullPlan(@NonNull String syncId,
                                            @NonNull String peerDeviceId,
                                            @NonNull SyncContracts.SyncManifest localManifest,
                                            @NonNull SyncContracts.SyncManifest incomingManifest) {
        SyncBaseline baseline = loadBaseline(peerDeviceId);
        Map<String, SyncContracts.SyncFileEntry> localMap = indexByPath(localManifest);
        Map<String, SyncContracts.SyncFileEntry> remoteMap = indexByPath(incomingManifest);

        Set<String> allPaths = new LinkedHashSet<>();
        allPaths.addAll(baseline.entriesByPath.keySet());
        allPaths.addAll(localMap.keySet());
        allPaths.addAll(remoteMap.keySet());

        PreSyncSummary summary = new PreSyncSummary();

        for (String path : allPaths) {
            SyncContracts.SyncFileEntry base = baseline.entriesByPath.get(path);
            SyncContracts.SyncFileEntry loc = localMap.get(path);
            SyncContracts.SyncFileEntry rem = remoteMap.get(path);

            if (loc != null && rem != null) {
                if (loc.sha256.equalsIgnoreCase(rem.sha256)) {
                    summary.unchangedCount++;
                    summary.items.add(new DiffItem(path, ChangeKind.UNCHANGED, base, loc, rem));
                } else if (base != null && loc.sha256.equalsIgnoreCase(base.sha256)) {
                    // Only remote modified since baseline -> safe update transfer.
                    summary.updateCount++;
                    summary.entriesToDownload.add(rem);
                    summary.estimatedTransferBytes += rem.sizeBytes;
                    summary.items.add(new DiffItem(path, ChangeKind.REMOTE_UPDATE, base, loc, rem));
                } else if (base != null && rem.sha256.equalsIgnoreCase(base.sha256)) {
                    // Only local modified -> keep local, do not download.
                    summary.localOnlyCount++;
                    summary.items.add(new DiffItem(path, ChangeKind.LOCAL_ONLY, base, loc, rem));
                } else {
                    // Both diverged (or first sync with differing files) -> conflict!
                    summary.entriesToDownload.add(rem);
                    summary.estimatedTransferBytes += rem.sizeBytes;
                    summary.items.add(new DiffItem(path, ChangeKind.CONFLICT, base, loc, rem));
                    summary.conflicts.add(makeConflict(syncId, loc, rem));
                }
            } else if (rem != null) {
                summary.additionCount++;
                summary.entriesToDownload.add(rem);
                summary.estimatedTransferBytes += rem.sizeBytes;
                summary.items.add(new DiffItem(path, ChangeKind.ADDITION, base, null, rem));
            } else if (loc != null) {
                if (base != null) {
                    summary.remoteDeletedCount++;
                    summary.items.add(new DiffItem(path, ChangeKind.REMOTE_DELETED, base, loc, null));
                } else {
                    summary.localOnlyCount++;
                    summary.items.add(new DiffItem(path, ChangeKind.LOCAL_ONLY, null, loc, null));
                }
            }
        }
        return summary;
    }

    @NonNull
    private static SyncContracts.SyncConflict makeConflict(@NonNull String syncId,
                                                           @NonNull SyncContracts.SyncFileEntry local,
                                                           @NonNull SyncContracts.SyncFileEntry remote) {
        SyncContracts.SyncConflict c = new SyncContracts.SyncConflict();
        c.conflictId = "conf_" + Math.abs(local.relativePath.hashCode()) + "_" + System.nanoTime();
        c.syncId = syncId;
        c.category = remote.category != null ? remote.category : local.category;
        c.relativePath = remote.relativePath;
        c.localSha256 = local.sha256;
        c.incomingSha256 = remote.sha256;
        c.localModifiedAtEpochMs = local.modifiedAtEpochMs;
        c.incomingModifiedAtEpochMs = remote.modifiedAtEpochMs;
        c.binary = local.binary || remote.binary;
        c.resolution = SyncContracts.ConflictResolution.UNRESOLVED;
        return c;
    }

    @NonNull
    private static Map<String, SyncContracts.SyncFileEntry> indexByPath(@NonNull SyncContracts.SyncManifest m) {
        Map<String, SyncContracts.SyncFileEntry> map = new LinkedHashMap<>();
        if (m.entries != null) {
            for (SyncContracts.SyncFileEntry e : m.entries) {
                if (e != null && e.relativePath != null) map.put(e.relativePath, e);
            }
        }
        return map;
    }

    @NonNull
    private File baselineFile(@NonNull String peerDeviceId) {
        String safe = peerDeviceId.replaceAll("[^A-Za-z0-9._-]", "_");
        return new File(new File(mRoots.syncDir(), "baselines"), "base_" + safe + ".json");
    }
}
