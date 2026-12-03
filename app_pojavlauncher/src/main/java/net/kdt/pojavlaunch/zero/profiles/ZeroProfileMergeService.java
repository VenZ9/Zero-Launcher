package net.kdt.pojavlaunch.zero.profiles;

import androidx.annotation.Keep;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.zero.core.ZeroArchiveSafety;
import net.kdt.pojavlaunch.zero.core.ZeroError;
import net.kdt.pojavlaunch.zero.core.ZeroOperationLog;
import net.kdt.pojavlaunch.zero.core.ZeroResult;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Selective configuration merge service between a source and target Zero Profile.
 * Auto-merges non-conflicting entries inside selected sections, surfaces explicit
 * conflicts requiring user decisions, and rejects merging binary/world assets.
 */
public final class ZeroProfileMergeService {

    private static final String COMP = "zero.profiles.merge";

    @Keep
    public enum MergeSection {
        RUNTIME_AND_RENDERER,
        JVM_AND_MEMORY,
        GRAPHICS_OPTIONS,
        KEYBINDINGS,
        CONTROLS_FILE,
        LAUNCHER_SETTINGS,
        MOD_REFERENCES,
        RESOURCE_AND_SHADERS
    }

    @Keep
    public enum ConflictChoice {
        KEEP_TARGET,
        TAKE_SOURCE
    }

    @Keep
    public static final class MergeConflict {
        @NonNull public final String key;
        @NonNull public final MergeSection section;
        @Nullable public final String targetValue;
        @Nullable public final String sourceValue;

        public MergeConflict(@NonNull String key,
                             @NonNull MergeSection section,
                             @Nullable String targetValue,
                             @Nullable String sourceValue) {
            this.key = key;
            this.section = section;
            this.targetValue = targetValue;
            this.sourceValue = sourceValue;
        }
    }

    public static final class MergePreview {
        @NonNull public final List<String> autoAppliedChanges = new ArrayList<>();
        @NonNull public final List<MergeConflict> conflicts = new ArrayList<>();

        public boolean requiresUserChoice() {
            return !conflicts.isEmpty();
        }
    }

    private ZeroProfileMergeService() {}

    /**
     * Guard explicitly forbidding text-style merging of binary worlds or arbitrary binary files.
     */
    @NonNull
    public static ZeroResult<Void> ensureTextMergeablePath(@Nullable String relativePath) {
        if (relativePath == null || relativePath.trim().isEmpty()) {
            return ZeroResult.fail(ZeroError.Code.INVALID_ARGUMENT, COMP, "Empty path");
        }
        String lower = relativePath.replace('\\', '/').toLowerCase(Locale.ROOT);
        if (!ZeroArchiveSafety.isSafeRelativePath(relativePath)) {
            return ZeroResult.fail(ZeroError.Code.PATH_TRAVERSAL, COMP, "Unsafe path rejected", relativePath);
        }
        if (lower.startsWith("saves/") || lower.endsWith(".dat") || lower.endsWith(".mca")
                || lower.endsWith(".jar") || lower.endsWith(".zip") || lower.endsWith(".png")) {
            return ZeroResult.fail(ZeroError.Code.UNSUPPORTED_OPERATION, COMP,
                    "Binary world and asset files cannot be merged; choose replace/keep instead", relativePath);
        }
        return ZeroResult.ok(null);
    }

