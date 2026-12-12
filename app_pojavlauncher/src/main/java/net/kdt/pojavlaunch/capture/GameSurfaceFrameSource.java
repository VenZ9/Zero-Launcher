package net.kdt.pojavlaunch.capture;

import android.graphics.Bitmap;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.PixelCopy;
import android.view.Surface;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;

import androidx.annotation.RequiresApi;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Records the game view's surface — and nothing else — into the encoder input
 * surface.
 *
 * <p>MediaProjection mirrors the whole display, so any launcher-drawn UI (touch
 * controls, HUD chips, the recording pill) is composited into the MP4. That is
 * why the previous implementation had to fade all of it out, which also made
 * the controls unusable while recording. This source instead grabs the game
 * SurfaceView/TextureView directly ({@link PixelCopy} on Android 7+,
 * {@code TextureView.getBitmap()} otherwise), uploads each frame as a GL
 * texture and draws it into the codec's input surface using an isolated EGL
 * context. The encoder never sees a launcher pixel, so the player keeps every
 * control on screen and the stop pill stays visible while the recording is
 * clean.
 *
 * <p>Everything here is public Android API; the game's own EGL context is never
 * touched, so no renderer is put at risk.
 */
public final class GameSurfaceFrameSource {
    private static final String TAG = "ZeroCleanCapture";
    /** EGL_RECORDABLE_ANDROID: the codec input surface requires a recordable config. */
    private static final int EGL_RECORDABLE_ANDROID = 0x3142;

    /** Points delivered to the encoder thread, uploaded in the order above. */
    private static final float[] QUAD = {
            // x,    y,   u,  v
            -1f,  1f, 0f, 0f,
             1f,  1f, 1f, 0f,
            -1f, -1f, 0f, 1f,
             1f, -1f, 1f, 1f,
    };

    private static final String VERTEX_SHADER =
            "attribute vec4 aPosition;\n" +
            "attribute vec2 aTexCoord;\n" +
            "varying vec2 vTexCoord;\n" +
            "void main() {\n" +
            "    gl_Position = aPosition;\n" +
            "    vTexCoord = aTexCoord;\n" +
            "}\n";

    private static final String FRAGMENT_SHADER =
            "precision mediump float;\n" +
            "varying vec2 vTexCoord;\n" +
            "uniform sampler2D uTexture;\n" +
            "void main() {\n" +
            "    gl_FragColor = texture2D(uTexture, vTexCoord);\n" +
            "}\n";

    private final Surface mEncoderSurface;
    private final int mOutputWidth;
    private final int mOutputHeight;
    private final int mFrameRate;

    private final Handler mGrabHandler = new Handler(Looper.getMainLooper());
    private HandlerThread mEncodeThread;
    private Handler mEncodeHandler;

    private volatile boolean mStopped;
    private volatile boolean mPaused;
    private volatile int mProducedFrames;

    // Grab side (main thread).
    private Bitmap mSurfaceBitmap;
    private boolean mFrameInFlight;
    private long mLastCaptureAt;
    private long mFrameIntervalMs;

    // Encode side (mEncodeThread only).
    private EGLDisplay mEglDisplay = EGL14.EGL_NO_DISPLAY;
    private EGLSurface mEglSurface = EGL14.EGL_NO_SURFACE;
    private EGLContext mEglContext = EGL14.EGL_NO_CONTEXT;
    private int mProgram;
    private int mTexture;
    private int mPositionHandle;
    private int mTexCoordHandle;
    private int mTextureHandle;
    private int mTextureWidth;
    private int mTextureHeight;
    private FloatBuffer mVertexBuffer;

    public GameSurfaceFrameSource(Surface encoderSurface, int width, int height, int frameRate) {
        mEncoderSurface = encoderSurface;
        mOutputWidth = Math.max(2, width);
        mOutputHeight = Math.max(2, height);
        mFrameRate = Math.max(1, frameRate);
        mFrameIntervalMs = Math.max(1L, 1000L / mFrameRate);
    }

