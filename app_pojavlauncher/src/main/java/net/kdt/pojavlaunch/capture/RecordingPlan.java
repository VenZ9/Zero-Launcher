package net.kdt.pojavlaunch.capture;

import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.util.DisplayMetrics;
import android.util.Range;

/**
 * Resolves the encoder, size, frame rate and bit rate for one recording.
 *
 * <p>Video only for v1: no audio pipeline, so the foreground service stays a
 * plain {@code mediaProjection} service with no microphone permission.
 */
public final class RecordingPlan {
    private static final String MIME_AVC = "video/avc";
    private static final String MIME_HEVC = "video/hevc";

    private static final int TARGET_FPS = 30;
    private static final int[] TARGET_LONG_EDGES = {1920, 1280, 854, 640};

    public final String mimeType;
    public final String encoderName;
    public final int width;
    public final int height;
    public final int frameRate;
    public final int bitRate;
    public final int densityDpi;

    private RecordingPlan(String mimeType, String encoderName, int width, int height,
                          int frameRate, int bitRate, int densityDpi) {
        this.mimeType = mimeType;
        this.encoderName = encoderName;
        this.width = width;
        this.height = height;
        this.frameRate = frameRate;
        this.bitRate = bitRate;
        this.densityDpi = densityDpi;
    }

    public static RecordingPlan create(DisplayMetrics metrics) {
        if (metrics == null || metrics.widthPixels <= 0 || metrics.heightPixels <= 0) return null;

        final int screenWidth = metrics.widthPixels;
        final int screenHeight = metrics.heightPixels;
        final int dpi = metrics.densityDpi > 0 ? metrics.densityDpi : 320;

        for (String mime : new String[]{MIME_AVC, MIME_HEVC}) {
            Encoder encoder = findEncoder(mime);
            if (encoder == null) continue;

            MediaCodecInfo.VideoCapabilities video = encoder.capabilities.getVideoCapabilities();
            if (video == null) continue;

            int[] size = pickSize(video, screenWidth, screenHeight);
            if (size == null) continue;

            int fps = pickFrameRate(video, size[0], size[1]);
            Range<Integer> bitrates = video.getBitrateRange();
            long wanted = (long) (size[0] * (double) size[1] * fps * 0.12d);
            int bitrate = (int) Math.max(1_000_000L,
                    Math.min(wanted, bitrates.getUpper()));
            bitrate = Math.max(bitrate, bitrates.getLower());

            return new RecordingPlan(mime, encoder.name, size[0], size[1], fps, bitrate, dpi);
        }
        return null;
    }

    public MediaFormat toMediaFormat() {
        MediaFormat format = MediaFormat.createVideoFormat(mimeType, width, height);
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        format.setInteger(MediaFormat.KEY_BIT_RATE, bitRate);
        format.setInteger(MediaFormat.KEY_FRAME_RATE, frameRate);
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
        return format;
    }

    private static int[] pickSize(MediaCodecInfo.VideoCapabilities video,
                                  int screenWidth, int screenHeight) {
        final int longest = Math.max(screenWidth, screenHeight);
        for (int edge : TARGET_LONG_EDGES) {
            double scale = Math.min(1d, edge / (double) longest);
            int width = align((int) (screenWidth * scale), video.getWidthAlignment());
            int height = align((int) (screenHeight * scale), video.getHeightAlignment());
            try {
                if (video.isSizeSupported(width, height)) return new int[]{width, height};
            } catch (Throwable ignored) {
                // Encoder rejects this pair; try a smaller rung.
            }
        }
        try {
            Range<Integer> widths = video.getSupportedWidths();
            Range<Integer> heights = video.getSupportedHeights();
            int width = align(clamp(screenWidth, widths.getLower(), widths.getUpper()),
                    video.getWidthAlignment());
            int height = align(clamp(screenHeight, heights.getLower(), heights.getUpper()),
                    video.getHeightAlignment());
            return new int[]{width, height};
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int pickFrameRate(MediaCodecInfo.VideoCapabilities video, int width, int height) {
        try {
            Range<Double> range = video.getSupportedFrameRatesFor(width, height);
            if (range == null) return TARGET_FPS;
            double fps = Math.min(TARGET_FPS, range.getUpper());
            fps = Math.max(fps, range.getLower());
            return Math.max(1, (int) Math.round(fps));
        } catch (Throwable ignored) {
            return TARGET_FPS;
        }
    }

    private static Encoder findEncoder(String mime) {
        MediaCodecList list = new MediaCodecList(MediaCodecList.REGULAR_CODECS);
        for (MediaCodecInfo info : list.getCodecInfos()) {
            if (info == null || !info.isEncoder()) continue;
            try {
                MediaCodecInfo.CodecCapabilities caps = info.getCapabilitiesForType(mime);
                if (caps == null || !supportsSurfaceInput(caps)) continue;
                return new Encoder(info.getName(), caps);
            } catch (Throwable ignored) {
                // Codec does not implement this MIME type.
            }
        }
        return null;
    }

    private static boolean supportsSurfaceInput(MediaCodecInfo.CodecCapabilities caps) {
        int[] colors = caps.colorFormats;
        if (colors == null) return false;
        for (int color : colors) {
            if (color == MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface) return true;
        }
        return false;
    }

    private static int align(int value, int alignment) {
        if (alignment <= 1) return Math.max(2, value);
        int aligned = (value / alignment) * alignment;
        return Math.max(alignment, aligned);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(value, max));
    }

    private static final class Encoder {
        final String name;
        final MediaCodecInfo.CodecCapabilities capabilities;

        Encoder(String name, MediaCodecInfo.CodecCapabilities capabilities) {
            this.name = name;
            this.capabilities = capabilities;
        }
    }
}
