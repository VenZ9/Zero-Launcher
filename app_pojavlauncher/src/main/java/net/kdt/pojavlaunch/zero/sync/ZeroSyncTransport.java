package net.kdt.pojavlaunch.zero.sync;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.zero.core.ZeroResult;
import net.kdt.pojavlaunch.zero.core.contracts.SyncContracts;

import java.io.File;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Abstract local/offline transport boundary for Zero Sync (implemented over local
 * Wi-Fi/hotspot sockets in Phase 5; conflict policies live in Phase 6).
 */
public interface ZeroSyncTransport {

    interface TransferProgressListener {
        void onProgress(int completedFiles, int totalFiles, long bytesTransferred, long totalBytes, @NonNull String currentFile);
    }

    @NonNull
    ZeroResult<SyncContracts.SyncManifest> fetchRemoteManifest(
            @NonNull SyncContracts.SyncDevice remoteDevice,
            @NonNull SyncContracts.SyncCategory[] categories);

    @NonNull
    ZeroResult<Void> downloadRemoteFile(
            @NonNull SyncContracts.SyncDevice remoteDevice,
            @NonNull SyncContracts.SyncFileEntry entry,
            @NonNull File destinationPartFile,
            long resumeFromByteOffset,
            @Nullable AtomicBoolean cancelSignal,
            @Nullable TransferProgressListener chunkProgress);
}