    /** True when this device/view can be captured without mirroring the display. */
    public boolean isSupported() {
        View view = CaptureSurface.get();
        if (view instanceof TextureView) return true;
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && view instanceof SurfaceView;
    }

    public int getProducedFrames() {
        return mProducedFrames;
    }

    public void setPaused(boolean paused) {
        mPaused = paused;
    }

    public void start() {
        mEncodeThread = new HandlerThread("zero-clean-encoder");
        mEncodeThread.start();
        mEncodeHandler = new Handler(mEncodeThread.getLooper());
        mEncodeHandler.post(this::setupEgl);
        // Let the EGL context come up before the first grab.
        mGrabHandler.postDelayed(mTick, 80L);
    }

    public void stop() {
        mStopped = true;
        mGrabHandler.removeCallbacksAndMessages(null);

        final Handler encodeHandler = mEncodeHandler;
        if (encodeHandler != null) {
            final CountDownLatch done = new CountDownLatch(1);
            encodeHandler.post(() -> {
                releaseEgl();
                done.countDown();
            });
            try {
                done.await(1500L, TimeUnit.MILLISECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        if (mEncodeThread != null) {
            mEncodeThread.quitSafely();
            mEncodeThread = null;
        }
        mEncodeHandler = null;
        // Do not recycle mSurfaceBitmap here: a PixelCopy may still be writing
        // into it, and stop() can run off the main thread. It is unreferenced
        // afterwards, so the GC reclaims it once the copy completes.
        mSurfaceBitmap = null;
    }

    // ---------------------------------------------------------------------
    // Frame grabbing (main thread)
    // ---------------------------------------------------------------------

    private final Runnable mTick = new Runnable() {
        @Override
        public void run() {
            if (mStopped) return;
            if (mFrameInFlight) return; // The copy/encode callback schedules the next tick.
            if (mPaused) {
                scheduleNext(mFrameIntervalMs);
                return;
            }
            View view = CaptureSurface.get();
            if (view instanceof SurfaceView && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                captureSurfaceView((SurfaceView) view);
            } else if (view instanceof TextureView) {
                captureTextureView((TextureView) view);
            } else {
                // The game view is not ready (activity re-creation, surface
                // teardown); retry at the frame cadence instead of spinning.
                scheduleNext(mFrameIntervalMs);
            }
        }
    };

    private void scheduleNext(long extraDelayMs) {
        if (mStopped) return;
        mGrabHandler.removeCallbacks(mTick);
        long elapsed = SystemClock.uptimeMillis() - mLastCaptureAt;
        long wait = Math.max(extraDelayMs, mFrameIntervalMs - elapsed);
        mGrabHandler.postDelayed(mTick, Math.max(0L, wait));
    }

    /**
     * The encoder frame is at most {@code mOutputWidth x mOutputHeight}; copying
     * the game surface at that resolution keeps the per-frame readback cheap.
     * The source aspect ratio is preserved, the final letterboxing happens when
     * the frame is drawn.
     */
    private int[] scaledCaptureSize(int sourceWidth, int sourceHeight) {
        if (sourceWidth <= 0 || sourceHeight <= 0) return new int[]{2, 2};
        float scale = Math.min(mOutputWidth / (float) sourceWidth,
                mOutputHeight / (float) sourceHeight);
        if (scale >= 1f) return new int[]{sourceWidth, sourceHeight};
        return new int[]{
                Math.max(2, Math.round(sourceWidth * scale)),
                Math.max(2, Math.round(sourceHeight * scale))
        };
    }

    @RequiresApi(Build.VERSION_CODES.N)
    private void captureSurfaceView(SurfaceView view) {
        int width = view.getWidth();
        int height = view.getHeight();
        if (width <= 0 || height <= 0 || !view.isAttachedToWindow()) {
            scheduleNext(mFrameIntervalMs);
            return;
        }
        Surface surface = view.getHolder() == null ? null : view.getHolder().getSurface();
        if (surface == null || !surface.isValid()) {
            scheduleNext(mFrameIntervalMs);
            return;
        }

        Bitmap bitmap = mSurfaceBitmap;
        int[] captureSize = scaledCaptureSize(width, height);
        if (bitmap == null || bitmap.getWidth() != captureSize[0] || bitmap.getHeight() != captureSize[1]) {
            if (bitmap != null && !bitmap.isRecycled()) bitmap.recycle();
            bitmap = Bitmap.createBitmap(captureSize[0], captureSize[1], Bitmap.Config.ARGB_8888);
            mSurfaceBitmap = bitmap;
        }

        mFrameInFlight = true;
        mLastCaptureAt = SystemClock.uptimeMillis();
        final Bitmap frame = bitmap;
        try {
            PixelCopy.request(view, frame, result -> {
                if (mStopped) {
                    mFrameInFlight = false;
                    recycleIfTemporary(frame);
                    return;
                }
                if (result == PixelCopy.SUCCESS) {
                    submitFrame(frame);
                } else {
                    mFrameInFlight = false;
                    scheduleNext(mFrameIntervalMs);
                }
            }, mGrabHandler);
        } catch (Throwable t) {
            Log.w(TAG, "PixelCopy could not capture the game surface", t);
            mFrameInFlight = false;
            scheduleNext(mFrameIntervalMs);
        }
    }

    private void captureTextureView(TextureView view) {
        int width = view.getWidth();
        int height = view.getHeight();
        if (width <= 0 || height <= 0 || !view.isAvailable()) {
            scheduleNext(mFrameIntervalMs);
            return;
        }
        Bitmap bitmap = null;
        int[] captureSize = scaledCaptureSize(width, height);
        try {
            bitmap = view.getBitmap(captureSize[0], captureSize[1]);
        } catch (Throwable t) {
            Log.w(TAG, "TextureView.getBitmap() failed", t);
        }
        if (bitmap == null) {
            scheduleNext(mFrameIntervalMs);
            return;
        }
        mFrameInFlight = true;
        mLastCaptureAt = SystemClock.uptimeMillis();
        submitFrame(bitmap);
    }

    /** Hands a grabbed frame to the encoder thread; recycles it afterwards. */
    private void submitFrame(Bitmap bitmap) {
        final Handler encodeHandler = mEncodeHandler;
        if (encodeHandler == null || mStopped) {
            recycleIfTemporary(bitmap);
            mFrameInFlight = false;
            return;
        }
        encodeHandler.post(() -> {
            try {
                if (!mPaused && !mStopped) encodeFrame(bitmap);
            } catch (Throwable t) {
                Log.w(TAG, "Dropping a frame", t);
            } finally {
                recycleIfTemporary(bitmap);
                mGrabHandler.post(() -> {
                    mFrameInFlight = false;
                    scheduleNext(0L);
                });
            }
        });
    }

    private void recycleIfTemporary(Bitmap bitmap) {
        if (bitmap != null && bitmap != mSurfaceBitmap && !bitmap.isRecycled()) {
            bitmap.recycle();
        }
    }

    // ---------------------------------------------------------------------
    // Encoding (encoder thread)
    // ---------------------------------------------------------------------

    private void setupEgl() {
        try {
            mEglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            if (mEglDisplay == EGL14.EGL_NO_DISPLAY) {
                throw new IllegalStateException("eglGetDisplay failed");
            }
            int[] version = new int[2];
            if (!EGL14.eglInitialize(mEglDisplay, version, 0, version, 1)) {
                throw new IllegalStateException("eglInitialize failed");
            }

            EGLConfig config = chooseConfig();
            if (config == null) throw new IllegalStateException("No EGL config");

            int[] contextAttributes = {
                    EGL14.EGL_CONTEXT_CLIENT_VERSION, 2,
                    EGL14.EGL_NONE
            };
            mEglContext = EGL14.eglCreateContext(mEglDisplay, config,
                    EGL14.EGL_NO_CONTEXT, contextAttributes, 0);
            if (mEglContext == null || mEglContext == EGL14.EGL_NO_CONTEXT) {
                throw new IllegalStateException("eglCreateContext failed");
            }

            int[] surfaceAttributes = {EGL14.EGL_NONE};
            mEglSurface = EGL14.eglCreateWindowSurface(mEglDisplay, config,
                    mEncoderSurface, surfaceAttributes, 0);
            if (mEglSurface == null || mEglSurface == EGL14.EGL_NO_SURFACE) {
                throw new IllegalStateException("eglCreateWindowSurface failed");
            }

            if (!EGL14.eglMakeCurrent(mEglDisplay, mEglSurface, mEglSurface, mEglContext)) {
                throw new IllegalStateException("eglMakeCurrent failed");
            }
            EGL14.eglSwapInterval(mEglDisplay, 0);

            buildProgram();
            Log.i(TAG, "Clean game-surface recording ready ("
                    + mOutputWidth + "x" + mOutputHeight + " @ " + mFrameRate + "fps)");
        } catch (Throwable t) {
            Log.e(TAG, "Clean capture is unavailable on this device", t);
            releaseEgl();
        }
    }

    private EGLConfig chooseConfig() {
        int[] base = {
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_NONE
        };
        int[] recordable = {
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL_RECORDABLE_ANDROID, 1,
                EGL14.EGL_NONE
        };
        EGLConfig[] configs = new EGLConfig[1];
        int[] count = new int[1];
        if (EGL14.eglChooseConfig(mEglDisplay, recordable, 0,
                configs, 0, 1, count, 0) && count[0] > 0) {
            return configs[0];
        }
        if (EGL14.eglChooseConfig(mEglDisplay, base, 0,
                configs, 0, 1, count, 0) && count[0] > 0) {
            return configs[0];
        }
        return null;
    }

    private void buildProgram() {
        int vertex = compileShader(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER);
        int fragment = compileShader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER);
        int program = GLES20.glCreateProgram();
        GLES20.glAttachShader(program, vertex);
        GLES20.glAttachShader(program, fragment);
        GLES20.glLinkProgram(program);
        int[] linked = new int[1];
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linked, 0);
        GLES20.glDeleteShader(vertex);
        GLES20.glDeleteShader(fragment);
        if (linked[0] != GLES20.GL_TRUE) {
            int[] logLength = new int[1];
            GLES20.glGetProgramiv(program, GLES20.GL_INFO_LOG_LENGTH, logLength, 0);
            String log = logLength[0] > 1 ? GLES20.glGetProgramInfoLog(program) : "";
            GLES20.glDeleteProgram(program);
            throw new IllegalStateException("Program link failed: " + log);
        }
        mProgram = program;
        mPositionHandle = GLES20.glGetAttribLocation(program, "aPosition");
        mTexCoordHandle = GLES20.glGetAttribLocation(program, "aTexCoord");
        mTextureHandle = GLES20.glGetUniformLocation(program, "uTexture");

        int[] textures = new int[1];
        GLES20.glGenTextures(1, textures, 0);
        mTexture = textures[0];
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mTexture);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,
                GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);

