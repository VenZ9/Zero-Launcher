package net.kdt.pojavlaunch.zero.profiles;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.zero.core.ZeroArchiveSafety;
import net.kdt.pojavlaunch.zero.core.ZeroError;
import net.kdt.pojavlaunch.zero.core.ZeroId;
import net.kdt.pojavlaunch.zero.core.ZeroJsonMigrator;
import net.kdt.pojavlaunch.zero.core.ZeroJsonStore;
import net.kdt.pojavlaunch.zero.core.ZeroOperationLog;
import net.kdt.pojavlaunch.zero.core.ZeroResult;
import net.kdt.pojavlaunch.zero.core.ZeroSecretRedactor;
import net.kdt.pojavlaunch.zero.core.ZeroStorageRoots;
import net.kdt.pojavlaunch.zero.core.contracts.ProfileContracts;
import net.kdt.pojavlaunch.zero.core.contracts.ZeroContractValidator;
import net.kdt.pojavlaunch.zero.core.contracts.ZeroSystemServices;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Local lifecycle manager for Zero Profiles (CRUD, duplicate, clone, compare,
 * metadata overview, initial snapshot support, and schema v0->v1 migration).
 */
public final class ZeroProfileManager implements ZeroSystemServices.ProfilesService {

    private static final String COMP = "zero.profiles.manager";

    private final ZeroStorageRoots mRoots;
    private final ZeroJsonStore mJsonStore;
    private final ZeroJsonMigrator mMigrator;

    public ZeroProfileManager(@NonNull ZeroStorageRoots roots) {
        this(roots, new ZeroJsonStore(ZeroProfileGson.create()));
    }

    public ZeroProfileManager(@NonNull ZeroStorageRoots roots, @NonNull ZeroJsonStore jsonStore) {
        this.mRoots = Objects.requireNonNull(roots, "roots");
        this.mJsonStore = Objects.requireNonNull(jsonStore, "jsonStore");
        this.mMigrator = createDefaultMigrator();
    }

    @NonNull
    public static ZeroJsonMigrator createDefaultMigrator() {
        return new ZeroJsonMigrator().registerStep(0, payload -> {
            if (!payload.has("bundleType")) {
                payload.addProperty("bundleType", ProfileContracts.BundleType.CONFIGURATION_ONLY.name());
            }
            if (!payload.has("profileId") && payload.has("profileKey")) {
                payload.addProperty("profileId", payload.get("profileKey").getAsString());
            }
            if (!payload.has("mcVersionId") && payload.has("lastVersionId")) {
                payload.addProperty("mcVersionId", payload.get("lastVersionId").getAsString());
            }
            if (!payload.has("updatedAtEpochMs")) {
                payload.addProperty("updatedAtEpochMs", System.currentTimeMillis());
            }
            if (!payload.has("createdAtEpochMs")) {
                payload.addProperty("createdAtEpochMs", payload.get("updatedAtEpochMs").getAsLong());
            }
            return payload;
        });
    }

    @NonNull
    public ZeroStorageRoots getRoots() {
        return mRoots;
    }

    @NonNull
    public File recordsDir() {
        return new File(mRoots.profilesDir(), "records");
    }

    @NonNull
    public File snapshotsDir(@NonNull String profileId) {
        return new File(mRoots.profileRevisionsDir(), ZeroId.sanitizeSlug(profileId, "profile"));
    }

    @NonNull
    public ZeroResult<ZeroProfileData.ProfileRecord> createProfile(@NonNull ZeroProfileData.ProfileRecord input) {
        ZeroProfileData.ProfileRecord record = input.deepCopy();
        long now = System.currentTimeMillis();
        if (record.profileId == null || record.profileId.trim().isEmpty()) {
            record.profileId = "zp_" + ZeroId.sanitizeSlug(record.name, "profile")
                    + "_" + Integer.toHexString((int) (now & 0xFFFF));
        } else {
            record.profileId = ZeroId.sanitizeSlug(record.profileId, "zp_" + now);
        }
        record.schemaVersion = ZeroProfileData.SCHEMA_VERSION;
        if (record.createdAtEpochMs <= 0) record.createdAtEpochMs = now;
        record.updatedAtEpochMs = now;

        File file = recordFile(record.profileId);
        if (file.exists()) {
            return ZeroResult.fail(ZeroError.Code.ALREADY_EXISTS, COMP,
                    "Zero profile already exists: " + record.profileId);
        }

        ZeroProfileValidator.ValidationReport report = ZeroProfileValidator.validate(record, null, null, false);
        if (report.hasErrors()) {
            return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP,
                    "Profile validation failed", report.formatSummary());
        }

