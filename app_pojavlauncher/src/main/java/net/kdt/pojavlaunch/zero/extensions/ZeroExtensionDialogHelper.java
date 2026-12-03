package net.kdt.pojavlaunch.zero.extensions;

import android.content.Context;
import android.net.Uri;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import net.kdt.pojavlaunch.BuildConfig;
import net.kdt.pojavlaunch.PojavApplication;
import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.zero.core.ZeroResult;
import net.kdt.pojavlaunch.zero.core.ZeroStorageRoots;
import net.kdt.pojavlaunch.zero.core.contracts.ExtensionContracts;
import net.kdt.pojavlaunch.zero.core.contracts.ZeroSystemServices;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.List;
import java.util.Locale;

/**
 * Guided Zero Extensions Manager dialog allowing local `.zex` install, compatibility
 * & trust status inspection, permissions review, enable/disable, rollback, and uninstall.
 */
public final class ZeroExtensionDialogHelper {

    public interface InstallHost {
        void onRequestPickZexPackage();
    }

    private static volatile ZeroExtensionManager sManager;

    private ZeroExtensionDialogHelper() {}

    @NonNull
    public static synchronized ZeroExtensionManager getManager(@NonNull Context ctx) {
        if (sManager == null) {
            sManager = new ZeroExtensionManager(
                    ZeroStorageRoots.fromContext(ctx), BuildConfig.VERSION_CODE, null);
            ZeroSystemServices.Registry.registerExtensions(sManager);
        }
        return sManager;
    }

