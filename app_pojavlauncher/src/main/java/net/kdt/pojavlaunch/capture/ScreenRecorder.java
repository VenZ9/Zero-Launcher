package net.kdt.pojavlaunch.capture;

import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.media.projection.MediaProjection;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;
import android.view.Surface;
import android.view.View;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;

/**
 * MediaProjection -> game view + playback audio -> MediaCodec -> MediaMuxer.
 *
 * <p>On API 29+ the game's audio playback is captured alongside the video
 * through {@link AudioPlaybackCaptureConfiguration} and muxed as an AAC track;
 * on older devices the recording stays video-only.
 *
 * <p>Writes to {@code .<name>.mp4.part} and only renames to the final file once
 * the muxer has been stopped cleanly, so a killed recording never shows up as a
 * playable clip.
 */
public final class ScreenRecorder {
    private static final String TAG = "ZeroRecorder";
    private static final long DRAIN_TIMEOUT_US = 10_000L;
    private static final long DRAIN_JOIN_MS = 5_000L;

    private static final int AUDIO_SAMPLE_RATE = 44100;
    private static final int AUDIO_CHANNEL_COUNT = 2;
    private static final int AUDIO_BIT_RATE = 128_000;
    private static final int AUDIO_PCM_CHUNK_BYTES = 4096;
    /** How long to wait for the AAC encoder to report its output format. */
    private static final long AUDIO_FORMAT_TIMEOUT_MS = 2_000L;
    /** How long to wait for the audio encoder to flush at the end. */
    private static final long AUDIO_STOP_TIMEOUT_MS = 2_000L;

    private final MediaProjection projection;
    private final RecordingPlan plan;
    private final File target;
    private final File temp;
    private final boolean captureAudio;

    private MediaCodec codec;
    private Surface inputSurface;
    private MediaMuxer muxer;
    private VirtualDisplay display;
    private Thread drainThread;
    private GameSurfaceFrameSource surfaceSource;

    private AudioRecord audioRecord;
    private MediaCodec audioCodec;
    private int audioTrack = -1;
    private long audioStartUs;
    private long audioFramesConsumed;
    private byte[] audioPcm;
    private int audioPcmOffset;
    private int audioPcmLength;
    private final MediaCodec.BufferInfo audioInfo = new MediaCodec.BufferInfo();
    private long audioFormatDeadline;
    private boolean audioInputEosQueued;
    private boolean audioDrainDone;

    private volatile boolean muxerStarted;

    /** Encoded video buffers kept until the muxer can start (audio format pending). */
    private final java.util.ArrayDeque<BufferedSample> pendingVideoSamples = new java.util.ArrayDeque<>();
    private static final int MAX_PENDING_VIDEO_SAMPLES = 120; // ~2 s at 60 fps

    private static final class BufferedSample {
        final byte[] data;
        final MediaCodec.BufferInfo info;
        BufferedSample(byte[] data, MediaCodec.BufferInfo info) {
            this.data = data;
            this.info = info;
        }
    }
    private volatile int videoTrack = -1;
    private volatile Throwable lastError;
    private volatile boolean paused;
    /** True when only the game view is encoded, never the launcher UI. */
    private volatile boolean clean;

    public ScreenRecorder(MediaProjection projection, RecordingPlan plan, File target,
                          boolean captureAudio) {
        this.projection = projection;
        this.plan = plan;
        this.target = target;
        this.captureAudio = captureAudio;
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

        if (captureAudio) {
            try {
                startAudio();
            } catch (Throwable t) {
                Log.w(TAG, "Audio capture unavailable, recording video only", t);
                releaseAudio();
            }
        }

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
        boolean videoEos = false;
        while (!videoEos) {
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
                    maybeStartMuxer();
                } catch (Throwable t) {
                    lastError = t;
                    break;
                }
            } else if (index >= 0) {
                boolean codecConfig = (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0;
                if (info.size > 0 && !codecConfig) {
                    // Before the muxer starts (waiting for the audio track format)
                    // samples used to be discarded, losing the first seconds -
                    // or the whole clip when it was short.
                    if (muxerStarted) writeSample(videoTrack, codec, index, info);
                    else bufferPendingVideoSample(codec, index, info);
                }
                try {
                    codec.releaseOutputBuffer(index, false);
                } catch (Throwable ignored) {
                }
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) videoEos = true;
            }