    @NonNull
    public static MergePreview analyze(@NonNull ZeroProfileData.ProfileRecord source,
                                       @NonNull ZeroProfileData.ProfileRecord target,
                                       @NonNull Set<MergeSection> sections) {
        MergePreview preview = new MergePreview();
        if (sections.contains(MergeSection.RUNTIME_AND_RENDERER)) {
            inspectField(preview, "runtimeName", MergeSection.RUNTIME_AND_RENDERER, target.runtimeName, source.runtimeName);
            inspectField(preview, "rendererId", MergeSection.RUNTIME_AND_RENDERER, target.rendererId, source.rendererId);
        }
        if (sections.contains(MergeSection.JVM_AND_MEMORY)) {
            inspectField(preview, "jvmArgs", MergeSection.JVM_AND_MEMORY, target.jvmArgs, source.jvmArgs);
            String tMem = target.memoryMb > 0 ? String.valueOf(target.memoryMb) : null;
            String sMem = source.memoryMb > 0 ? String.valueOf(source.memoryMb) : null;
            inspectField(preview, "memoryMb", MergeSection.JVM_AND_MEMORY, tMem, sMem);
        }
        if (sections.contains(MergeSection.CONTROLS_FILE)) {
            inspectField(preview, "controlFileName", MergeSection.CONTROLS_FILE, target.controlFileName, source.controlFileName);
        }
        if (sections.contains(MergeSection.GRAPHICS_OPTIONS)) {
            inspectMap(preview, "graphics.", MergeSection.GRAPHICS_OPTIONS, target.graphicsSettings, source.graphicsSettings);
        }
        if (sections.contains(MergeSection.KEYBINDINGS)) {
            inspectMap(preview, "keybind.", MergeSection.KEYBINDINGS, target.keyBindings, source.keyBindings);
        }
        if (sections.contains(MergeSection.LAUNCHER_SETTINGS)) {
            inspectMap(preview, "launcher.", MergeSection.LAUNCHER_SETTINGS, target.launcherSettings, source.launcherSettings);
        }
        if (sections.contains(MergeSection.MOD_REFERENCES) && source.modReferences != null) {
            Set<String> existingIds = new LinkedHashSet<>();
            if (target.modReferences != null) {
                for (ZeroProfileData.ModRef m : target.modReferences) {
                    if (m != null && m.modId != null) existingIds.add(m.modId.toLowerCase(Locale.ROOT));
                }
            }
            for (ZeroProfileData.ModRef m : source.modReferences) {
                if (m != null && m.modId != null && !existingIds.contains(m.modId.toLowerCase(Locale.ROOT))) {
                    preview.autoAppliedChanges.add("Add mod reference: " + m.modId);
                }
            }
        }
        if (sections.contains(MergeSection.RESOURCE_AND_SHADERS)) {
            collectAdditiveList(preview, "resourcePack", target.resourcePackRefs, source.resourcePackRefs);
            collectAdditiveList(preview, "shaderPack", target.shaderPackRefs, source.shaderPackRefs);
        }
        return preview;
    }

    @NonNull
    public static ZeroResult<ZeroProfileData.ProfileRecord> applySelectiveMerge(
            @NonNull ZeroProfileData.ProfileRecord source,
            @NonNull ZeroProfileData.ProfileRecord target,
            @NonNull Set<MergeSection> sections,
            @Nullable Map<String, ConflictChoice> resolutions) {

        MergePreview preview = analyze(source, target, sections);
        Map<String, ConflictChoice> resolvedMap = resolutions == null ? Collections.emptyMap() : resolutions;

        for (MergeConflict conflict : preview.conflicts) {
            if (!resolvedMap.containsKey(conflict.key)) {
                return ZeroResult.fail(ZeroError.Code.CONFLICT, COMP,
                        "Unresolved merge conflict for key: " + conflict.key);
            }
        }

        ZeroProfileData.ProfileRecord merged = target.deepCopy();

        if (sections.contains(MergeSection.RUNTIME_AND_RENDERER)) {
            merged.runtimeName = chooseField("runtimeName", target.runtimeName, source.runtimeName, resolvedMap);
            merged.rendererId = chooseField("rendererId", target.rendererId, source.rendererId, resolvedMap);
        }
        if (sections.contains(MergeSection.JVM_AND_MEMORY)) {
            merged.jvmArgs = chooseField("jvmArgs", target.jvmArgs, source.jvmArgs, resolvedMap);
            String tMem = target.memoryMb > 0 ? String.valueOf(target.memoryMb) : null;
            String sMem = source.memoryMb > 0 ? String.valueOf(source.memoryMb) : null;
            String chosenMem = chooseField("memoryMb", tMem, sMem, resolvedMap);
            if (chosenMem != null && !chosenMem.isEmpty()) {
                merged.memoryMb = Integer.parseInt(chosenMem);
            }
        }
        if (sections.contains(MergeSection.CONTROLS_FILE)) {
            merged.controlFileName = chooseField("controlFileName", target.controlFileName, source.controlFileName, resolvedMap);
        }
        if (sections.contains(MergeSection.GRAPHICS_OPTIONS)) {
            mergeMap("graphics.", merged.graphicsSettings, source.graphicsSettings, resolvedMap);
        }
        if (sections.contains(MergeSection.KEYBINDINGS)) {
            mergeMap("keybind.", merged.keyBindings, source.keyBindings, resolvedMap);
        }
        if (sections.contains(MergeSection.LAUNCHER_SETTINGS)) {
            mergeMap("launcher.", merged.launcherSettings, source.launcherSettings, resolvedMap);
        }
        if (sections.contains(MergeSection.MOD_REFERENCES) && source.modReferences != null) {
            Set<String> seen = new LinkedHashSet<>();
            for (ZeroProfileData.ModRef m : merged.modReferences) {
                if (m != null && m.modId != null) seen.add(m.modId.toLowerCase(Locale.ROOT));
            }
            for (ZeroProfileData.ModRef m : source.modReferences) {
                if (m != null && m.modId != null && !seen.contains(m.modId.toLowerCase(Locale.ROOT))) {
                    merged.modReferences.add(new ZeroProfileData.ModRef(m.modId, m.version, m.fileName, m.required));
                }
            }
        }
        if (sections.contains(MergeSection.RESOURCE_AND_SHADERS)) {
            addMissing(merged.resourcePackRefs, source.resourcePackRefs);
            addMissing(merged.shaderPackRefs, source.shaderPackRefs);
        }

        merged.updatedAtEpochMs = System.currentTimeMillis();
        ZeroOperationLog.global().info(COMP, "merge",
                "Selectively merged " + source.profileId + " -> " + target.profileId);
        return ZeroResult.ok(merged);
    }

