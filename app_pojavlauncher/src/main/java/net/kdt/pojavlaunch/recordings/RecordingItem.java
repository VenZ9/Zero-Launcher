package net.kdt.pojavlaunch.recordings;

import java.io.File;

/** One finished clip on disk plus the metadata the grid needs. */
public final class RecordingItem {
    public final File file;
    public final long sizeBytes;
    public final long modifiedAt;

    /** Filled in asynchronously by the adapter's thumbnail loader. */
    public volatile long durationMs;
    public volatile boolean durationLoaded;

    public RecordingItem(File file) {
        this.file = file;
        this.sizeBytes = file.length();
        this.modifiedAt = file.lastModified();
    }

    public String path() {
        return file.getAbsolutePath();
    }
}
