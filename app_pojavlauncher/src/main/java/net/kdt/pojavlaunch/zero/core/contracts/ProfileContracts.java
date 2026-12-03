package net.kdt.pojavlaunch.zero.core.contracts;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Versioned data contracts for Zero Profiles and profile revisions.
 * Strictly excludes user authentication tokens and private account payloads.
 */
public final class ProfileContracts {

    public static final int SCHEMA_VERSION = 1;
    public static final String CONTRACT_SNAPSHOT = "zero.profile.snapshot";
    public static final String CONTRACT_REVISION = "zero.profile.revision";

    private ProfileContracts() {}

    @Keep
    public enum BundleType {
        COMPLETE,
        CONFIGURATION_ONLY,
        MODPACK_REFERENCE,
        CUSTOM
    }

    @Keep
    public static final class ProfileSnapshot {
        public int schemaVersion = SCHEMA_VERSION;
        public String profileKey;
        public String name;
        public BundleType bundleType = BundleType.CONFIGURATION_ONLY;
        public String mcVersionId;
        @Nullable public String modLoader;
        @Nullable public String modLoaderVersion;
        @Nullable public String rendererId;
        @Nullable public String runtimeName;
        public int memoryMb;
        @Nullable public String jvmArgs;
        @Nullable public String controlFileName;
        public boolean includesMods;
        public boolean includesOptions;
        public boolean includesResourcePacks;
        public boolean includesShaderPacks;
        public boolean includesWorlds;
        public List<String> modReferences = new ArrayList<>();
        public long updatedAtEpochMs;
        @Nullable public String contentSha256;
    }

    @Keep
    public static final class ProfileRevision {
        public int schemaVersion = SCHEMA_VERSION;
        public String revisionId;
        public String profileKey;
        @Nullable public String parentRevisionId;
        public BundleType bundleType = BundleType.CONFIGURATION_ONLY;
        public long createdAtEpochMs;
        public String summary;
        public String snapshotRelativePath;
        public String sha256;
    }

    @NonNull
    public static ProfileSnapshot emptyTemplate(@NonNull String profileKey, @NonNull String name) {
        ProfileSnapshot snap = new ProfileSnapshot();
        snap.profileKey = profileKey;
        snap.name = name;
        snap.updatedAtEpochMs = System.currentTimeMillis();
        return snap;
    }
}
