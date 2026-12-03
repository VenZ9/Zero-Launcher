package net.kdt.pojavlaunch.zero.sync;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.Tools;
import net.kdt.pojavlaunch.prefs.LauncherPreferences;
import net.kdt.pojavlaunch.zero.core.ZeroJsonStore;
import net.kdt.pojavlaunch.zero.core.ZeroSecretRedactor;
import net.kdt.pojavlaunch.zero.core.ZeroStorageRoots;
import net.kdt.pojavlaunch.zero.core.contracts.SyncContracts;
import net.kdt.pojavlaunch.zero.core.contracts.ZeroSystemServices;

import java.io.File;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Android helper wiring Zero Sync categories to launcher storage roots
 * (strictly excluding account credentials under {@code Tools.DIR_ACCOUNT_NEW}).
 */
public final class ZeroSyncAndroidBridge {

    private static volatile ZeroSyncPairingService sPairing;
    private static volatile ZeroSyncMigrationEngine sEngine;

    private ZeroSyncAndroidBridge() {}

    @NonNull
    public static synchronized ZeroSyncPairingService getPairing(@NonNull Context ctx) {
        if (sPairing == null) {
            sPairing = new ZeroSyncPairingService(ZeroStorageRoots.fromContext(ctx));
        }
        return sPairing;
    }

    @NonNull
    public static synchronized ZeroSyncMigrationEngine getEngine(@NonNull Context ctx) {
        if (sEngine == null) {
            sEngine = new ZeroSyncMigrationEngine(ZeroStorageRoots.fromContext(ctx), getPairing(ctx));
            ZeroSystemServices.Registry.registerSync(sEngine);
        }
        return sEngine;
    }

    @NonNull
    public static List<ZeroSyncManifestBuilder.CategorySourceRoot> buildSourceRoots(@NonNull Context ctx) {
        ZeroStorageRoots roots = ZeroStorageRoots.fromContext(ctx);
        exportSanitizedSettingsSnapshot(ctx, roots);

        List<ZeroSyncManifestBuilder.CategorySourceRoot> list = new ArrayList<>();
        list.add(new ZeroSyncManifestBuilder.CategorySourceRoot(
                SyncContracts.SyncCategory.PROFILES, roots.profilesDir(), "profiles"));
        if (Tools.CTRLMAP_PATH != null) {
            list.add(new ZeroSyncManifestBuilder.CategorySourceRoot(
                    SyncContracts.SyncCategory.CONTROLS, new File(Tools.CTRLMAP_PATH), "controls"));
        }
        if (Tools.DIR_CURSORS != null) {
            list.add(new ZeroSyncManifestBuilder.CategorySourceRoot(
                    SyncContracts.SyncCategory.CURSORS_AND_THEMES, new File(Tools.DIR_CURSORS), "cursors_themes"));
        }
        list.add(new ZeroSyncManifestBuilder.CategorySourceRoot(
                SyncContracts.SyncCategory.LAUNCHER_SETTINGS, new File(roots.syncDir(), "settings_export"), "settings"));
        list.add(new ZeroSyncManifestBuilder.CategorySourceRoot(
                SyncContracts.SyncCategory.MODPACKS_AND_MODS, new File(roots.extensionsDir()), "mods_meta"));
        if (Tools.DIR_GAME_NEW != null) {
            list.add(new ZeroSyncManifestBuilder.CategorySourceRoot(
                    SyncContracts.SyncCategory.WORLDS, new File(Tools.DIR_GAME_NEW, "saves"), "worlds"));
        }
        return list;
    }

    @NonNull
    public static Map<SyncContracts.SyncCategory, File> buildDestinationRoots(@NonNull Context ctx) {
        ZeroStorageRoots roots = ZeroStorageRoots.fromContext(ctx);
        Map<SyncContracts.SyncCategory, File> map = new LinkedHashMap<>();
        map.put(SyncContracts.SyncCategory.PROFILES, roots.profilesDir());
        if (Tools.CTRLMAP_PATH != null) {
            map.put(SyncContracts.SyncCategory.CONTROLS, new File(Tools.CTRLMAP_PATH));
        }
        if (Tools.DIR_CURSORS != null) {
            map.put(SyncContracts.SyncCategory.CURSORS_AND_THEMES, new File(Tools.DIR_CURSORS));
        }
        map.put(SyncContracts.SyncCategory.LAUNCHER_SETTINGS, new File(roots.syncDir(), "imported_settings"));
        map.put(SyncContracts.SyncCategory.MODPACKS_AND_MODS, roots.extensionsDir());
        if (Tools.DIR_GAME_NEW != null) {
            map.put(SyncContracts.SyncCategory.WORLDS, new File(Tools.DIR_GAME_NEW, "saves"));
        }
        return map;
    }

    @NonNull
    public static String findBestLocalLanAddress() {
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            if (ifaces != null) {
                while (ifaces.hasMoreElements()) {
                    NetworkInterface nif = ifaces.nextElement();
                    if (!nif.isUp() || nif.isLoopback()) continue;
                    Enumeration<InetAddress> addrs = nif.getInetAddresses();
                    while (addrs.hasMoreElements()) {
                        InetAddress addr = addrs.nextElement();
                        if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                            return addr.getHostAddress();
                        }
                    }
                }
            }
        } catch (Throwable ignored) {}
        return "127.0.0.1";
    }

    private static void exportSanitizedSettingsSnapshot(@NonNull Context ctx, @NonNull ZeroStorageRoots roots) {
        SharedPreferences prefs = LauncherPreferences.getPrefs(ctx);
        Map<String, Object> safe = new LinkedHashMap<>();
        for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
            if (entry.getKey() == null || ZeroSecretRedactor.isSensitiveKeyName(entry.getKey())) continue;
            Object val = entry.getValue();
            if (val instanceof String && ZeroSecretRedactor.containsPotentialSecret((String) val)) continue;
            safe.put(entry.getKey(), val);
        }
        File out = new File(roots.syncDir(), "settings_export/launcher_settings.json");
        new ZeroJsonStore().writeVersioned(out, "zero.sync.settings_snapshot", 1, safe);
    }
}
