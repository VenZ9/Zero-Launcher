package net.kdt.pojavlaunch.zero.profiles;

import android.content.Context;
import android.net.Uri;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.ArrayAdapter;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import net.kdt.pojavlaunch.PojavApplication;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.value.launcherprofiles.MinecraftProfile;
import net.kdt.pojavlaunch.zero.core.ZeroResult;
import net.kdt.pojavlaunch.zero.core.contracts.ProfileContracts;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.DateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Guided Zero Profiles dialog flow integrated into existing Profile Studio UI
 * patterns without altering the Home screen or redesigning the app.
 */
public final class ZeroProfileDialogHelper {

    public interface TransferHost {
        void onRequestExportZProfile(@NonNull String profileId, @NonNull ZProfileArchiveService.ExportMode mode);
        void onRequestImportZProfile();
    }

    private ZeroProfileDialogHelper() {}

    public static void showHub(@NonNull Context context,
                               @Nullable String currentInstanceKey,
                               @Nullable MinecraftProfile currentInstanceProfile,
                               @NonNull TransferHost transferHost) {
        ZeroProfileManager mgr = AndroidProfileBridge.getManager(context);
        List<ZeroProfileData.ProfileOverview> overviews = mgr.listOverviews().getValue();
        int count = overviews != null ? overviews.size() : 0;

        String[] items = {
                "Save Current Instance as Zero Profile",
                "Browse Saved Zero Profiles (" + count + ")",
                "Import .zprofile Archive",
                "Restore Last Instance Pre-Apply Backup",
                "Zero Sync (Local LAN Transfer)"
        };

        new AlertDialog.Builder(context)
                .setTitle("Zero Profiles")
                .setItems(items, (d, which) -> {
                    switch (which) {
                        case 0:
                            showCaptureDialog(context, mgr, currentInstanceKey, currentInstanceProfile);
                            break;
                        case 1:
                            showSavedList(context, mgr, currentInstanceKey, transferHost);
                            break;
                        case 2:
                            transferHost.onRequestImportZProfile();
                            break;
                        case 3:
                            restoreBackup(context, mgr, currentInstanceKey);
                            break;
                        case 4:
                            net.kdt.pojavlaunch.zero.sync.ZeroSyncDialogHelper.showSyncHub(context);
                            break;
                    }
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private static void showCaptureDialog(@NonNull Context ctx,
                                          @NonNull ZeroProfileManager mgr,
                                          @Nullable String instanceKey,
                                          @Nullable MinecraftProfile mp) {
        if (mp == null || instanceKey == null) {
            Toast.makeText(ctx, "No active instance selected", Toast.LENGTH_SHORT).show();
            return;
        }
        LinearLayout form = new LinearLayout(ctx);
        form.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * ctx.getResources().getDisplayMetrics().density);
        form.setPadding(pad, pad, pad, pad);

        EditText nameInput = new EditText(ctx);
        nameInput.setHint("Profile name");
        nameInput.setText(mp.name != null ? mp.name : "Zero Profile");
        form.addView(nameInput);

        EditText descInput = new EditText(ctx);
        descInput.setHint("Description (optional)");
        form.addView(descInput);

        Spinner typeSpinner = new Spinner(ctx);
        ProfileContracts.BundleType[] types = ProfileContracts.BundleType.values();
        String[] labels = {"Complete Profile", "Configuration Only", "Modpack Reference", "Custom"};
        typeSpinner.setAdapter(new ArrayAdapter<>(ctx, android.R.layout.simple_spinner_dropdown_item, labels));
        typeSpinner.setSelection(1);
        form.addView(typeSpinner);

        new AlertDialog.Builder(ctx)
                .setTitle("Create Zero Profile")
                .setView(form)
                .setPositiveButton("Create", (d, w) -> {
                    ZeroProfileData.ProfileRecord rec = AndroidProfileBridge.captureFromInstance(
                            instanceKey, mp, types[typeSpinner.getSelectedItemPosition()]);
                    String n = nameInput.getText().toString().trim();
                    if (!n.isEmpty()) rec.name = n;
                    String desc = descInput.getText().toString().trim();
                    if (!desc.isEmpty()) rec.description = desc;

                    ZeroResult<ZeroProfileData.ProfileRecord> res = mgr.createProfile(rec);
                    if (res.isSuccess()) {
                        Toast.makeText(ctx, "Saved Zero profile: " + res.requireValue().name, Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(ctx, res.getError().toString(), Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private static void showSavedList(@NonNull Context ctx,
                                      @NonNull ZeroProfileManager mgr,
                                      @Nullable String currentInstanceKey,
                                      @NonNull TransferHost host) {
        List<ZeroProfileData.ProfileOverview> list = mgr.listOverviews().getValue();
        if (list == null || list.isEmpty()) {
            Toast.makeText(ctx, "No saved Zero Profiles yet", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] labels = new String[list.size()];
        for (int i = 0; i < list.size(); i++) {
            ZeroProfileData.ProfileOverview ov = list.get(i);
            labels[i] = ov.name + "  [" + ov.mcVersionId
                    + (ov.modLoader != null ? " / " + ov.modLoader : "")
                    + " · " + ov.modCount + " mods]";
        }
        new AlertDialog.Builder(ctx)
                .setTitle("Saved Zero Profiles")
                .setItems(labels, (d, idx) -> showProfileDetail(ctx, mgr, list.get(idx), currentInstanceKey, host, list))
                .setNegativeButton("Close", null)
                .show();
    }

    private static void showProfileDetail(@NonNull Context ctx,
                                          @NonNull ZeroProfileManager mgr,
                                          @NonNull ZeroProfileData.ProfileOverview ov,
                                          @Nullable String currentInstanceKey,
                                          @NonNull TransferHost host,
                                          @NonNull List<ZeroProfileData.ProfileOverview> all) {
        String sizeMb = String.format(Locale.US, "%.1f MB", ov.storageEstimateBytes / (1024.0 * 1024.0));
        String modified = DateFormat.getDateTimeInstance().format(new Date(ov.updatedAtEpochMs));
        String summary = "Type: " + ov.bundleType
                + "\nVersion: " + ov.mcVersionId
                + "\nLoader: " + (ov.modLoader != null ? ov.modLoader : "vanilla")
                + "\nRuntime: " + (ov.runtimeName != null ? ov.runtimeName : "auto")
                + "\nRenderer: " + (ov.rendererId != null ? ov.rendererId : "auto")
                + "\nMods referenced: " + ov.modCount
                + "\nEstimated storage: " + sizeMb
                + "\nUpdated: " + modified
                + (ov.description != null ? "\n\n" + ov.description : "");

        String[] actions = {
                "Validate Compatibility",
                "Apply to Current Instance",
                "Link New Compatible Instance",
                "Revisions & History (Snapshot / Diff / Restore)",
                "Selective Merge Into Another Profile",
                "Export Lightweight .zprofile",
                "Export Full .zprofile",
                "Clone Profile",
                "Compare With Another Profile",
                "Zero Profiles Help",
                "Delete Profile"
        };

        new AlertDialog.Builder(ctx)
                .setTitle(ov.name)
                .setMessage(summary)
                .setItems(actions, (d, which) -> {
                    switch (which) {
                        case 0: {
                            ZeroProfileData.ProfileRecord r = mgr.getProfile(ov.profileId).getValue();
                            ZeroProfileValidator.ValidationReport report = ZeroProfileValidator.validate(
                                    r, AndroidProfileBridge.createProbe(ctx), null, true);
                            new AlertDialog.Builder(ctx)
                                    .setTitle("Validation Result")
                                    .setMessage(report.formatSummary())
                                    .setPositiveButton("OK", null)
                                    .show();
                            break;
                        }
                        case 1: {
                            if (currentInstanceKey == null) {
                                Toast.makeText(ctx, "Open Profile Studio from an instance to apply", Toast.LENGTH_SHORT).show();
                                return;
                            }
                            ZeroProfileLinkService link = new ZeroProfileLinkService(mgr);
                            ZeroResult<ZeroProfileLinkService.InstanceBackup> applyRes = link.applyProfileToInstance(
                                    ov.profileId, currentInstanceKey,
                                    AndroidProfileBridge.createInstanceStore(),
                                    AndroidProfileBridge.createProbe(ctx));
                            new AlertDialog.Builder(ctx)
                                    .setTitle(applyRes.isSuccess() ? "Profile Applied" : "Apply Blocked")
                                    .setMessage(applyRes.isSuccess()
                                            ? "Applied safely. A reversible backup of your previous instance config was saved."
                                            : applyRes.getError().toString())
                                    .setPositiveButton("OK", null)
                                    .show();
                            break;
                        }
                        case 2: {
                            ZeroProfileLinkService link = new ZeroProfileLinkService(mgr);
                            ZeroResult<ZeroProfileLinkService.InstanceDescriptor> res =
                                    link.createAndLinkCompatibleInstance(ov.profileId, AndroidProfileBridge.createInstanceStore());
                            Toast.makeText(ctx, res.isSuccess()
                                    ? "Created linked instance: " + res.requireValue().name
                                    : res.getError().toString(), Toast.LENGTH_LONG).show();
                            break;
                        }
                        case 3:
                            showRevisionsMenu(ctx, mgr, ov);
                            break;
                        case 4:
                            showSelectiveMergePicker(ctx, mgr, ov, all);
                            break;
                        case 5:
                            host.onRequestExportZProfile(ov.profileId, ZProfileArchiveService.ExportMode.LIGHTWEIGHT);
                            break;
                        case 6:
                            host.onRequestExportZProfile(ov.profileId, ZProfileArchiveService.ExportMode.FULL);
                            break;
                        case 7: {
                            ZeroResult<ZeroProfileData.ProfileRecord> cloneRes =
                                    mgr.duplicateOrClone(ov.profileId, ov.name + " (Clone)", true);
                            Toast.makeText(ctx, cloneRes.isSuccess()
                                    ? "Cloned profile" : cloneRes.getError().toString(), Toast.LENGTH_SHORT).show();
                            break;
                        }
                        case 8:
                            showComparePicker(ctx, mgr, ov, all);
                            break;
                        case 9:
                            showHelpDialog(ctx);
                            break;
                        case 10:
                            new AlertDialog.Builder(ctx)
                                    .setTitle("Delete Zero Profile?")
                                    .setMessage("Remove \"" + ov.name + "\" from Zero Profiles? Linked instances are not deleted.")
                                    .setPositiveButton("Delete", (dd, ww) -> {
                                        ZeroResult<Void> delRes = mgr.deleteProfile(ov.profileId);
                                        Toast.makeText(ctx, delRes.isSuccess()
                                                ? "Profile deleted" : delRes.getError().toString(), Toast.LENGTH_SHORT).show();
                                    })
                                    .setNegativeButton("Cancel", null)
                                    .show();
                            break;
                    }
                })
                .setNegativeButton("Back", null)
                .show();
    }

    private static void showRevisionsMenu(@NonNull Context ctx,
                                          @NonNull ZeroProfileManager mgr,
                                          @NonNull ZeroProfileData.ProfileOverview ov) {
        ZeroProfileRevisionService revSvc = new ZeroProfileRevisionService(mgr);
        List<ProfileContracts.ProfileRevision> history = revSvc.getHistory(ov.profileId).getValue();
        int count = history != null ? history.size() : 0;
        String[] options = new String[count + 1];
        options[0] = "+ Create New Revision Snapshot";
        for (int i = 0; i < count; i++) {
            ProfileContracts.ProfileRevision r = history.get(i);
            String ts = DateFormat.getDateTimeInstance().format(new Date(r.createdAtEpochMs));
            options[i + 1] = ts + " — " + r.summary;
        }
        new AlertDialog.Builder(ctx)
                .setTitle("Revisions: " + ov.name)
                .setItems(options, (d, idx) -> {
                    if (idx == 0) {
                        EditText note = new EditText(ctx);
                        note.setHint("Snapshot summary (e.g. Before renderer tune)");
                        new AlertDialog.Builder(ctx)
                                .setTitle("Capture Snapshot")
                                .setView(note)
                                .setPositiveButton("Save Snapshot", (dd, ww) -> {
                                    String summary = note.getText().toString().trim();
                                    if (summary.isEmpty()) summary = "Manual snapshot";
                                    String parent = count > 0 ? history.get(0).revisionId : null;
                                    ZeroResult<ProfileContracts.ProfileRevision> res =
                                            revSvc.createSnapshot(ov.profileId, summary, parent);
                                    Toast.makeText(ctx, res.isSuccess()
                                            ? "Captured snapshot " + res.requireValue().revisionId
                                            : res.getError().toString(), Toast.LENGTH_SHORT).show();
                                })
                                .setNegativeButton("Cancel", null)
                                .show();
                    } else if (history != null) {
                        ProfileContracts.ProfileRevision selected = history.get(idx - 1);
                        ZeroResult<ZeroProfileRevisionService.RestorePreview> prevRes =
                                revSvc.previewRestore(ov.profileId, selected.revisionId);
                        if (prevRes.isFailure()) {
                            Toast.makeText(ctx, prevRes.getError().toString(), Toast.LENGTH_LONG).show();
                            return;
                        }
                        String diffMsg = formatComparisonText(prevRes.requireValue().diffFromCurrent, "Current", "Revision");
                        new AlertDialog.Builder(ctx)
                                .setTitle("Preview Restore: " + selected.summary)
                                .setMessage("ID: " + selected.revisionId + "\nSchema v" + selected.schemaVersion + "\n\n" + diffMsg)
                                .setPositiveButton("Restore (With Auto-Backup)", (dd, ww) -> {
                                    ZeroResult<ZeroProfileRevisionService.RestoreOutcome> res =
                                            revSvc.restoreRevisionWithBackup(ov.profileId, selected.revisionId, null);
                                    Toast.makeText(ctx, res.isSuccess()
                                            ? "Restored safely. Backup ID: " + res.requireValue().safetyBackupRevision.revisionId
                                            : res.getError().toString(), Toast.LENGTH_LONG).show();
                                })
                                .setNegativeButton("Cancel", null)
                                .show();
                    }
                })
                .setNegativeButton("Back", null)
                .show();
    }

    private static void showSelectiveMergePicker(@NonNull Context ctx,
                                                 @NonNull ZeroProfileManager mgr,
                                                 @NonNull ZeroProfileData.ProfileOverview sourceOv,
                                                 @NonNull List<ZeroProfileData.ProfileOverview> all) {
        if (all.size() < 2) {
            Toast.makeText(ctx, "Create or import at least 2 profiles to merge", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] names = new String[all.size()];
        for (int i = 0; i < all.size(); i++) names[i] = all.get(i).name;
        new AlertDialog.Builder(ctx)
                .setTitle("Select Target Profile to Merge \"" + sourceOv.name + "\" Into")
                .setItems(names, (d, idx) -> {
                    ZeroProfileData.ProfileOverview targetOv = all.get(idx);
                    if (targetOv.profileId.equals(sourceOv.profileId)) return;
                    ZeroProfileData.ProfileRecord src = mgr.getProfile(sourceOv.profileId).getValue();
                    ZeroProfileData.ProfileRecord dst = mgr.getProfile(targetOv.profileId).getValue();
                    if (src == null || dst == null) return;
                    ZeroProfileMergeService.MergePreview preview = ZeroProfileMergeService.analyze(
                            src, dst, ZeroProfileMergeService.allConfigSections());
                    if (preview.requiresUserChoice()) {
                        java.util.Map<String, ZeroProfileMergeService.ConflictChoice> choices = new java.util.LinkedHashMap<>();
                        for (ZeroProfileMergeService.MergeConflict c : preview.conflicts) {
                            choices.put(c.key, ZeroProfileMergeService.ConflictChoice.KEEP_TARGET);
                        }
                        new AlertDialog.Builder(ctx)
                                .setTitle("Resolve Merge Conflicts (" + preview.conflicts.size() + ")")
                                .setMessage("Found " + preview.conflicts.size() + " conflicting keys between \""
                                        + sourceOv.name + "\" and \"" + targetOv.name
                                        + "\". Choose how to resolve conflicts:")
                                .setPositiveButton("Prefer Incoming (" + sourceOv.name + ")", (dd, ww) -> {
                                    for (ZeroProfileMergeService.MergeConflict c : preview.conflicts) {
                                        choices.put(c.key, ZeroProfileMergeService.ConflictChoice.TAKE_SOURCE);
                                    }
                                    commitSelectiveMerge(ctx, mgr, src, dst, choices);
                                })
                                .setNeutralButton("Keep Target (" + targetOv.name + ")", (dd, ww) ->
                                        commitSelectiveMerge(ctx, mgr, src, dst, choices))
                                .setNegativeButton("Cancel", null)
                                .show();
                    } else {
                        commitSelectiveMerge(ctx, mgr, src, dst, null);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private static void commitSelectiveMerge(@NonNull Context ctx,
                                             @NonNull ZeroProfileManager mgr,
                                             @NonNull ZeroProfileData.ProfileRecord src,
                                             @NonNull ZeroProfileData.ProfileRecord dst,
                                             @Nullable java.util.Map<String, ZeroProfileMergeService.ConflictChoice> choices) {
        ZeroResult<ZeroProfileData.ProfileRecord> res = ZeroProfileMergeService.applySelectiveMerge(
                src, dst, ZeroProfileMergeService.allConfigSections(), choices);
        if (res.isFailure()) {
            Toast.makeText(ctx, res.getError().toString(), Toast.LENGTH_LONG).show();
            return;
        }
        ZeroResult<ZeroProfileData.ProfileRecord> saved = mgr.updateProfile(res.requireValue());
        Toast.makeText(ctx, saved.isSuccess()
                ? "Merged into " + dst.name : saved.getError().toString(), Toast.LENGTH_SHORT).show();
    }

    private static void showHelpDialog(@NonNull Context ctx) {
        new AlertDialog.Builder(ctx)
                .setTitle("Zero Profiles Help")
                .setMessage("Zero Profiles store portable environment configs (version, loader, Java runtime, JVM args, renderer, options, mods & controls) separately from physical instances.\n\n"
                        + "• .zprofile Lightweight: exports config, controls & mod references (no heavy JARs).\n"
                        + "• .zprofile Full: includes user-selected mods/packs; authentication accounts & tokens are NEVER exported.\n"
                        + "• Revisions & Backups: capture snapshots before edits; applying to an instance always creates a reversible backup.\n"
                        + "• Selective Merge: merges compatible settings safely while asking on conflicting keys (binary worlds are never merged).")
                .setPositiveButton("Got it", null)
                .show();
    }

    @NonNull
    private static String formatComparisonText(@NonNull ZeroProfileData.ProfileComparison cmp,
                                               @NonNull String leftName,
                                               @NonNull String rightName) {
        StringBuilder sb = new StringBuilder();
        if (cmp.compatibilityNote != null) sb.append(cmp.compatibilityNote).append("\n\n");
        for (ZeroProfileData.FieldDiff diff : cmp.fieldDiffs) {
            sb.append(diff.field).append(": ").append(diff.leftValue)
                    .append("  ->  ").append(diff.rightValue).append('\n');
        }
        if (!cmp.onlyInLeftMods.isEmpty()) sb.append("\nOnly in ").append(leftName).append(": ").append(cmp.onlyInLeftMods);
        if (!cmp.onlyInRightMods.isEmpty()) sb.append("\nOnly in ").append(rightName).append(": ").append(cmp.onlyInRightMods);
        if (!cmp.onlyInLeftResourcePacks.isEmpty()) sb.append("\nPacks only in ").append(leftName).append(": ").append(cmp.onlyInLeftResourcePacks);
        if (!cmp.onlyInRightResourcePacks.isEmpty()) sb.append("\nPacks only in ").append(rightName).append(": ").append(cmp.onlyInRightResourcePacks);
        if (!cmp.onlyInLeftShaderPacks.isEmpty()) sb.append("\nShaders only in ").append(leftName).append(": ").append(cmp.onlyInLeftShaderPacks);
        if (!cmp.onlyInRightShaderPacks.isEmpty()) sb.append("\nShaders only in ").append(rightName).append(": ").append(cmp.onlyInRightShaderPacks);
        if (cmp.fieldDiffs.isEmpty() && cmp.onlyInLeftMods.isEmpty() && cmp.onlyInRightMods.isEmpty()) {
            sb.append("No differences detected.");
        }
        return sb.toString().trim();
    }

    private static void showComparePicker(@NonNull Context ctx,
                                          @NonNull ZeroProfileManager mgr,
                                          @NonNull ZeroProfileData.ProfileOverview left,
                                          @NonNull List<ZeroProfileData.ProfileOverview> all) {
        if (all.size() < 2) {
            Toast.makeText(ctx, "Create or import at least 2 profiles to compare", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] names = new String[all.size()];
        for (int i = 0; i < all.size(); i++) names[i] = all.get(i).name;
        new AlertDialog.Builder(ctx)
                .setTitle("Compare \"" + left.name + "\" With")
                .setItems(names, (d, idx) -> {
                    ZeroProfileData.ProfileComparison cmp =
                            mgr.compareProfiles(left.profileId, all.get(idx).profileId).getValue();
                    if (cmp == null) return;
                    StringBuilder sb = new StringBuilder();
                    for (ZeroProfileData.FieldDiff diff : cmp.fieldDiffs) {
                        sb.append(diff.field).append(": ").append(diff.leftValue)
                                .append("  vs  ").append(diff.rightValue).append('\n');
                    }
                    if (!cmp.onlyInLeftMods.isEmpty()) sb.append("\nOnly in ").append(left.name).append(": ").append(cmp.onlyInLeftMods);
                    if (!cmp.onlyInRightMods.isEmpty()) sb.append("\nOnly in other: ").append(cmp.onlyInRightMods);
                    if (sb.length() == 0) sb.append("Profiles are identical across tracked settings and mods.");
                    new AlertDialog.Builder(ctx)
                            .setTitle("Profile Comparison")
                            .setMessage(sb.toString())
                            .setPositiveButton("OK", null)
                            .show();
                })
                .show();
    }

    private static void restoreBackup(@NonNull Context ctx,
                                      @NonNull ZeroProfileManager mgr,
                                      @Nullable String instanceKey) {
        if (instanceKey == null) {
            Toast.makeText(ctx, "No active instance selected", Toast.LENGTH_SHORT).show();
            return;
        }
        ZeroProfileLinkService link = new ZeroProfileLinkService(mgr);
        ZeroResult<ZeroProfileLinkService.InstanceDescriptor> res =
                link.restoreLastBackup(instanceKey, AndroidProfileBridge.createInstanceStore());
        Toast.makeText(ctx, res.isSuccess()
                ? "Restored pre-apply backup for " + res.requireValue().name
                : res.getError().toString(), Toast.LENGTH_LONG).show();
    }

    public static void handleExportUri(@NonNull Context ctx,
                                       @NonNull String profileId,
                                       @NonNull ZProfileArchiveService.ExportMode mode,
                                       @Nullable Uri targetUri) {
        if (targetUri == null) return;
        PojavApplication.sExecutorService.execute(() -> {
            ZeroProfileManager mgr = AndroidProfileBridge.getManager(ctx);
            ZeroResult<ZeroProfileData.ProfileRecord> recRes = mgr.getProfile(profileId);
            if (recRes.isFailure()) {
                Tools.runOnUiThread(() -> Toast.makeText(ctx, recRes.getError().toString(), Toast.LENGTH_LONG).show());
                return;
            }
            ZeroProfileData.ProfileRecord rec = recRes.requireValue();
            File gameDir = new File(Tools.DIR_GAME_NEW);
            // Export the linked instance's own folder, not the shared game dir.
            if (rec.linkedInstanceKey != null) {
                try {
                    net.kdt.pojavlaunch.value.launcherprofiles.LauncherProfiles.load();
                    net.kdt.pojavlaunch.value.launcherprofiles.MinecraftLauncherProfiles profilesJson =
                            net.kdt.pojavlaunch.value.launcherprofiles.LauncherProfiles.mainProfileJson;
                    if (profilesJson != null && profilesJson.profiles != null) {
                        net.kdt.pojavlaunch.value.launcherprofiles.MinecraftProfile linked =
                                profilesJson.profiles.get(rec.linkedInstanceKey);
                        if (linked != null) {
                            File resolved = linked.resolveGameDir();
                            if (resolved != null) gameDir = resolved;
                        }
                    }
                } catch (Throwable ignored) {
                    // Fall back to the shared game dir.
                }
            }
            ZProfileArchiveService.ExportRequest req = new ZProfileArchiveService.ExportRequest(rec, mode, gameDir);
            req.selectedRelativeFiles.addAll(AndroidProfileBridge.collectExportRelativeFiles(gameDir, mode));

            File tmpArchive = new File(ctx.getCacheDir(), "export_" + System.currentTimeMillis() + ".zprofile");
            ZeroResult<ZProfileArchiveService.ArchiveManifest> exportRes = ZProfileArchiveService.exportArchive(req, tmpArchive);
            if (exportRes.isFailure()) {
                //noinspection ResultOfMethodCallIgnored
                tmpArchive.delete();
                Tools.runOnUiThread(() -> Toast.makeText(ctx, exportRes.getError().toString(), Toast.LENGTH_LONG).show());
                return;
            }
            try (InputStream in = new FileInputStream(tmpArchive);
                 OutputStream out = ctx.getContentResolver().openOutputStream(targetUri)) {
                if (out == null) throw new java.io.IOException("Cannot open destination URI");
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                Tools.runOnUiThread(() -> Toast.makeText(ctx, "Exported .zprofile archive", Toast.LENGTH_SHORT).show());
            } catch (Throwable t) {
                Tools.runOnUiThread(() -> Toast.makeText(ctx, "Export write failed: " + t.getMessage(), Toast.LENGTH_LONG).show());
            } finally {
                //noinspection ResultOfMethodCallIgnored
                tmpArchive.delete();
            }
        });
    }

    /** Compatibility entry point used by Settings Studio SAF callbacks. */
    public static void performExportToUri(@NonNull Context ctx,
                                          @NonNull String profileId,
                                          @NonNull ZProfileArchiveService.ExportMode mode,
                                          @Nullable Uri targetUri) {
        handleExportUri(ctx, profileId, mode, targetUri);
    }

    public static void handleImportUri(@NonNull Context ctx, @Nullable Uri sourceUri) {
        if (sourceUri == null) return;
        PojavApplication.sExecutorService.execute(() -> {
            ZeroProfileManager mgr = AndroidProfileBridge.getManager(ctx);
            File staging = new File(mgr.getRoots().profilesDir(), "imports/imp_" + System.currentTimeMillis());
            try (InputStream in = ctx.getContentResolver().openInputStream(sourceUri)) {
                if (in == null) throw new java.io.IOException("Cannot open .zprofile URI");
                ZeroResult<ZProfileArchiveService.ImportResult> res =
                        ZProfileArchiveService.importArchiveStream(in, staging, ZeroProfileManager.createDefaultMigrator());
                if (res.isFailure()) {
                    Tools.runOnUiThread(() -> new AlertDialog.Builder(ctx)
                            .setTitle("Import Rejected")
                            .setMessage(res.getError().toString())
                            .setPositiveButton("OK", null)
                            .show());
                    return;
                }
                ZeroProfileData.ProfileRecord imported = res.requireValue().profile.deepCopy();
                // Always generate a fresh unique ID on UI import to avoid silently replacing existing profiles.
                imported.profileId = null;
                ZeroResult<ZeroProfileData.ProfileRecord> saved = mgr.createProfile(imported);
                Tools.runOnUiThread(() -> {
                    if (saved.isSuccess()) {
                        Toast.makeText(ctx, "Imported Zero Profile: " + saved.requireValue().name, Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(ctx, saved.getError().toString(), Toast.LENGTH_LONG).show();
                    }
                });
            } catch (Throwable t) {
                Tools.runOnUiThread(() -> Toast.makeText(ctx, "Import failed: " + t.getMessage(), Toast.LENGTH_LONG).show());
            } finally {
                // The payload is not attached to any instance; leaving it in
                // imports/imp_* leaked a full copy of every imported archive.
                net.kdt.pojavlaunch.utils.StorageStats.deleteRecursive(staging);
            }
        });
    }

    /** Compatibility entry point used by Settings Studio SAF callbacks. */
    public static void performImportFromUri(@NonNull Context ctx, @Nullable Uri sourceUri) {
        handleImportUri(ctx, sourceUri);
    }
}