    @NonNull
    public static Set<MergeSection> allConfigSections() {
        return EnumSet.allOf(MergeSection.class);
    }

    private static void inspectField(@NonNull MergePreview preview,
                                     @NonNull String key,
                                     @NonNull MergeSection section,
                                     @Nullable String targetVal,
                                     @Nullable String sourceVal) {
        if (isBlank(sourceVal) || sourceVal.equals(targetVal)) return;
        if (isBlank(targetVal)) {
            preview.autoAppliedChanges.add(key + " = " + sourceVal);
        } else {
            preview.conflicts.add(new MergeConflict(key, section, targetVal, sourceVal));
        }
    }

    private static void inspectMap(@NonNull MergePreview preview,
                                   @NonNull String prefix,
                                   @NonNull MergeSection section,
                                   @Nullable Map<String, String> targetMap,
                                   @Nullable Map<String, String> sourceMap) {
        if (sourceMap == null) return;
        for (Map.Entry<String, String> entry : sourceMap.entrySet()) {
            String k = entry.getKey();
            String sVal = entry.getValue();
            String tVal = targetMap != null ? targetMap.get(k) : null;
            if (isBlank(sVal) || sVal.equals(tVal)) continue;
            if (isBlank(tVal)) {
                preview.autoAppliedChanges.add(prefix + k + " = " + sVal);
            } else {
                preview.conflicts.add(new MergeConflict(prefix + k, section, tVal, sVal));
            }
        }
    }

    private static void collectAdditiveList(@NonNull MergePreview preview,
                                            @NonNull String label,
                                            @Nullable List<String> targetList,
                                            @Nullable List<String> sourceList) {
        if (sourceList == null) return;
        Set<String> existing = targetList == null ? Collections.emptySet() : new LinkedHashSet<>(targetList);
        for (String item : sourceList) {
            if (item != null && !existing.contains(item)) {
                preview.autoAppliedChanges.add("Add " + label + ": " + item);
            }
        }
    }

    @Nullable
    private static String chooseField(@NonNull String key,
                                      @Nullable String targetVal,
                                      @Nullable String sourceVal,
                                      @NonNull Map<String, ConflictChoice> resolved) {
        if (isBlank(sourceVal) || sourceVal.equals(targetVal)) return targetVal;
        if (isBlank(targetVal)) return sourceVal;
        return resolved.get(key) == ConflictChoice.TAKE_SOURCE ? sourceVal : targetVal;
    }

    private static void mergeMap(@NonNull String prefix,
                                 @NonNull Map<String, String> targetMap,
                                 @Nullable Map<String, String> sourceMap,
                                 @NonNull Map<String, ConflictChoice> resolved) {
        if (sourceMap == null) return;
        for (Map.Entry<String, String> e : sourceMap.entrySet()) {
            String chosen = chooseField(prefix + e.getKey(), targetMap.get(e.getKey()), e.getValue(), resolved);
            if (chosen != null) targetMap.put(e.getKey(), chosen);
        }
    }

    private static void addMissing(@NonNull List<String> target, @Nullable List<String> source) {
        if (source == null) return;
        Set<String> set = new LinkedHashSet<>(target);
        for (String s : source) {
            if (s != null && !set.contains(s)) {
                target.add(s);
                set.add(s);
            }
        }
    }

    private static boolean isBlank(@Nullable String s) {
        return s == null || s.trim().isEmpty();
    }
}
