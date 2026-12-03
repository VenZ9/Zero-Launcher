package net.kdt.pojavlaunch.zero.sync;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;

import net.kdt.pojavlaunch.PojavApplication;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.zero.core.ZeroResult;
import net.kdt.pojavlaunch.zero.core.contracts.SyncContracts;
import net.kdt.pojavlaunch.zero.profiles.AndroidProfileBridge;

import java.text.DateFormat;
import java.util.Date;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Guided Zero Sync dialog wizard using existing AlertDialog patterns:
 * Share Local Session (QR/Code URI), Pair Device, Pull Selected Categories,
 * Cancel/Progress, Missing Dependency Preview, Revoke Pairing, and Sync History.
 */
public final class ZeroSyncDialogHelper {

    private static ZeroLocalSyncServer sActiveServer;

    private ZeroSyncDialogHelper() {}

    public static void showSyncHub(@NonNull Context ctx) {
        ZeroSyncPairingService pairing = ZeroSyncAndroidBridge.getPairing(ctx);
        ZeroSyncMigrationEngine engine = ZeroSyncAndroidBridge.getEngine(ctx);

        List<SyncContracts.SyncDevice> paired = pairing.listDevices(true);
        String[] actions = {
                "Share This Device on Local Wi-Fi / Hotspot",
                "Pair With Another Device (Paste Pairing Code/URI)",
                "Pull Data From Paired Device (" + paired.size() + " paired)",
                "Manage Paired Devices (Rename / Disconnect / Revoke)",
                "View Sync History & Rollback",
                "Zero Sync Help"
        };

        new AlertDialog.Builder(ctx)
                .setTitle("Zero Sync (Local First)")
                .setItems(actions, (d, which) -> {
                    switch (which) {
                        case 0:
                            startLocalShareSession(ctx, pairing);
                            break;
                        case 1:
                            showPairInputDialog(ctx, pairing);
                            break;
                        case 2:
                            showPullWizard(ctx, pairing, engine, paired);
                            break;
                        case 3:
                            showDeviceManagement(ctx, pairing, paired);
                            break;
                        case 4:
                            showHistory(ctx, engine);
                            break;
                        case 5:
                            showSyncHelp(ctx);
                            break;
                    }
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private static void startLocalShareSession(@NonNull Context ctx,
                                               @NonNull ZeroSyncPairingService pairing) {
        if (sActiveServer != null) {
            sActiveServer.close();
            sActiveServer = null;
        }
        ZeroLocalSyncServer server = new ZeroLocalSyncServer(
                pairing, ZeroSyncAndroidBridge.buildSourceRoots(ctx));
        ZeroResult<Integer> started = server.start(null, 0);
        if (started.isFailure()) {
            Toast.makeText(ctx, started.getError().toString(), Toast.LENGTH_LONG).show();
            return;
        }
        sActiveServer = server;
        int port = started.requireValue();
        String host = ZeroSyncAndroidBridge.findBestLocalLanAddress();
        ZeroSyncPairingService.PairingOffer offer = pairing.createShortLivedOffer(
                host, port, ZeroSyncPairingService.DEFAULT_PAIRING_TTL_MS);
        server.setActivePairingOffer(offer);
        String uri = ZeroSyncPairingService.encodeOfferUri(offer);

        new AlertDialog.Builder(ctx)
                .setTitle("Local Share Session Active")
                .setMessage("Ensure both devices are on the same Wi-Fi or mobile hotspot.\n\n"
                        + "Endpoint: " + host + ":" + port + "\n"
                        + "Verification PIN: " + offer.pairingCode + "\n"
                        + "Expires in 5 minutes.\n\n"
                        + "Pairing URI:\n" + uri)
                .setPositiveButton("Copy Pairing URI", (d, w) -> {
                    ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("zero_sync_pair", uri));
                        Toast.makeText(ctx, "Pairing URI copied", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Stop Sharing", (d, w) -> {
                    if (sActiveServer != null) {
                        sActiveServer.close();
                        sActiveServer = null;
                    }
                })
                .setOnDismissListener(d -> {
                    // Keep active only if user clicked Copy; explicit Stop closes immediately.
                })
                .show();
    }

    private static void showPairInputDialog(@NonNull Context ctx, @NonNull ZeroSyncPairingService pairing) {
        LinearLayout form = new LinearLayout(ctx);
        form.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * ctx.getResources().getDisplayMetrics().density);
        form.setPadding(pad, pad, pad, pad);

        EditText uriInput = new EditText(ctx);
        uriInput.setHint("Paste zerosync://pair?... URI");
        form.addView(uriInput);

        EditText pinInput = new EditText(ctx);
        pinInput.setHint("6-digit verification PIN");
        form.addView(pinInput);

        new AlertDialog.Builder(ctx)
                .setTitle("Pair Device")
                .setView(form)
                .setPositiveButton("Pair", (d, w) -> {
                    ZeroResult<ZeroSyncPairingService.PairingOffer> parsed =
                            ZeroSyncPairingService.parseOfferUri(uriInput.getText().toString().trim());
                    if (parsed.isFailure()) {
                        Toast.makeText(ctx, parsed.getError().toString(), Toast.LENGTH_LONG).show();
                        return;
                    }
                    String pin = pinInput.getText().toString().trim();
                    PojavApplication.sExecutorService.execute(() -> {
                        ZeroLocalSyncClient client = new ZeroLocalSyncClient(pairing);
                        ZeroResult<SyncContracts.SyncDevice> pairRes =
                                client.pairWithOffer(parsed.requireValue(), pin);
                        Tools.runOnUiThread(() -> Toast.makeText(ctx,
                                pairRes.isSuccess()
                                        ? "Paired with " + pairRes.requireValue().displayName
                                        : pairRes.getError().toString(),
                                Toast.LENGTH_LONG).show());
                    });
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private static void showPullWizard(@NonNull Context ctx,
                                       @NonNull ZeroSyncPairingService pairing,
                                       @NonNull ZeroSyncMigrationEngine engine,
                                       @NonNull List<SyncContracts.SyncDevice> paired) {
        if (paired.isEmpty()) {
            Toast.makeText(ctx, "No trusted paired devices. Pair a device first.", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] devNames = new String[paired.size()];
        for (int i = 0; i < paired.size(); i++) {
            devNames[i] = paired.get(i).displayName + " (" + paired.get(i).lastKnownLocalEndpoint + ")";
        }
        new AlertDialog.Builder(ctx)
                .setTitle("Choose Source Device")
                .setItems(devNames, (d, idx) -> showCategoryChooserAndPull(ctx, pairing, engine, paired.get(idx)))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private static void showCategoryChooserAndPull(@NonNull Context ctx,
                                                   @NonNull ZeroSyncPairingService pairing,
                                                   @NonNull ZeroSyncMigrationEngine engine,
                                                   @NonNull SyncContracts.SyncDevice remote) {
        SyncContracts.SyncCategory[] allCats = SyncContracts.SyncCategory.values();
        String[] labels = {
                "Zero Profiles & Revisions",
                "Touch Controls & Key Bindings",
                "Custom Cursors & Themes",
                "Launcher Settings (Non-secret)",
                "Extension Metadata & Mod Refs",
                "Worlds & Selected Saves (Explicit Opt-in)"
        };
        boolean[] checked = {true, true, true, true, false, false};

        new AlertDialog.Builder(ctx)
                .setTitle("Select Categories to Sync")
                .setMultiChoiceItems(labels, checked, (d, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton("Start Transfer", (d, w) -> {
                    Set<SyncContracts.SyncCategory> selected = EnumSet.noneOf(SyncContracts.SyncCategory.class);
                    for (int i = 0; i < allCats.length; i++) {
                        if (checked[i]) selected.add(allCats[i]);
                    }
                    if (selected.isEmpty()) {
                        Toast.makeText(ctx, "Select at least one category", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    runCancellablePull(ctx, pairing, engine, remote, selected);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private static void runCancellablePull(@NonNull Context ctx,
                                           @NonNull ZeroSyncPairingService pairing,
                                           @NonNull ZeroSyncMigrationEngine engine,
                                           @NonNull SyncContracts.SyncDevice remote,
                                           @NonNull Set<SyncContracts.SyncCategory> selected) {
        AlertDialog planProgress = new AlertDialog.Builder(ctx)
                .setTitle("Computing Sync Plan")
                .setMessage("Comparing manifests with " + remote.displayName + "...")
                .setCancelable(false)
                .show();

        PojavApplication.sExecutorService.execute(() -> {
            ZeroLocalSyncClient client = new ZeroLocalSyncClient(pairing);
            ZeroResult<ZeroSyncMigrationEngine.DeltaPullPlan> planRes = engine.prepareDeltaPullPlan(
                    remote, client, ZeroSyncAndroidBridge.buildSourceRoots(ctx), selected);
            Tools.runOnUiThread(() -> {
                if (planProgress.isShowing()) planProgress.dismiss();
                if (planRes.isFailure()) {
                    new AlertDialog.Builder(ctx)
                            .setTitle("Sync Plan Failed")
                            .setMessage(planRes.getError().toString())
                            .setPositiveButton("OK", null)
                            .show();
                    return;
                }
                ZeroSyncMigrationEngine.DeltaPullPlan plan = planRes.requireValue();
                new AlertDialog.Builder(ctx)
                        .setTitle("Pre-Sync Summary")
                        .setMessage(plan.summary.formatSummary())
                        .setPositiveButton(plan.summary.entriesToDownload.isEmpty() ? "Done" : "Download Changes", (d, w) -> {
                            if (plan.summary.entriesToDownload.isEmpty()) {
                                Toast.makeText(ctx, "Everything is already in sync.", Toast.LENGTH_SHORT).show();
                                return;
                            }
                            executePlanDownload(ctx, client, engine, plan);
                        })
                        .setNegativeButton("Cancel", null)
                        .show();
            });
        });
    }

    private static void executePlanDownload(@NonNull Context ctx,
                                            @NonNull ZeroLocalSyncClient client,
                                            @NonNull ZeroSyncMigrationEngine engine,
                                            @NonNull ZeroSyncMigrationEngine.DeltaPullPlan plan) {
        AtomicBoolean cancelled = new AtomicBoolean(false);
        AlertDialog progressDialog = new AlertDialog.Builder(ctx)
                .setTitle("Syncing From " + plan.remoteDevice.displayName)
                .setMessage("Downloading verified delta...")
                .setNegativeButton("Cancel Transfer", (d, w) -> cancelled.set(true))
                .setCancelable(false)
                .show();

        PojavApplication.sExecutorService.execute(() -> {
            ZeroResult<ZeroSyncMigrationEngine.StagedTransfer> res = engine.executeDeltaPull(
                    plan, client, cancelled,
                    (done, total, bytes, totalBytes, current) -> Tools.runOnUiThread(() -> {
                        if (progressDialog.isShowing()) {
                            progressDialog.setMessage("Downloading " + current);
                        }
                    }));
            Tools.runOnUiThread(() -> {
                if (progressDialog.isShowing()) progressDialog.dismiss();
                if (res.isFailure()) {
                    new AlertDialog.Builder(ctx)
                            .setTitle("Transfer Incomplete")
                            .setMessage(res.getError().toString())
                            .setPositiveButton("OK", null)
                            .show();
                    return;
                }
                ZeroSyncMigrationEngine.StagedTransfer staged = res.requireValue();
                if (!plan.summary.conflicts.isEmpty()) {
                    resolveConflictsStepByStep(ctx, engine, plan, staged, 0, new java.util.LinkedHashMap<>());
                } else {
                    ZeroResult<SyncContracts.SyncHistoryRecord> committed = engine.commitDeltaWithResolutions(
                            plan, staged, ZeroSyncAndroidBridge.buildDestinationRoots(ctx), null);
                    Toast.makeText(ctx, committed.isSuccess()
                            ? committed.requireValue().summary
                            : committed.getError().toString(), Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private static void resolveConflictsStepByStep(
            @NonNull Context ctx,
            @NonNull ZeroSyncMigrationEngine engine,
            @NonNull ZeroSyncMigrationEngine.DeltaPullPlan plan,
            @NonNull ZeroSyncMigrationEngine.StagedTransfer staged,
            int index,
            @NonNull java.util.Map<String, SyncContracts.ConflictResolution> choices) {
        if (index >= plan.summary.conflicts.size()) {
            ZeroResult<SyncContracts.SyncHistoryRecord> committed = engine.commitDeltaWithResolutions(
                    plan, staged, ZeroSyncAndroidBridge.buildDestinationRoots(ctx), choices);
            Toast.makeText(ctx, committed.isSuccess()
                    ? committed.requireValue().summary
                    : committed.getError().toString(), Toast.LENGTH_LONG).show();
            return;
        }
        SyncContracts.SyncConflict c = plan.summary.conflicts.get(index);
        boolean mergeOk = !c.binary && ZeroSyncConflictResolver.isMergeableTextFormat(c.relativePath);
        java.util.List<String> opts = new java.util.ArrayList<>();
        opts.add("Keep This Device's Copy");
        opts.add("Use Incoming Copy (Backup Local First)");
        if (mergeOk) opts.add("Safe-Merge Text/JSON Settings");
        opts.add("Compare Local vs Incoming");

        new AlertDialog.Builder(ctx)
                .setTitle("Conflict " + (index + 1) + "/" + plan.summary.conflicts.size() + ": " + c.relativePath)
                .setItems(opts.toArray(new String[0]), (d, which) -> {
                    String sel = opts.get(which);
                    if (sel.startsWith("Compare")) {
                        java.util.Map<SyncContracts.SyncCategory, java.io.File> dests =
                                ZeroSyncAndroidBridge.buildDestinationRoots(ctx);
                        java.io.File root = dests.get(c.category);
                        java.io.File loc = root != null
                                ? new java.io.File(root, ZeroSyncMigrationEngine.stripCategoryPrefix(c.relativePath, c.category))
                                : null;
                        java.io.File inc = new java.io.File(staged.stagingDir, c.relativePath);
                        ZeroSyncConflictResolver.ComparePreview cmp =
                                ZeroSyncConflictResolver.buildComparePreview(c, loc, inc).requireValue();
                        new AlertDialog.Builder(ctx)
                                .setTitle("Compare: " + c.relativePath)
                                .setMessage("LOCAL:\n" + cmp.localSnippet + "\n\nINCOMING:\n" + cmp.incomingSnippet)
                                .setPositiveButton("Back to Choice", (dd, w) ->
                                        resolveConflictsStepByStep(ctx, engine, plan, staged, index, choices))
                                .show();
                        return;
                    }
                    SyncContracts.ConflictResolution res = sel.startsWith("Keep")
                            ? SyncContracts.ConflictResolution.KEEP_LOCAL
                            : sel.startsWith("Safe-Merge")
                            ? SyncContracts.ConflictResolution.SAFE_MERGE
                            : SyncContracts.ConflictResolution.TAKE_INCOMING;
                    choices.put(c.relativePath, res);
                    resolveConflictsStepByStep(ctx, engine, plan, staged, index + 1, choices);
                })
                .setNegativeButton("Abort Sync", null)
                .show();
    }

    private static void showDeviceManagement(@NonNull Context ctx,
                                             @NonNull ZeroSyncPairingService pairing,
                                             @NonNull List<SyncContracts.SyncDevice> devices) {
        if (devices.isEmpty()) {
            Toast.makeText(ctx, "No paired devices", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] names = new String[devices.size()];
        for (int i = 0; i < devices.size(); i++) {
            SyncContracts.SyncDevice d = devices.get(i);
            names[i] = d.displayName + " (" + d.deviceId + ")";
        }
        new AlertDialog.Builder(ctx)
                .setTitle("Manage Paired Devices")
                .setItems(names, (dialog, idx) -> {
                    SyncContracts.SyncDevice dev = devices.get(idx);
                    String[] ops = {"Rename Device", "Disconnect Endpoint", "Revoke Pairing Trust", "Delete Record"};
                    new AlertDialog.Builder(ctx)
                            .setTitle(dev.displayName)
                            .setItems(ops, (dd, opIdx) -> {
                                if (opIdx == 0) {
                                    EditText input = new EditText(ctx);
                                    input.setText(dev.displayName);
                                    new AlertDialog.Builder(ctx)
                                            .setTitle("Rename Device")
                                            .setView(input)
                                            .setPositiveButton("Save", (ddd, w) -> {
                                                pairing.renameDevice(dev.deviceId, input.getText().toString());
                                                Toast.makeText(ctx, "Device renamed", Toast.LENGTH_SHORT).show();
                                            })
                                            .setNegativeButton("Cancel", null)
                                            .show();
                                } else if (opIdx == 1) {
                                    pairing.disconnectDevice(dev.deviceId);
                                    Toast.makeText(ctx, "Disconnected " + dev.displayName, Toast.LENGTH_SHORT).show();
                                } else if (opIdx == 2) {
                                    pairing.revokeDevice(dev.deviceId);
                                    Toast.makeText(ctx, "Revoked trust for " + dev.displayName, Toast.LENGTH_SHORT).show();
                                } else {
                                    pairing.deleteDeviceRecord(dev.deviceId);
                                    Toast.makeText(ctx, "Removed device record", Toast.LENGTH_SHORT).show();
                                }
                            })
                            .show();
                })
                .setNeutralButton("Prune Stale", (d, w) -> {
                    int n = pairing.pruneStaleDevices(30L * 24 * 60 * 60 * 1000L);
                    Toast.makeText(ctx, "Removed " + n + " stale revoked records", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private static void showHistory(@NonNull Context ctx, @NonNull ZeroSyncMigrationEngine engine) {
        List<SyncContracts.SyncHistoryRecord> history = engine.listHistory().getValue();
        if (history == null || history.isEmpty()) {
            Toast.makeText(ctx, "No sync history yet", Toast.LENGTH_SHORT).show();
            return;
        }
        int limit = Math.min(15, history.size());
        String[] rows = new String[limit];
        for (int i = 0; i < limit; i++) {
            SyncContracts.SyncHistoryRecord r = history.get(i);
            rows[i] = DateFormat.getDateTimeInstance().format(new Date(r.startedAtEpochMs))
                    + " · " + r.status
                    + (r.rollbackAvailable ? " [Rollback Ready]" : "")
                    + "\n" + (r.summary != null ? r.summary : "");
        }
        new AlertDialog.Builder(ctx)
                .setTitle("Zero Sync History")
                .setItems(rows, (d, idx) -> {
                    SyncContracts.SyncHistoryRecord rec = history.get(idx);
                    if (!rec.rollbackAvailable) {
                        Toast.makeText(ctx, "No rollback backup saved for this operation", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    new AlertDialog.Builder(ctx)
                            .setTitle("Rollback Sync " + rec.syncId + "?")
                            .setMessage("Restore files backed up before this sync was applied?")
                            .setPositiveButton("Rollback", (dd, w) -> {
                                ZeroResult<Void> rb = engine.rollbackAppliedSync(rec.syncId);
                                Toast.makeText(ctx, rb.isSuccess()
                                        ? "Rolled back successfully" : rb.getError().toString(), Toast.LENGTH_LONG).show();
                            })
                            .setNegativeButton("Cancel", null)
                            .show();
                })
                .setPositiveButton("Close", null)
                .show();
    }

    private static void showSyncHelp(@NonNull Context ctx) {
        new AlertDialog.Builder(ctx)
                .setTitle("Zero Sync Help")
                .setMessage("Zero Sync transfers selected data directly over your local Wi-Fi or hotspot with no cloud account.\n\n"
                        + "• Delta Sync: matching SHA-256 files are skipped automatically.\n"
                        + "• Conflicts: conflicting configs let you Keep Local, Take Incoming, Compare, or Safe-Merge JSON/options.\n"
                        + "• Worlds & Binaries: never auto-merged; existing files are backed up before replacement.\n"
                        + "• Rollback: operations that modify files save a pre-sync backup available from Sync History.")
                .setPositiveButton("Got it", null)
                .show();
    }
}
