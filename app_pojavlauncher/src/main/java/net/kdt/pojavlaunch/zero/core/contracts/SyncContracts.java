package net.kdt.pojavlaunch.zero.core.contracts;

import androidx.annotation.Keep;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Versioned data contracts for Zero Sync devices, manifests, file entries,
 * history records, and conflict records.
 */
public final class SyncContracts {

    public static final int SCHEMA_VERSION = 1;
    public static final String CONTRACT_DEVICE = "zero.sync.device";
    public static final String CONTRACT_MANIFEST = "zero.sync.manifest";
    public static final String CONTRACT_CONFLICT = "zero.sync.conflict";

    private SyncContracts() {}

    @Keep
    public enum SyncCategory {
        PROFILES,
        CONTROLS,
        CURSORS_AND_THEMES,
        LAUNCHER_SETTINGS,
        MODPACKS_AND_MODS,
        WORLDS
    }

    @Keep
    public enum SyncDirection {
        SEND,
        RECEIVE,
        BIDIRECTIONAL
    }

    @Keep
    public enum SyncStatus {
        PENDING,
        IN_PROGRESS,
        COMPLETED,
        FAILED,
        CANCELLED,
        ROLLED_BACK
    }

    @Keep
    public enum ConflictResolution {
        UNRESOLVED,
        KEEP_LOCAL,
        TAKE_INCOMING,
        COMPARE,
        SAFE_MERGE;

        /** Binary files (such as Minecraft world data) must never be merged. */
        public boolean isAllowedForBinary() {
            return this != SAFE_MERGE;
        }
    }

    @Keep
    public static final class SyncDevice {
        public int schemaVersion = SCHEMA_VERSION;
        public String deviceId;
        public String displayName;
        public String publicKeyFingerprint;
        public long pairedAtEpochMs;
        public long lastSyncAtEpochMs;
        public boolean trusted;
        @Nullable public String lastKnownLocalEndpoint;
    }

    @Keep
    public static final class SyncFileEntry {
        public String relativePath;
        public SyncCategory category;
        public String sha256;
        public long sizeBytes;
        public long modifiedAtEpochMs;
        public boolean binary;
    }

    @Keep
    public static final class SyncManifest {
        public int schemaVersion = SCHEMA_VERSION;
        public String syncId;
        public String sourceDeviceId;
        public long createdAtEpochMs;
        public List<SyncCategory> selectedCategories = new ArrayList<>();
        public List<SyncFileEntry> entries = new ArrayList<>();
    }

    @Keep
    public static final class SyncConflict {
        public int schemaVersion = SCHEMA_VERSION;
        public String conflictId;
        public String syncId;
        public SyncCategory category;
        public String relativePath;
        @Nullable public String localSha256;
        @Nullable public String incomingSha256;
        public long localModifiedAtEpochMs;
        public long incomingModifiedAtEpochMs;
        public boolean binary;
        public ConflictResolution resolution = ConflictResolution.UNRESOLVED;
        public long resolvedAtEpochMs;
    }

    @Keep
    public static final class SyncHistoryRecord {
        public int schemaVersion = SCHEMA_VERSION;
        public String syncId;
        public String deviceId;
        @Nullable public String peerDisplayName;
        public SyncDirection direction;
        public SyncStatus status;
        public long startedAtEpochMs;
        public long finishedAtEpochMs;
        public List<SyncCategory> categories = new ArrayList<>();
        public int addedCount;
        public int updatedCount;
        public int skippedUnchangedCount;
        public int conflictCount;
        public long bytesTransferred;
        public boolean rollbackAvailable;
        @Nullable public String summary;
    }
}
