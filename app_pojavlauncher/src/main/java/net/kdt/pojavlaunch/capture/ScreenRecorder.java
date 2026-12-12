package net.kdt.pojavlaunch.capture;

import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.media.projection.MediaProjection;
import android.util.Log;
import android.view.Surface;
import android.view.View;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;

/**
 * MediaProjection -> VirtualDisplay -> MediaCodec -> MediaMuxer.
 *
 * <p>Writes to {@code .<name>.mp4.part} and only renames to the final file once
 * the muxer has been stopped cleanly, so a killed recording never shows up as a
 * playable clip.
 */
public final class ScreenRecorder {
    private static final String TAG = "ZeroRecorder";
    private static final long DRAIN_TIMEOUT_US = 10_000L;
    private static final long DRAIN_JOIN_MS = 5_000L;

    private final MediaProjection projection;
    private final RecordingPlan plan;
    private final File target;
    private final File temp;

    private MediaCodec codec;
    private Surface inputSurface;
    private MediaMuxer muxer;
    private VirtualDisplay display;
    private Thread drainThread;
    private GameSurfaceFrameSource surfaceSource;

    private volatile boolean muxerStarted;
    private volatile int videoTrack = -1;
    private volatile Throwable lastError;
    private volatile boolean paused;
    /** True when only the game view is encoded, never the launcher UI. */
    private volatile boolean clean;

    public ScreenRecorder(MediaProjection projection, RecordingPlan plan, File target) {
        this.projection = projection;
        this.plan = plan;
        this.target = target;
        File parent = target.getParentFile();
        this.temp = new File(parent != null ? parent : new File("."),
                "." + target.getName() + ".part");
    }

    public void start() throws IOException {
        MediaFormat format = plan.toMediaFormat();

        codec = MediaCodec.createByCodecName(plan.encoderName);
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        inputSurface = codec.createInputSurface();
        codec.start();

        muxer = new MediaMuxer(temp.getAbsolutePath(),
                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);

        // Prefer grabbing the game view itself: the encoder then never receives
        // the touch controls, HUD or recording pill, so they can stay visible
        // while the player records. Display mirroring remains the fallback for
        // devices where the game view cannot be captured directly.
        View gameView = CaptureSurface.get();
        GameSurfaceFrameSource candidate = gameView == null ? null
                : new GameSurfaceFrameSource(inputSurface, plan.width, plan.height, plan.frameRate);
        if (candidate != null && candidate.isSupported()) {
            surfaceSource = candidate;
            clean = true;
            candidate.start();
        } else {
            startDisplayCapture();
        }

        drainThread = new Thread(this::drain, "zero-rec-video");
        drainThread.start();
    }

    /** True when the encoder is fed by {@link GameSurfaceFrameSource}. */
    public boolean isClean() {
        return clean;
    }

    /**
     * Called shortly after {@link #start()}. If the clean source has not managed
     * to present a single frame, switch to display mirroring so the user still
     * gets a recording instead of an empty file.
     *
     * @return true when clean recording is (still) active
     */
    public boolean ensureCleanStarted() {
        if (!clean) return false;
        if (paused) return true;
        GameSurfaceFrameSource source = surfaceSource;
        if (source != null && source.getProducedFrames() > 0) return true;

        Log.w(TAG, "Clean capture produced no frames; falling back to display mirroring");
        if (source != null) {
            try {
                source.stop();
            } catch (Throwable ignored) {
            }
            surfaceSource = null;
        }
        clean = false;
        try {
            startDisplayCapture();
        } catch (Throwable t) {
            lastError = t;
        }
        return false;
    }

    private void startDisplayCapture() {
        display = projection.createVirtualDisplay(
                "ZeroRecorder",
                plan.width,
                plan.height,
                plan.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                inputSurface,
                null,
                null);
    }

    /** Stops new frames reaching the encoder without tearing down the muxer. */
    public void pause() {
        paused = true;
        if (clean) {
            GameSurfaceFrameSource source = surfaceSource;
            if (source != null) source.setPaused(true);
            return;
        }
        VirtualDisplay active = display;
        if (active == null) return;
        try {
            active.setSurface(null);
        } catch (Throwable ignored) {
        }
    }