        ByteBuffer buffer = ByteBuffer.allocateDirect(QUAD.length * 4)
                .order(ByteOrder.nativeOrder());
        mVertexBuffer = buffer.asFloatBuffer();
        mVertexBuffer.put(QUAD).position(0);
    }

    private static int compileShader(int type, String source) {
        int shader = GLES20.glCreateShader(type);
        GLES20.glShaderSource(shader, source);
        GLES20.glCompileShader(shader);
        int[] compiled = new int[1];
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0);
        if (compiled[0] != GLES20.GL_TRUE) {
            String log = GLES20.glGetShaderInfoLog(shader);
            GLES20.glDeleteShader(shader);
            throw new IllegalStateException("Shader compile failed: " + log);
        }
        return shader;
    }

    private void encodeFrame(Bitmap bitmap) {
        if (mEglDisplay == EGL14.EGL_NO_DISPLAY || mEglSurface == EGL14.EGL_NO_SURFACE) {
            return;
        }
        if (!EGL14.eglMakeCurrent(mEglDisplay, mEglSurface, mEglSurface, mEglContext)) {
            return;
        }

        GLES20.glViewport(0, 0, mOutputWidth, mOutputHeight);
        GLES20.glClearColor(0f, 0f, 0f, 1f);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);

        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mTexture);
        if (bitmap.getWidth() != mTextureWidth || bitmap.getHeight() != mTextureHeight) {
            // Reallocate once per source size; frames after this use texSubImage.
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA,
                    bitmap.getWidth(), bitmap.getHeight(), 0,
                    GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null);
            mTextureWidth = bitmap.getWidth();
            mTextureHeight = bitmap.getHeight();
        }
        GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, bitmap);

        // Fit the surface inside the encoder frame without distorting it; the
        // uncovered bars stay black. The source aspect almost always matches,
        // this only matters for cutouts/insets.
        float scaleX = 1f;
        float scaleY = 1f;
        float sourceAspect = bitmap.getWidth() / (float) Math.max(1, bitmap.getHeight());
        float outputAspect = mOutputWidth / (float) mOutputHeight;
        if (sourceAspect > outputAspect) {
            scaleY = outputAspect / sourceAspect;
        } else {
            scaleX = sourceAspect / outputAspect;
        }
        mVertexBuffer.position(0);
        mVertexBuffer.put(-scaleX); mVertexBuffer.put(scaleY);  mVertexBuffer.put(0f); mVertexBuffer.put(0f);
        mVertexBuffer.put(scaleX);  mVertexBuffer.put(scaleY);  mVertexBuffer.put(1f); mVertexBuffer.put(0f);
        mVertexBuffer.put(-scaleX); mVertexBuffer.put(-scaleY); mVertexBuffer.put(0f); mVertexBuffer.put(1f);
        mVertexBuffer.put(scaleX);  mVertexBuffer.put(-scaleY); mVertexBuffer.put(1f); mVertexBuffer.put(1f);
        mVertexBuffer.position(0);

        GLES20.glUseProgram(mProgram);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, mTexture);
        GLES20.glUniform1i(mTextureHandle, 0);
        GLES20.glEnableVertexAttribArray(mPositionHandle);
        GLES20.glVertexAttribPointer(mPositionHandle, 2, GLES20.GL_FLOAT, false, 16, mVertexBuffer);
        mVertexBuffer.position(2);
        GLES20.glEnableVertexAttribArray(mTexCoordHandle);
        GLES20.glVertexAttribPointer(mTexCoordHandle, 2, GLES20.GL_FLOAT, false, 16, mVertexBuffer);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        GLES20.glDisableVertexAttribArray(mPositionHandle);
        GLES20.glDisableVertexAttribArray(mTexCoordHandle);

        if (EGL14.eglSwapBuffers(mEglDisplay, mEglSurface)) {
            mProducedFrames++;
        }
    }

    private void releaseEgl() {
        if (mEglDisplay != EGL14.EGL_NO_DISPLAY) {
            try {
                EGL14.eglMakeCurrent(mEglDisplay, EGL14.EGL_NO_SURFACE,
                        EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            } catch (Throwable ignored) {
            }
            // Destroying the context frees the program and texture with it.
            mProgram = 0;
            mTexture = 0;
            if (mEglSurface != EGL14.EGL_NO_SURFACE) {
                try {
                    EGL14.eglDestroySurface(mEglDisplay, mEglSurface);
                } catch (Throwable ignored) {
                }
                mEglSurface = EGL14.EGL_NO_SURFACE;
            }
            if (mEglContext != EGL14.EGL_NO_CONTEXT) {
                try {
                    EGL14.eglDestroyContext(mEglDisplay, mEglContext);
                } catch (Throwable ignored) {
                }
                mEglContext = EGL14.EGL_NO_CONTEXT;
            }
            try {
                EGL14.eglTerminate(mEglDisplay);
            } catch (Throwable ignored) {
            }
            mEglDisplay = EGL14.EGL_NO_DISPLAY;
        }
    }
}