    public static void showExtensionsHub(@NonNull Context ctx, @NonNull InstallHost host) {
        ZeroExtensionManager mgr = getManager(ctx);
        List<ZeroExtensionModels.InstalledExtension> list = mgr.listInstalledExtensions();

        String[] items = {
                "Install Local .zex Extension Package",
                "Manage Installed Extensions (" + list.size() + ")",
                "About Declarative Extensions Security"
        };

        new AlertDialog.Builder(ctx)
                .setTitle("Zero Extensions (.zex)")
                .setItems(items, (d, which) -> {
                    if (which == 0) {
                        host.onRequestPickZexPackage();
                    } else if (which == 1) {
                        showInstalledList(ctx, mgr, list);
                    } else {
                        new AlertDialog.Builder(ctx)
                                .setTitle("Zero Extensions Security")
                                .setMessage("Zero Extensions supports declarative-only .zex packages (themes, control layouts, cursor packs, and config presets).\n\n"
                                        + "• Arbitrary executable code (.dex, .jar, .so, scripts) is strictly blocked.\n"
                                        + "• SHA-256 digests verify integrity; cryptographic signatures verify publisher identity.\n"
                                        + "• Broken or incompatible extensions are quarantined safely without affecting core data.")
                                .setPositiveButton("Got it", null)
                                .show();
                    }
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private static void showInstalledList(@NonNull Context ctx,
                                          @NonNull ZeroExtensionManager mgr,
                                          @NonNull List<ZeroExtensionModels.InstalledExtension> list) {
        if (list.isEmpty()) {
            Toast.makeText(ctx, "No .zex extensions installed", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] rows = new String[list.size()];
        for (int i = 0; i < list.size(); i++) {
            ZeroExtensionModels.InstalledExtension e = list.get(i);
            String title = e.manifest != null ? e.manifest.name : e.extensionId;
            rows[i] = title + " v" + e.activeVersion + " [" + e.state.name() + "]";
        }
        new AlertDialog.Builder(ctx)
                .setTitle("Installed Extensions")
                .setItems(rows, (d, idx) -> showDetail(ctx, mgr, list.get(idx)))
                .setNegativeButton("Back", null)
                .show();
    }

    private static void showDetail(@NonNull Context ctx,
                                   @NonNull ZeroExtensionManager mgr,
                                   @NonNull ZeroExtensionModels.InstalledExtension ext) {
        ZeroExtensionModels.ZexManifest m = ext.manifest;
        String kb = String.format(Locale.US, "%.1f KB", ext.installedSizeBytes / 1024.0);
        String trustLabel = ext.trustStatus == ZeroExtensionModels.TrustStatus.VERIFIED_SIGNATURE
                ? "Verified Signature"
                : "Unverified Publisher (Checksum Only)";
        String details = "ID: " + ext.extensionId
                + "\nDeveloper: " + (m != null ? m.developer : "?")
                + "\nVersion: " + ext.activeVersion
                + (ext.previousVersion != null ? " (prev: " + ext.previousVersion + ")" : "")
                + "\nType: " + (m != null && m.type != null ? m.type.name() : "?")
                + "\nStatus: " + ext.state.name()
                + "\nTrust: " + trustLabel
                + "\nInstalled Size: " + kb
                + "\nPermissions: " + (m != null ? m.permissions : "[]")
                + (m != null && m.changelog != null ? "\n\nChangelog:\n" + m.changelog : "")
                + (ext.lastErrorMessage != null ? "\n\nLast Error:\n" + ext.lastErrorMessage : "");

        boolean isEnabled = ext.state == ExtensionContracts.LifecycleState.ENABLED;
        String[] ops = {
                isEnabled ? "Disable Extension" : "Enable Extension",
                "Rollback to Previous Version",
                "Uninstall Extension"
        };

        new AlertDialog.Builder(ctx)
                .setTitle(m != null ? m.name : ext.extensionId)
                .setMessage(details)
                .setItems(ops, (d, which) -> {
                    if (which == 0) {
                        ZeroResult<ZeroExtensionModels.InstalledExtension> res = isEnabled
                                ? mgr.disableExtension(ext.extensionId)
                                : mgr.enableExtension(ext.extensionId);
                        Toast.makeText(ctx, res.isSuccess()
                                ? "State: " + res.requireValue().state.name()
                                : res.getError().toString(), Toast.LENGTH_LONG).show();
                    } else if (which == 1) {
                        ZeroResult<ZeroExtensionModels.InstalledExtension> rb = mgr.rollbackExtension(ext.extensionId);
                        Toast.makeText(ctx, rb.isSuccess()
                                ? "Rolled back to v" + rb.requireValue().activeVersion
                                : rb.getError().toString(), Toast.LENGTH_LONG).show();
                    } else {
                        mgr.uninstallExtension(ext.extensionId);
                        Toast.makeText(ctx, "Uninstalled " + ext.extensionId, Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Close", null)
                .show();
    }

    public static void handlePickedZexUri(@NonNull Context ctx, @Nullable Uri uri) {
        if (uri == null) return;
        PojavApplication.sExecutorService.execute(() -> {
            File tmp = new File(ctx.getCacheDir(), "install_" + System.currentTimeMillis() + ".zex");
            try (InputStream in = ctx.getContentResolver().openInputStream(uri);
                 FileOutputStream out = new FileOutputStream(tmp)) {
                if (in == null) throw new java.io.IOException("Unable to read selected .zex URI");
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            } catch (Throwable t) {
                Tools.runOnUiThread(() -> Toast.makeText(ctx, "Read failed: " + t.getMessage(), Toast.LENGTH_LONG).show());
                return;
            }
            ZeroResult<ZeroExtensionModels.InstalledExtension> res = getManager(ctx).installFromLocalArchive(tmp);
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            Tools.runOnUiThread(() -> {
                if (res.isSuccess()) {
                    ZeroExtensionModels.InstalledExtension ext = res.requireValue();
                    Toast.makeText(ctx, "Installed " + ext.extensionId + " v" + ext.activeVersion, Toast.LENGTH_SHORT).show();
                } else {
                    new AlertDialog.Builder(ctx)
                            .setTitle("Extension Install Rejected")
                            .setMessage(res.getError().toString())
                            .setPositiveButton("OK", null)
                            .show();
                }
            });
        });
    }

    /** Compatibility entry point used by Settings Studio SAF callbacks. */
    public static void performInstallFromUri(@NonNull Context ctx, @Nullable Uri uri) {
        handlePickedZexUri(ctx, uri);
    }
}
