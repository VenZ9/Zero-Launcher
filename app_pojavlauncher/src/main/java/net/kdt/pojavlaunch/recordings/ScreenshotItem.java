package net.kdt.pojavlaunch.recordings;

import java.io.File;

/** One captured PNG on disk plus the metadata the grid needs. */
public final class ScreenshotItem {
    public final File file;
    public final long sizeBytes;
    public final long modifiedAt;

    public ScreenshotItem(File file) {
        this.file = file;
        this.sizeBytes = file.length();
        this.modifiedAt = file.lastModified();
    }

    public String path() {
        return file.getAbsolutePath();
    }
}