            serviceAudio();
            if (lastError != null) break;
        }
        finishAudio();
    }

    /** Writes one encoded buffer to its muxer track, once that track is live. */
    private void writeSample(int track, MediaCodec source, int index,
                             MediaCodec.BufferInfo info) {
        if (!muxerStarted || track < 0 || muxer == null) return;
        ByteBuffer buffer = null;
        try {
            buffer = source.getOutputBuffer(index);
        } catch (Throwable ignored) {
        }
        if (buffer == null) return;
        try {
            buffer.position(info.offset);
            buffer.limit(info.offset + info.size);
            muxer.writeSampleData(track, buffer, info);
        } catch (Throwable t) {
            lastError = t;
        }
    }

    /**
     * Starts the muxer once the video track exists and, when audio capture is
     * live, its track has been registered too. Tracks can only be added before
     * {@link MediaMuxer#start()}.
     */
    private void maybeStartMuxer() {
        if (muxerStarted || muxer == null) return;
        if (videoTrack < 0) return;
        if (audioCodec != null && audioTrack < 0) return;
        try {
            muxer.start();
            muxerStarted = true;
            Log.d(TAG, "Muxer started (audio=" + (audioTrack >= 0) + ")");
            flushPendingVideo();
        } catch (Throwable t) {
            lastError = t;
        }
    }

    /** Writes the video buffers that arrived before the muxer could start. */
    private void flushPendingVideo() {
        while (!pendingVideoSamples.isEmpty() && muxerStarted && muxer != null) {
            BufferedSample sample = pendingVideoSamples.removeFirst();
            try {
                muxer.writeSampleData(videoTrack, java.nio.ByteBuffer.wrap(sample.data), sample.info);
            } catch (Throwable t) {
                lastError = t;
                return;
            }
        }
    }

    /** Copies one encoded video buffer into the pre-muxer queue. */
    private void bufferPendingVideoSample(MediaCodec source, int index,
                                          MediaCodec.BufferInfo info) {
        java.nio.ByteBuffer buffer = null;
        try {
            buffer = source.getOutputBuffer(index);
        } catch (Throwable ignored) {
        }
        if (buffer == null || info.size <= 0) return;
        try {
            buffer.position(info.offset);
            buffer.limit(info.offset + info.size);
            byte[] copy = new byte[info.size];
            buffer.get(copy);
            MediaCodec.BufferInfo copyInfo = new MediaCodec.BufferInfo();
            copyInfo.set(0, info.size, info.presentationTimeUs, info.flags);
            pendingVideoSamples.addLast(new BufferedSample(copy, copyInfo));
            // Keep the newest window; the audio-format deadline is far shorter
            // than the buffer, so this only guards against a wedged encoder.
            while (pendingVideoSamples.size() > MAX_PENDING_VIDEO_SAMPLES) {
                pendingVideoSamples.removeFirst();
            }
        } catch (Throwable ignored) {
        }
    }

    // ---------------------------------------------------------------------
    // Audio capture (drain thread)
    // ---------------------------------------------------------------------

    private void startAudio() throws Exception {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return;
        AudioPlaybackCaptureConfiguration captureConfig =
                new AudioPlaybackCaptureConfiguration.Builder(projection)
                        .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                        .addMatchingUsage(AudioAttributes.USAGE_GAME)
                        .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                        .build();
        int minBuffer = AudioRecord.getMinBufferSize(AUDIO_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        int bufferSize = Math.max(Math.max(minBuffer * 2, AUDIO_PCM_CHUNK_BYTES * 4), 16384);
        AudioFormat audioFormat = new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(AUDIO_SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build();
        audioRecord = new AudioRecord.Builder()
                .setAudioPlaybackCaptureConfig(captureConfig)
                .setAudioFormat(audioFormat)
                .setBufferSizeInBytes(bufferSize)
                .build();
        if (audioRecord.getState() != AudioRecord.STATE_INITIALIZED) {
            throw new IllegalStateException("AudioRecord failed to initialize");
        }
        audioPcm = new byte[AUDIO_PCM_CHUNK_BYTES];

        MediaFormat audioFormatInfo = MediaFormat.createAudioFormat(
                "audio/mp4a-latm", AUDIO_SAMPLE_RATE, AUDIO_CHANNEL_COUNT);
        audioFormatInfo.setInteger(MediaFormat.KEY_AAC_PROFILE,
                MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        audioFormatInfo.setInteger(MediaFormat.KEY_BIT_RATE, AUDIO_BIT_RATE);
        audioFormatInfo.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, AUDIO_PCM_CHUNK_BYTES);
        audioCodec = MediaCodec.createEncoderByType("audio/mp4a-latm");
        audioCodec.configure(audioFormatInfo, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        audioCodec.start();

        audioRecord.startRecording();
        audioStartUs = System.nanoTime() / 1000L;
        audioFramesConsumed = 0L;
        audioFormatDeadline = SystemClock.uptimeMillis() + AUDIO_FORMAT_TIMEOUT_MS;
        Log.i(TAG, "Playback audio capture started");
    }

    /** Feeds PCM and drains the AAC encoder; runs once per video drain tick. */
    private void serviceAudio() {
        if (audioCodec == null) return;
        if (!muxerStarted && SystemClock.uptimeMillis() > audioFormatDeadline) {
            Log.w(TAG, "AAC encoder never reported a format; recording video only");
            releaseAudio();
            maybeStartMuxer();
            return;
        }
        feedAudio();
        drainAudioOutput(!muxerStarted);
    }

    private void feedAudio() {
        AudioRecord record = audioRecord;
        if (record == null || audioPcm == null) return;

        if (paused) {
            // Keep the capture buffer fresh and advance the clock so audio
            // resumes in sync with the paused video timeline.
            int dropped;
            while ((dropped = record.read(audioPcm, 0, audioPcm.length,
                    AudioRecord.READ_NON_BLOCKING)) > 0) {
                audioFramesConsumed += dropped / (2 * AUDIO_CHANNEL_COUNT);
            }
            return;
        }

        if (audioPcmLength == 0) {
            int read = record.read(audioPcm, 0, audioPcm.length,
                    AudioRecord.READ_NON_BLOCKING);
            if (read > 0) {
                audioPcmOffset = 0;
                audioPcmLength = read;
            }
        }
        if (audioPcmLength <= 0) return;

        int index = audioCodec.dequeueInputBuffer(0L);
        if (index < 0) return;
        ByteBuffer input = audioCodec.getInputBuffer(index);
        if (input == null) {
            audioCodec.queueInputBuffer(index, 0, 0, 0L, 0);
            return;
        }
        int size = Math.min(input.capacity(), audioPcmLength);
        input.clear();
        input.put(audioPcm, audioPcmOffset, size);
        long ptsUs = audioStartUs
                + audioFramesConsumed * 1_000_000L / AUDIO_SAMPLE_RATE;
        audioCodec.queueInputBuffer(index, 0, size, ptsUs, 0);
        audioPcmOffset += size;
        audioPcmLength -= size;
        audioFramesConsumed += size / (2 * AUDIO_CHANNEL_COUNT);
    }

    private void drainAudioOutput(boolean discard) {
        MediaCodec codec = audioCodec;
        if (codec == null) return;
        while (true) {
            int index;
            try {
                index = codec.dequeueOutputBuffer(audioInfo, 0L);
            } catch (Throwable t) {
                lastError = t;
                return;
            }
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                // The track must exist before the muxer starts, even if the
                // samples produced this early are discarded.
                if (audioTrack < 0 && muxer != null) {
                    try {
                        audioTrack = muxer.addTrack(codec.getOutputFormat());
                        maybeStartMuxer();
                    } catch (Throwable t) {
                        lastError = t;
                        return;
                    }
                }
                continue;
            }
            if (index == MediaCodec.INFO_TRY_AGAIN_LATER) return;
            if (index < 0) continue;

            boolean codecConfig = (audioInfo.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0;
            boolean eos = (audioInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
            if (!discard && audioInfo.size > 0 && !codecConfig) {
                writeSample(audioTrack, codec, index, audioInfo);
            }
            try {
                codec.releaseOutputBuffer(index, false);
            } catch (Throwable ignored) {
            }
            if (eos) {
                audioDrainDone = true;
                return;
            }
        }
    }

    /** Stops capture, flushes the AAC encoder and releases its resources. */
    private void finishAudio() {
        if (audioCodec == null) return;
        AudioRecord record = audioRecord;
        if (record != null) {
            try {
                record.stop();
            } catch (Throwable ignored) {
            }
        }
        if (!audioInputEosQueued) {
            audioInputEosQueued = true;
            try {
                int index = audioCodec.dequeueInputBuffer(200_000L);
                if (index >= 0) {
                    long ptsUs = audioStartUs
                            + audioFramesConsumed * 1_000_000L / AUDIO_SAMPLE_RATE;
                    audioCodec.queueInputBuffer(index, 0, 0, ptsUs,
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                }
            } catch (Throwable ignored) {
            }
        }
        long deadline = SystemClock.uptimeMillis() + AUDIO_STOP_TIMEOUT_MS;
        while (!audioDrainDone && SystemClock.uptimeMillis() < deadline) {
            drainAudioOutput(!muxerStarted);
        }
        releaseAudio();
    }

    private void releaseAudio() {
        AudioRecord record = audioRecord;
        audioRecord = null;
        if (record != null) {
            try {
                record.stop();
            } catch (Throwable ignored) {
            }
            try {
                record.release();
            } catch (Throwable ignored) {
            }
        }
        MediaCodec codec = audioCodec;
        audioCodec = null;
        if (codec != null) {
            try {
                codec.stop();
            } catch (Throwable ignored) {
            }
            try {
                codec.release();
            } catch (Throwable ignored) {
            }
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
            if (thread.isAlive()) {
                // The drain thread still owns the codec and muxer. Releasing them
                // here was a use-after-free (native crash / IllegalStateException).
                // Defer the whole teardown to a watchdog that waits for it.
                final MediaMuxer pendingMuxer = muxer;
                final boolean pendingStarted = muxerStarted;
                muxer = null;
                Log.w(TAG, "Drain thread still alive after " + DRAIN_JOIN_MS
                        + "ms; deferring finalization");
                new Thread(() -> {
                    try {
                        thread.join();
                    } catch (InterruptedException ignored) {
                    }
                    if (pendingMuxer != null) {
                        try {
                            if (pendingStarted) pendingMuxer.stop();
                        } catch (Throwable ignored) {
                        }
                        try {
                            pendingMuxer.release();
                        } catch (Throwable ignored) {
                        }
                    }
                    release();
                    //noinspection ResultOfMethodCallIgnored
                    temp.delete();
                }, "zero-rec-finalizer").start();
                return null;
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
        releaseAudio();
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
