package net.kdt.pojavlaunch.zero.extensions;

import androidx.annotation.Keep;
import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.zero.core.contracts.ExtensionContracts;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Versioned data models for `.zex` declarative extension packages, cryptographic
 * trust classification, static Git-hostable repositories, and declarative theme payloads.
 */
public final class ZeroExtensionModels {

    public static final int MANIFEST_SCHEMA_VERSION = ExtensionContracts.SCHEMA_VERSION;
    public static final int SDK_API_VERSION = ExtensionContracts.CURRENT_EXTENSION_API_VERSION;

    private ZeroExtensionModels() {}

    @Keep
    public enum TrustStatus {
        /** Signature verified cleanly against an explicitly trusted public key. */
        VERIFIED_SIGNATURE,
        /** Archive SHA-256 matches, but package is unsigned or key is untrusted (does NOT prove publisher identity). */
        UNVERIFIED_CHECKSUM_ONLY,
        /** Cryptographic signature check failed. */
        INVALID_SIGNATURE
    }

    @Keep
    public static final class DependencySpec {
        public String extensionId;
        @Nullable public String minVersion;
    }

    @Keep
    public static final class ZexManifest {
        public int schemaVersion = MANIFEST_SCHEMA_VERSION;
        public String extensionId;
        public String name;
        public String version;
        public String developer;
        @Nullable public String description;
        @Nullable public String changelog;
        public ExtensionContracts.ExtensionType type;
        public String entrypoint;
        public int minLauncherVersionCode = 1;
        public int maxLauncherVersionCode = Integer.MAX_VALUE;
        public int minExtensionApiVersion = 1;
        public int maxExtensionApiVersion = SDK_API_VERSION;
        public List<ExtensionContracts.ExtensionPermission> permissions = new ArrayList<>();
        public List<DependencySpec> dependencies = new ArrayList<>();
        public Map<String, String> fileSha256 = new LinkedHashMap<>();
        @Nullable public String signerKeyId;
        @Nullable public String signatureBase64;
        @Nullable public String signatureAlgorithm; // e.g. SHA256withECDSA or SHA256withRSA
        /** Optional UI-only card metadata. Assets remain ordinary validated package files. */
        @Nullable public CardPresentation cardPresentation;
    }

    @Keep
    public static final class CardPresentation {
        @Nullable public String avatarPath;
        @Nullable public String bannerPath;
    }

    @Keep
    public static final class InstalledExtension {
        public int schemaVersion = 1;
        public String extensionId;
        public String activeVersion;
        @Nullable public String previousVersion;
        public ExtensionContracts.LifecycleState state = ExtensionContracts.LifecycleState.INSTALLED_DISABLED;
        public TrustStatus trustStatus = TrustStatus.UNVERIFIED_CHECKSUM_ONLY;
        public long installedSizeBytes;
        public long installedAtEpochMs;
        public long updatedAtEpochMs;
        @Nullable public String lastErrorMessage;
        public String packageSha256;
        public ZexManifest manifest;
    }

    @Keep
    public static final class DeclarativeThemePayload {
        public int schemaVersion = 1;
        @Nullable public String themeName;
        @Nullable public String bgHex;
        @Nullable public String surfaceHex;
        @Nullable public String accentHex;
        @Nullable public String textPrimaryHex;
        @Nullable public String textSecondaryHex;
    }

    @Keep
    public static final class DeclarativeNavContribution {
        public String extensionId;
        public String label;
        @Nullable public String summary;
    }

    @Keep
    public static final class CatalogueEntry {
        public String extensionId;
        public String name;
        public String developer;
        public String latestVersion;
        @Nullable public String changelog;
        public ExtensionContracts.ExtensionType type;
        public String packageUrl;
        public String packageSha256;
        @Nullable public String signerKeyId;
        @Nullable public String signatureBase64;
    }

    @Keep
    public static final class StaticCatalogueIndex {
        public int schemaVersion = 1;
        public String repositoryName;
        public long generatedAtEpochMs;
        public List<CatalogueEntry> extensions = new ArrayList<>();
    }
}
