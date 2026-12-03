package net.kdt.pojavlaunch.zero.core;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.Tools;

import java.io.File;

/**
 * Resolves sandboxed private storage subdirectories for all four Zero subsystems
 * under the launcher's internal data root without altering user game files or
 * touching credential directories.
 */
public final class ZeroStorageRoots {

    private final File mRootDir;

    public ZeroStorageRoots(@NonNull File zeroRootDir) {
        this.mRootDir = zeroRootDir;
    }

    @NonNull
    public static ZeroStorageRoots fromContext(@Nullable Context context) {
        File base = null;
        if (Tools.DIR_DATA != null && !Tools.DIR_DATA.isEmpty()) {
            base = new File(Tools.DIR_DATA);
        } else if (context != null && context.getFilesDir() != null) {
            base = context.getFilesDir().getParentFile() != null
                    ? context.getFilesDir().getParentFile()
                    : context.getFilesDir();
        }
        if (base == null) {
            throw new IllegalStateException("Zero data root directory unavailable");
        }
        return new ZeroStorageRoots(new File(base, "zero"));
    }

    @NonNull public File rootDir() { return mRootDir; }
    @NonNull public File profilesDir() { return new File(mRootDir, "profiles"); }
    @NonNull public File profileRevisionsDir() { return new File(profilesDir(), "revisions"); }
    @NonNull public File profileBackupsDir() { return new File(profilesDir(), "backups"); }
    @NonNull public File syncDir() { return new File(mRootDir, "sync"); }
    @NonNull public File syncStagingDir() { return new File(syncDir(), "staging"); }
    @NonNull public File diagnosticsDir() { return new File(mRootDir, "diagnostics"); }
    @NonNull public File diagnosticsExportsDir() { return new File(diagnosticsDir(), "exports"); }
    @NonNull public File diagnosticsSpoolFile() { return new File(diagnosticsDir(), "game_spool.jsonl"); }
    @NonNull public File extensionsDir() { return new File(mRootDir, "extensions"); }
    @NonNull public File extensionsInstalledDir() { return new File(extensionsDir(), "installed"); }
    @NonNull public File extensionsRollbackDir() { return new File(extensionsDir(), "rollback"); }
}