        ZeroResult<Void> write = mJsonStore.writeVersioned(
                file, ZeroProfileData.CONTRACT_TYPE, ZeroProfileData.SCHEMA_VERSION, record);
        if (write.isFailure()) return ZeroResult.fail(write.getError());

        ZeroOperationLog.global().info(COMP, "create", "Created Zero profile " + record.profileId);
        return ZeroResult.ok(record);
    }

    @NonNull
    public ZeroResult<ZeroProfileData.ProfileRecord> getProfile(@NonNull String profileId) {
        if (!ZeroId.isSafeIdentifier(profileId)) {
            return ZeroResult.fail(ZeroError.Code.INVALID_ARGUMENT, COMP, "Invalid profileId: " + profileId);
        }
        return mJsonStore.readVersioned(
                recordFile(profileId),
                ZeroProfileData.CONTRACT_TYPE,
                ZeroProfileData.SCHEMA_VERSION,
                ZeroProfileData.ProfileRecord.class,
                mMigrator
        );
    }

    @NonNull
    public ZeroResult<ZeroProfileData.ProfileRecord> updateProfile(@NonNull ZeroProfileData.ProfileRecord updated) {
        if (!ZeroId.isSafeIdentifier(updated.profileId)) {
            return ZeroResult.fail(ZeroError.Code.INVALID_ARGUMENT, COMP, "Valid profileId required for update");
        }
        File target = recordFile(updated.profileId);
        if (!target.exists()) {
            return ZeroResult.fail(ZeroError.Code.NOT_FOUND, COMP, "Zero profile not found: " + updated.profileId);
        }
        ZeroProfileData.ProfileRecord copy = updated.deepCopy();
        copy.schemaVersion = ZeroProfileData.SCHEMA_VERSION;
        copy.updatedAtEpochMs = System.currentTimeMillis();
        ZeroProfileValidator.ValidationReport report = ZeroProfileValidator.validate(copy, null, null, false);
        if (report.hasErrors()) {
            return ZeroResult.fail(ZeroError.Code.VALIDATION_FAILED, COMP,
                    "Profile validation failed", report.formatSummary());
        }
        ZeroResult<Void> write = mJsonStore.writeVersioned(
                target, ZeroProfileData.CONTRACT_TYPE, ZeroProfileData.SCHEMA_VERSION, copy);
        if (write.isFailure()) return ZeroResult.fail(write.getError());

        ZeroOperationLog.global().info(COMP, "update", "Updated Zero profile " + copy.profileId);
        return ZeroResult.ok(copy);
    }

    @NonNull
    public ZeroResult<ZeroProfileData.ProfileRecord> saveOrReplace(@NonNull ZeroProfileData.ProfileRecord record) {
        if (record.profileId != null && recordFile(ZeroId.sanitizeSlug(record.profileId, "p")).exists()) {
            return updateProfile(record);
        }
        return createProfile(record);
    }

    @NonNull
    public ZeroResult<ZeroProfileData.ProfileRecord> duplicateOrClone(@NonNull String sourceProfileId,
                                                                      @NonNull String newName,
                                                                      boolean independentClone) {
        ZeroResult<ZeroProfileData.ProfileRecord> loaded = getProfile(sourceProfileId);
        if (loaded.isFailure()) return loaded;

        ZeroProfileData.ProfileRecord copy = loaded.requireValue().deepCopy();
        copy.profileId = "zp_" + ZeroId.sanitizeSlug(newName, "clone") + "_" + ZeroId.newUuid().substring(0, 6);
        copy.name = newName;
        if (independentClone) {
            // An independent clone does not point back to the original instance key unless re-linked.
            copy.linkedInstanceKey = null;
        }
        long now = System.currentTimeMillis();
        copy.createdAtEpochMs = now;
        copy.updatedAtEpochMs = now;
        copy.lastUsedAtEpochMs = 0L;
        return createProfile(copy);
    }

    @NonNull
    public ZeroResult<Void> deleteProfile(@NonNull String profileId) {
        if (!ZeroId.isSafeIdentifier(profileId)) {
            return ZeroResult.fail(ZeroError.Code.INVALID_ARGUMENT, COMP, "Invalid profileId");
        }
        File target = recordFile(profileId);
        if (!target.exists()) {
            return ZeroResult.fail(ZeroError.Code.NOT_FOUND, COMP, "Profile not found: " + profileId);
        }
        // Preserve a recoverable deleted copy inside backups before removing active record.
        File trashDir = new File(mRoots.profileBackupsDir(), "deleted");
        if (!trashDir.exists()) //noinspection ResultOfMethodCallIgnored
            trashDir.mkdirs();
        File bak = ZeroJsonStore.backupFile(target);
        if (bak.exists()) //noinspection ResultOfMethodCallIgnored
            bak.delete();
        File trashTarget = new File(trashDir, profileId + "_" + System.currentTimeMillis() + ".json.deleted");
        if (!target.renameTo(trashTarget) && !target.delete()) {
            return ZeroResult.fail(ZeroError.Code.IO_ERROR, COMP, "Failed removing profile file");
        }
        ZeroOperationLog.global().info(COMP, "delete", "Deleted Zero profile " + profileId);
        return ZeroResult.ok(null);
    }

    @NonNull
    public ZeroResult<List<ZeroProfileData.ProfileOverview>> listOverviews() {
        File dir = recordsDir();
        if (!dir.exists()) return ZeroResult.ok(Collections.emptyList());
        File[] files = dir.listFiles((d, name) -> name.endsWith(".json"));
        if (files == null || files.length == 0) return ZeroResult.ok(Collections.emptyList());
        Arrays.sort(files);

        List<ZeroProfileData.ProfileOverview> overviews = new ArrayList<>();
        for (File f : files) {
            String id = f.getName().substring(0, f.getName().length() - 5);
            ZeroResult<ZeroProfileData.ProfileRecord> loaded = getProfile(id);
            if (loaded.isSuccess()) {
                overviews.add(toOverview(loaded.requireValue()));
            }
        }
        overviews.sort((a, b) -> Long.compare(b.updatedAtEpochMs, a.updatedAtEpochMs));
        return ZeroResult.ok(overviews);
    }

    @NonNull
    public ZeroResult<ZeroProfileData.ProfileComparison> compareProfiles(@NonNull String leftId,
                                                                         @NonNull String rightId) {
        ZeroResult<ZeroProfileData.ProfileRecord> leftRes = getProfile(leftId);
        if (leftRes.isFailure()) return ZeroResult.fail(leftRes.getError());
        ZeroResult<ZeroProfileData.ProfileRecord> rightRes = getProfile(rightId);
        if (rightRes.isFailure()) return ZeroResult.fail(rightRes.getError());
        return ZeroResult.ok(compareRecords(leftRes.requireValue(), rightRes.requireValue()));
    }

    @NonNull
    public static ZeroProfileData.ProfileComparison compareRecords(@NonNull ZeroProfileData.ProfileRecord left,
                                                                   @NonNull ZeroProfileData.ProfileRecord right) {
        ZeroProfileData.ProfileComparison cmp = new ZeroProfileData.ProfileComparison();
        cmp.leftProfileId = left.profileId;
        cmp.rightProfileId = right.profileId;

        boolean sameMc = Objects.equals(safeLower(left.mcVersionId), safeLower(right.mcVersionId));
        String leftLoader = left.modLoader == null || left.modLoader.trim().isEmpty() ? "vanilla" : left.modLoader.trim().toLowerCase(Locale.ROOT);
        String rightLoader = right.modLoader == null || right.modLoader.trim().isEmpty() ? "vanilla" : right.modLoader.trim().toLowerCase(Locale.ROOT);
        boolean sameLoader = leftLoader.equals(rightLoader);
        cmp.environmentCompatible = sameMc && sameLoader;
        if (cmp.environmentCompatible) {
            cmp.compatibilityNote = "Compatible Minecraft version (" + left.mcVersionId + ") and loader (" + leftLoader + ").";
        } else {
            cmp.compatibilityNote = "Incompatible environment: "
                    + left.mcVersionId + "/" + leftLoader + " vs " + right.mcVersionId + "/" + rightLoader + ".";
        }

        compareField(cmp.fieldDiffs, "bundleType", String.valueOf(left.bundleType), String.valueOf(right.bundleType));
        compareField(cmp.fieldDiffs, "mcVersionId", left.mcVersionId, right.mcVersionId);
        compareField(cmp.fieldDiffs, "modLoader", left.modLoader, right.modLoader);
        compareField(cmp.fieldDiffs, "modLoaderVersion", left.modLoaderVersion, right.modLoaderVersion);
        compareField(cmp.fieldDiffs, "runtimeName", left.runtimeName, right.runtimeName);
        compareField(cmp.fieldDiffs, "rendererId", left.rendererId, right.rendererId);
        compareField(cmp.fieldDiffs, "memoryMb", String.valueOf(left.memoryMb), String.valueOf(right.memoryMb));
        compareField(cmp.fieldDiffs, "jvmArgs", left.jvmArgs, right.jvmArgs);
        compareField(cmp.fieldDiffs, "controlFileName", left.controlFileName, right.controlFileName);

        diffLists(modKeys(left), modKeys(right), cmp.onlyInLeftMods, cmp.onlyInRightMods);
        diffLists(toSetLower(left.resourcePackRefs), toSetLower(right.resourcePackRefs),
                cmp.onlyInLeftResourcePacks, cmp.onlyInRightResourcePacks);
        diffLists(toSetLower(left.shaderPackRefs), toSetLower(right.shaderPackRefs),
                cmp.onlyInLeftShaderPacks, cmp.onlyInRightShaderPacks);

        compareMaps(cmp.graphicsDiffs, left.graphicsSettings, right.graphicsSettings);
        compareMaps(cmp.keyBindingDiffs, left.keyBindings, right.keyBindings);
        compareMaps(cmp.launcherSettingsDiffs, left.launcherSettings, right.launcherSettings);
        return cmp;
    }

    /** Captures a named snapshot of a profile's current state without modifying any instance. */
    @NonNull
    public ZeroResult<ProfileContracts.ProfileRevision> captureRevisionSnapshot(@NonNull String profileId,
                                                                              @NonNull String summary,
                                                                              @Nullable String parentRevisionId) {
        ZeroResult<ZeroProfileData.ProfileRecord> loaded = getProfile(profileId);
        if (loaded.isFailure()) return ZeroResult.fail(loaded.getError());
        ZeroProfileData.ProfileRecord rec = loaded.requireValue();

        String revId = ZeroId.newRevisionId();
        String relPath = ZeroId.sanitizeSlug(profileId, "profile") + "/" + revId + ".json";
        File snapshotFile = new File(mRoots.profileRevisionsDir(), relPath);
        ZeroResult<Void> wrote = mJsonStore.writeVersioned(
                snapshotFile, ZeroProfileData.CONTRACT_TYPE, ZeroProfileData.SCHEMA_VERSION, rec);
        if (wrote.isFailure()) return ZeroResult.fail(wrote.getError());

        try {
            ProfileContracts.ProfileRevision rev = new ProfileContracts.ProfileRevision();
            rev.revisionId = revId;
            rev.profileKey = rec.profileId;
            rev.parentRevisionId = parentRevisionId;
            rev.bundleType = rec.bundleType;
            rev.createdAtEpochMs = System.currentTimeMillis();
            rev.summary = summary.trim().isEmpty() ? "Snapshot" : summary.trim();
            rev.snapshotRelativePath = relPath;
            rev.sha256 = ZeroArchiveSafety.sha256File(snapshotFile);

            File revMetaFile = new File(snapshotsDir(profileId), revId + ".rev.json");
            mJsonStore.writeVersioned(revMetaFile, ProfileContracts.CONTRACT_REVISION, ProfileContracts.SCHEMA_VERSION, rev);
            return ZeroResult.ok(rev);
        } catch (Throwable t) {
            return ZeroResult.fail(ZeroError.fromException(ZeroError.Code.IO_ERROR, COMP, "Snapshot checksum failed", t));
        }
    }

    @NonNull
    public ZeroResult<ZeroProfileData.ProfileRecord> readRevisionSnapshot(@NonNull String profileId,
                                                                          @NonNull String revisionId) {
        if (!ZeroId.isSafeIdentifier(profileId) || !ZeroId.isSafeIdentifier(revisionId)) {
            return ZeroResult.fail(ZeroError.Code.INVALID_ARGUMENT, COMP, "Invalid profileId or revisionId");
        }
        File snapFile = new File(snapshotsDir(profileId), revisionId + ".json");
        return mJsonStore.readVersioned(snapFile, ZeroProfileData.CONTRACT_TYPE,
                ZeroProfileData.SCHEMA_VERSION, ZeroProfileData.ProfileRecord.class, mMigrator);
    }

    @NonNull
    public ZeroResult<ZeroProfileData.ProfileRecord> restoreRevisionToProfile(@NonNull String profileId,
                                                                              @NonNull String revisionId) {
        ZeroResult<ZeroProfileData.ProfileRecord> snapRes = readRevisionSnapshot(profileId, revisionId);
        if (snapRes.isFailure()) return snapRes;
        ZeroProfileData.ProfileRecord restored = snapRes.requireValue().deepCopy();
        restored.profileId = profileId;
        return saveOrReplace(restored);
    }

    @NonNull
    public static ZeroProfileData.ProfileOverview toOverview(@NonNull ZeroProfileData.ProfileRecord r) {
        ZeroProfileData.ProfileOverview ov = new ZeroProfileData.ProfileOverview();
        ov.profileId = r.profileId;
        ov.name = r.name;
        ov.description = r.description;
        ov.bundleType = r.bundleType;
        ov.mcVersionId = r.mcVersionId;
        ov.modLoader = r.modLoader;
        ov.rendererId = r.rendererId;
        ov.runtimeName = r.runtimeName;
        ov.modCount = r.modReferences != null ? r.modReferences.size() : 0;
        ov.storageEstimateBytes = r.storageEstimateBytes;
        ov.linkedInstanceKey = r.linkedInstanceKey;
        ov.createdAtEpochMs = r.createdAtEpochMs;
        ov.updatedAtEpochMs = r.updatedAtEpochMs;
        ov.lastUsedAtEpochMs = r.lastUsedAtEpochMs;
        return ov;
    }

    @NonNull
    public static ProfileContracts.ProfileSnapshot toContractSnapshot(@NonNull ZeroProfileData.ProfileRecord r) {
        ProfileContracts.ProfileSnapshot snap = new ProfileContracts.ProfileSnapshot();
        snap.profileKey = r.profileId;
        snap.name = r.name;
        snap.bundleType = r.bundleType;
        snap.mcVersionId = r.mcVersionId;
        snap.modLoader = r.modLoader;
        snap.modLoaderVersion = r.modLoaderVersion;
        snap.rendererId = r.rendererId;
        snap.runtimeName = r.runtimeName;
        snap.memoryMb = r.memoryMb;
        snap.jvmArgs = r.jvmArgs;
        snap.controlFileName = r.controlFileName;
        snap.includesMods = r.modReferences != null && !r.modReferences.isEmpty();
        snap.includesOptions = r.graphicsSettings != null && !r.graphicsSettings.isEmpty();
        snap.includesResourcePacks = r.resourcePackRefs != null && !r.resourcePackRefs.isEmpty();
        snap.includesShaderPacks = r.shaderPackRefs != null && !r.shaderPackRefs.isEmpty();
        snap.updatedAtEpochMs = r.updatedAtEpochMs;
        if (r.modReferences != null) {
            for (ZeroProfileData.ModRef m : r.modReferences) {
                if (m != null && m.modId != null) {
                    snap.modReferences.add(m.modId + (m.version != null ? "@" + m.version : ""));
                }
            }
        }
        return snap;
    }

    // ── ZeroSystemServices.ProfilesService implementation ────────────────────

    @NonNull
    @Override
    public ZeroResult<List<ProfileContracts.ProfileSnapshot>> listProfiles() {
        File dir = recordsDir();
        if (!dir.exists()) return ZeroResult.ok(Collections.emptyList());
        File[] files = dir.listFiles((d, name) -> name.endsWith(".json"));
        if (files == null || files.length == 0) return ZeroResult.ok(Collections.emptyList());
        List<ProfileContracts.ProfileSnapshot> list = new ArrayList<>();
        for (File f : files) {
            String id = f.getName().substring(0, f.getName().length() - 5);
            ZeroResult<ZeroProfileData.ProfileRecord> res = getProfile(id);
            if (res.isSuccess()) {
                list.add(toContractSnapshot(res.requireValue()));
            }
        }
        return ZeroResult.ok(list);
    }

    @NonNull
    @Override
    public ZeroResult<ProfileContracts.ProfileSnapshot> validateProfileSnapshot(
            @NonNull ProfileContracts.ProfileSnapshot snapshot) {
        return ZeroContractValidator.validateProfileSnapshot(snapshot);
    }

    @NonNull
    @Override
    public ZeroResult<List<ProfileContracts.ProfileRevision>> listRevisions(@NonNull String profileKey) {
        File dir = snapshotsDir(profileKey);
        if (!dir.exists()) return ZeroResult.ok(Collections.emptyList());
        File[] files = dir.listFiles((d, name) -> name.endsWith(".rev.json"));
        if (files == null || files.length == 0) return ZeroResult.ok(Collections.emptyList());
        List<ProfileContracts.ProfileRevision> out = new ArrayList<>();
        for (File f : files) {
            ZeroResult<ProfileContracts.ProfileRevision> res = mJsonStore.readVersioned(
                    f, ProfileContracts.CONTRACT_REVISION, ProfileContracts.SCHEMA_VERSION,
                    ProfileContracts.ProfileRevision.class, null);
            if (res.isSuccess()) out.add(res.requireValue());
        }
        out.sort((a, b) -> Long.compare(b.createdAtEpochMs, a.createdAtEpochMs));
        return ZeroResult.ok(out);
    }

    @NonNull
    private File recordFile(@NonNull String profileId) {
        return new File(recordsDir(), profileId + ".json");
    }

    private static void compareField(@NonNull List<ZeroProfileData.FieldDiff> out,
                                     @NonNull String name,
                                     @Nullable String a,
                                     @Nullable String b) {
        String na = a == null ? "" : a;
        String nb = b == null ? "" : b;
        if (!na.equals(nb)) {
            out.add(new ZeroProfileData.FieldDiff(name, a, b));
        }
    }

    private static void compareMaps(@NonNull List<ZeroProfileData.FieldDiff> out,
                                    @Nullable Map<String, String> a,
                                    @Nullable Map<String, String> b) {
        Set<String> keys = new LinkedHashSet<>();
        if (a != null) keys.addAll(a.keySet());
        if (b != null) keys.addAll(b.keySet());
        for (String k : keys) {
            String va = a != null ? a.get(k) : null;
            String vb = b != null ? b.get(k) : null;
            if (!Objects.equals(va, vb)) {
                out.add(new ZeroProfileData.FieldDiff(k, va, vb));
            }
        }
    }

    @NonNull
    private static Set<String> modKeys(@NonNull ZeroProfileData.ProfileRecord rec) {
        Set<String> keys = new LinkedHashSet<>();
        if (rec.modReferences != null) {
            for (ZeroProfileData.ModRef m : rec.modReferences) {
                if (m != null && m.modId != null) {
                    keys.add(m.modId.toLowerCase(Locale.ROOT)
                            + (m.version != null && !m.version.isEmpty() ? "@" + m.version : ""));
                }
            }
        }
        return keys;
    }

    @NonNull
    private static Set<String> toSetLower(@Nullable List<String> raw) {
        Set<String> out = new LinkedHashSet<>();
        if (raw != null) {
            for (String s : raw) {
                if (s != null && !s.trim().isEmpty()) out.add(s.trim());
            }
        }
        return out;
    }

    private static void diffLists(@NonNull Set<String> left,
                                  @NonNull Set<String> right,
                                  @NonNull List<String> onlyLeft,
                                  @NonNull List<String> onlyRight) {
        for (String s : left) {
            if (!right.contains(s)) onlyLeft.add(s);
        }
        for (String s : right) {
            if (!left.contains(s)) onlyRight.add(s);
        }
    }

    @NonNull
    private static String safeLower(@Nullable String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }
}
