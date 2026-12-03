package net.kdt.pojavlaunch.zero.profiles;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.zero.core.contracts.ProfileContracts;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Full schema-v1 model for Zero Profiles (distinct from physical instance directories),
 * supporting environment configuration, loader/mod metadata, graphics & controls settings,
 * overview telemetry, and cross-profile comparison.
 */
public final class ZeroProfileData {

    public static final int SCHEMA_VERSION = ProfileContracts.SCHEMA_VERSION;
    public static final String CONTRACT_TYPE = "zero.profile.record";

    private ZeroProfileData() {}

    @Keep
    public static final class ModRef {
        public String modId;
        public String version;
        @Nullable public String fileName;
        public boolean required = true;

        public ModRef() {}

        public ModRef(@NonNull String modId, @Nullable String version, @Nullable String fileName, boolean required) {
            this.modId = modId;
            this.version = version;
            this.fileName = fileName;
            this.required = required;
        }
    }

    @Keep
    public static final class ProfileRecord {
        public int schemaVersion = SCHEMA_VERSION;
        public String profileId;
        public String name;
        @Nullable public String description;
        public ProfileContracts.BundleType bundleType = ProfileContracts.BundleType.CONFIGURATION_ONLY;

        public String mcVersionId;
        @Nullable public String modLoader;
        @Nullable public String modLoaderVersion;
        @Nullable public String runtimeName;
        @Nullable public String jvmArgs;
        public int memoryMb;
        @Nullable public String rendererId;

        public Map<String, String> graphicsSettings = new LinkedHashMap<>();
        public List<ModRef> modReferences = new ArrayList<>();
        public List<String> modConfigPaths = new ArrayList<>();
        public List<String> resourcePackRefs = new ArrayList<>();
        public List<String> shaderPackRefs = new ArrayList<>();

        @Nullable public String controlFileName;
        public Map<String, String> keyBindings = new LinkedHashMap<>();
        public Map<String, String> launcherSettings = new LinkedHashMap<>();

        @Nullable public String linkedInstanceKey;
        public long storageEstimateBytes;
        public long createdAtEpochMs;
        public long updatedAtEpochMs;
        public long lastUsedAtEpochMs;
        /** Preserves unrecognised JSON fields written by newer schema minor extensions. */
        public Map<String, com.google.gson.JsonElement> preservedUnknownFields = new LinkedHashMap<>();

        public ProfileRecord deepCopy() {
            ProfileRecord copy = new ProfileRecord();
            copy.schemaVersion = schemaVersion;
            copy.profileId = profileId;
            copy.name = name;
            copy.description = description;
            copy.bundleType = bundleType;
            copy.mcVersionId = mcVersionId;
            copy.modLoader = modLoader;
            copy.modLoaderVersion = modLoaderVersion;
            copy.runtimeName = runtimeName;
            copy.jvmArgs = jvmArgs;
            copy.memoryMb = memoryMb;
            copy.rendererId = rendererId;
            if (graphicsSettings != null) copy.graphicsSettings.putAll(graphicsSettings);
            if (modReferences != null) {
                for (ModRef r : modReferences) {
                    if (r != null) copy.modReferences.add(new ModRef(r.modId, r.version, r.fileName, r.required));
                }
            }
            if (modConfigPaths != null) copy.modConfigPaths.addAll(modConfigPaths);
            if (resourcePackRefs != null) copy.resourcePackRefs.addAll(resourcePackRefs);
            if (shaderPackRefs != null) copy.shaderPackRefs.addAll(shaderPackRefs);
            copy.controlFileName = controlFileName;
            if (keyBindings != null) copy.keyBindings.putAll(keyBindings);
            if (launcherSettings != null) copy.launcherSettings.putAll(launcherSettings);
            copy.linkedInstanceKey = linkedInstanceKey;
            copy.storageEstimateBytes = storageEstimateBytes;
            copy.createdAtEpochMs = createdAtEpochMs;
            copy.updatedAtEpochMs = updatedAtEpochMs;
            copy.lastUsedAtEpochMs = lastUsedAtEpochMs;
            if (preservedUnknownFields != null) {
                for (Map.Entry<String, com.google.gson.JsonElement> e : preservedUnknownFields.entrySet()) {
                    if (e.getValue() != null) {
                        copy.preservedUnknownFields.put(e.getKey(), e.getValue().deepCopy());
                    }
                }
            }
            return copy;
        }
    }

    @Keep
    public static final class ProfileOverview {
        public String profileId;
        public String name;
        @Nullable public String description;
        public ProfileContracts.BundleType bundleType;
        public String mcVersionId;
        @Nullable public String modLoader;
        @Nullable public String rendererId;
        @Nullable public String runtimeName;
        public int modCount;
        public long storageEstimateBytes;
        @Nullable public String linkedInstanceKey;
        public long createdAtEpochMs;
        public long updatedAtEpochMs;
        public long lastUsedAtEpochMs;
    }

    @Keep
    public static final class FieldDiff {
        public final String field;
        @Nullable public final String leftValue;
        @Nullable public final String rightValue;

        public FieldDiff(@NonNull String field, @Nullable String leftValue, @Nullable String rightValue) {
            this.field = field;
            this.leftValue = leftValue;
            this.rightValue = rightValue;
        }
    }

    @Keep
    public static final class ProfileComparison {
        public String leftProfileId;
        public String rightProfileId;
        public boolean environmentCompatible;
        public String compatibilityNote;
        public final List<FieldDiff> fieldDiffs = new ArrayList<>();
        public final List<String> onlyInLeftMods = new ArrayList<>();
        public final List<String> onlyInRightMods = new ArrayList<>();
        public final List<String> onlyInLeftResourcePacks = new ArrayList<>();
        public final List<String> onlyInRightResourcePacks = new ArrayList<>();
        public final List<String> onlyInLeftShaderPacks = new ArrayList<>();
        public final List<String> onlyInRightShaderPacks = new ArrayList<>();
        public final List<FieldDiff> graphicsDiffs = new ArrayList<>();
        public final List<FieldDiff> keyBindingDiffs = new ArrayList<>();
        public final List<FieldDiff> launcherSettingsDiffs = new ArrayList<>();

        public boolean hasDifferences() {
            return !fieldDiffs.isEmpty()
                    || !onlyInLeftMods.isEmpty()
                    || !onlyInRightMods.isEmpty()
                    || !onlyInLeftResourcePacks.isEmpty()
                    || !onlyInRightResourcePacks.isEmpty()
                    || !onlyInLeftShaderPacks.isEmpty()
                    || !onlyInRightShaderPacks.isEmpty()
                    || !graphicsDiffs.isEmpty()
                    || !keyBindingDiffs.isEmpty()
                    || !launcherSettingsDiffs.isEmpty();
        }
    }
}