    /** Re-attaches the encoder surface so the next frames continue the clip. */
    public void resume() {
        if (!paused) return;
        paused = false;
        if (clean) {
            GameSurfaceFrameSource source = surfaceSource;
            if (source != null) source.setPaused(false);
            return;
        }
        VirtualDisplay active = display;
        if (active == null || inputSurface == null) return;
        try {
            active.setSurface(inputSurface);
        } catch (Throwable ignored) {
        }
    }

    private void drain() {
        // Keep draining ahead of ordinary UI work: a late buffer here is recorded lag.
        try {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY);
        } catch (Throwable ignored) {
        }
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        while (true) {
            int index;
            try {
                index = codec.dequeueOutputBuffer(info, DRAIN_TIMEOUT_US);
            } catch (Throwable t) {
                lastError = t;
                break;
            }

            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                try {
                    videoTrack = muxer.addTrack(codec.getOutputFormat());
                    muxer.start();
                    muxerStarted = true;
                    Log.d(TAG, "Muxer started: " + muxerStarted);
                } catch (Throwable t) {
                    lastError = t;
                    break;
                }
                continue;
            }

            if (index < 0) continue;

            boolean codecConfig = (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0;
            if (info.size > 0 && !codecConfig && muxerStarted && videoTrack >= 0) {
                ByteBuffer buffer = null;
                try {
                    buffer = codec.getOutputBuffer(index);
                } catch (Throwable ignored) {
                }
                if (buffer != null) {
                    try {
                        buffer.position(info.offset);
                        buffer.limit(info.offset + info.size);
                        muxer.writeSampleData(videoTrack, buffer, info);
                    } catch (Throwable t) {
                        lastError = t;
                    }
                }
            }

            try {
                codec.releaseOutputBuffer(index, false);
            } catch (Throwable ignored) {
            }

            if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
        }
    }

    /**
     * Stops the pipeline and returns the finished file, or {@code null} when
     * nothing usable was written.
     */
    public File stop() {
        resume();
        GameSurfaceFrameSource source = surfaceSource;
        if (source != null) {
            try {
                source.stop();
            } catch (Throwable ignored) {
            }
            surfaceSource = null;
        }
        clean = false;
        if (display != null) {
            try {
                display.setSurface(null);
            } catch (Throwable ignored) {
            }
        }
        try {
            if (codec != null) codec.signalEndOfInputStream();
        } catch (Throwable ignored) {
        }

        Thread thread = drainThread;
        drainThread = null;
        if (thread != null) {
            try {
                thread.join(DRAIN_JOIN_MS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        // The drain thread owns the muxer until it exits. Stop it only after the
        // join, and only once INFO_OUTPUT_FORMAT_CHANGED has added the track.
        if (muxer != null) {
            try {
                if (muxerStarted) muxer.stop();
            } catch (Throwable t) {
                lastError = t;
            }
            try {
                muxer.release();
            } catch (Throwable ignored) {
            }
            muxer = null;
        }

        // release() resets muxerStarted; remember the real state for the check below.
        final boolean hadMuxer = muxerStarted;
        release();

        if (lastError != null) {
            Log.e(TAG, "Muxer failed", lastError);
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
            return null;
        }
        if (!hadMuxer || temp.length() <= 0L) {
            //noinspection ResultOfMethodCallIgnored
            temp.delete();
            return null;
        }
        //noinspection ResultOfMethodCallIgnored
        if (target.exists()) target.delete();
        return temp.renameTo(target) ? target : null;
    }

    public Throwable getLastError() {
        return lastError;
    }

    private void release() {
        if (display != null) {
            try {
                display.release();
            } catch (Throwable ignored) {
            }
            display = null;
        }
        // Muxer is finalised in stop() after the drain thread has exited.
        if (codec != null) {
            try {
                codec.stop();
            } catch (Throwable ignored) {
            }
            try {
                codec.release();
            } catch (Throwable ignored) {
            }
            codec = null;
        }
        if (inputSurface != null) {
            try {
                inputSurface.release();
            } catch (Throwable ignored) {
            }
            inputSurface = null;
        }
        muxerStarted = false;
        videoTrack = -1;
    }
}
