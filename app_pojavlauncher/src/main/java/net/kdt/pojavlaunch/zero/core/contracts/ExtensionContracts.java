package net.kdt.pojavlaunch.zero.core.contracts;

import androidx.annotation.Keep;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Versioned data contracts for declarative Zero Extensions (.zex),
 * permissions, compatibility constraints, and lifecycle state.
 */
public final class ExtensionContracts {

    public static final int SCHEMA_VERSION = 1;
    public static final int CURRENT_EXTENSION_API_VERSION = 1;
    public static final String CONTRACT_MANIFEST = "zero.extension.manifest";
    public static final String CONTRACT_LIFECYCLE = "zero.extension.lifecycle";

    private ExtensionContracts() {}

    /** Declarative-only extension types. Executable plugins/scripts are disallowed. */
    @Keep
    public enum ExtensionType {
        THEME_PACK,
        CONTROL_LAYOUT,
        CURSOR_PACK,
        DECLARATIVE_CONFIG
    }

    @Keep
    public enum ExtensionPermission {
        READ_PROFILE_METADATA,
        READ_RENDERER_INFO,
        APPLY_THEME_TOKENS,
        PROVIDE_CONTROL_LAYOUT,
        PROVIDE_CURSOR_ASSETS,
        PROVIDE_CONFIG_PRESETS
    }

    @Keep
    public enum LifecycleState {
        INSTALLED_DISABLED,
        ENABLED,
        FAILED_QUARANTINED,
        ROLLED_BACK,
        UNINSTALLED
    }

    @Keep
    public static final class CompatibilityRange {
        public int minLauncherVersionCode = 1;
        public int maxLauncherVersionCode = Integer.MAX_VALUE;
        public int minExtensionApiVersion = 1;
        public int maxExtensionApiVersion = CURRENT_EXTENSION_API_VERSION;
    }

    @Keep
    public static final class ExtensionManifest {
        public int schemaVersion = SCHEMA_VERSION;
        public String extensionId;
        public String name;
        public String version;
        public String author;
        @Nullable public String description;
        public ExtensionType type;
        public List<ExtensionPermission> permissions = new ArrayList<>();
        public CompatibilityRange compatibility = new CompatibilityRange();
        public List<String> dependencies = new ArrayList<>();
        public List<String> entryFiles = new ArrayList<>();
        @Nullable public String packageSha256;
    }

    @Keep
    public static final class ExtensionLifecycleRecord {
        public int schemaVersion = SCHEMA_VERSION;
        public String extensionId;
        public String activeVersion;
        @Nullable public String previousVersion;
        public ExtensionType type;
        public LifecycleState state = LifecycleState.INSTALLED_DISABLED;
        public long installedAtEpochMs;
        public long updatedAtEpochMs;
        @Nullable public String lastErrorCode;
        public String packageSha256;
        public ExtensionManifest manifest;
    }
}
