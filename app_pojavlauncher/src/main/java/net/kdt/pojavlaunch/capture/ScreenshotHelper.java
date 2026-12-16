package net.kdt.pojavlaunch.capture;

import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;

import androidx.annotation.RequiresApi;

import net.kdt.pojavlaunch.R;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;

/**
 * Grabs one frame of the game surface and saves it as a PNG.
 *
 * <p>SurfaceView uses {@link PixelCopy} (API 24+); TextureView uses
 * {@code getBitmap()} on every supported API. There is intentionally no
 * MediaProjection fallback: SurfaceView + API 21-23 shows the "requires
 * Android 7.0+" message instead of asking for screen-capture consent.
 */
public final class ScreenshotHelper {
    public interface Callback {
        /** Exactly one of the arguments is non-null. Called on the main thread. */
        void onResult(File file, String error);
    }

    private ScreenshotHelper() {}

    public static void capture(Context context, View surface, Callback callback) {
        if (context == null || surface == null) {
            fail(context, callback, R.string.zero_capture_no_surface);
            return;
        }
        if (surface.getWidth() <= 0 || surface.getHeight() <= 0) {
            fail(context, callback, R.string.zero_capture_not_ready);
            return;
        }

        if (surface instanceof TextureView) {
            Bitmap bitmap = null;
            try {
                bitmap = ((TextureView) surface).getBitmap();
            } catch (Throwable ignored) {
            }
            if (bitmap == null) {
                fail(context, callback, R.string.zero_capture_failed);
                return;
            }
            saveAsync(context, bitmap, callback);
            return;
        }

        if (surface instanceof SurfaceView) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
                fail(context, callback, R.string.zero_capture_needs_android7);
                return;
            }
            copySurfaceView(context, (SurfaceView) surface, callback);
            return;
        }

        fail(context, callback, R.string.zero_capture_unsupported);
    }

    @RequiresApi(Build.VERSION_CODES.N)
    private static void copySurfaceView(Context context, SurfaceView surfaceView, Callback callback) {
        Bitmap bitmap;
        try {
            bitmap = Bitmap.createBitmap(surfaceView.getWidth(), surfaceView.getHeight(),
                    Bitmap.Config.ARGB_8888);
        } catch (Throwable t) {
            fail(context, callback, R.string.zero_capture_failed);
            return;
        }

        try {
            PixelCopy.request(surfaceView, bitmap, result -> {
                if (result == PixelCopy.SUCCESS) {
                    saveAsync(context, bitmap, callback);
                } else {
                    bitmap.recycle();
                    fail(context, callback, R.string.zero_capture_failed);
                }
            }, new Handler(Looper.getMainLooper()));
        } catch (Throwable t) {
            bitmap.recycle();
            fail(context, callback, R.string.zero_capture_failed);
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    public static void captureWindow(Context context, android.view.Window window, Callback callback) {
        if (context == null || window == null) {
            fail(context, callback, R.string.zero_capture_no_surface);
            return;
        }
        View decor = window.getDecorView();
        if (decor.getWidth() <= 0 || decor.getHeight() <= 0) {
            fail(context, callback, R.string.zero_capture_not_ready);
            return;
        }
        Bitmap bitmap;
        try {
            bitmap = Bitmap.createBitmap(decor.getWidth(), decor.getHeight(), Bitmap.Config.ARGB_8888);
        } catch (Throwable t) {
            fail(context, callback, R.string.zero_capture_failed);
            return;
        }
        try {
            // Window-level PixelCopy composites the game surface with the
            // Android touch-control overlay in one frame.
            PixelCopy.request(window, bitmap, result -> {
                if (result == PixelCopy.SUCCESS) {
                    saveAsync(context, bitmap, callback);
                } else {
                    bitmap.recycle();
                    fail(context, callback, R.string.zero_capture_failed);
                }
            }, new Handler(Looper.getMainLooper()));
        } catch (Throwable t) {
            bitmap.recycle();
            fail(context, callback, R.string.zero_capture_failed);
        }
    }

    private static void saveAsync(Context context, Bitmap bitmap, Callback callback) {
        final Context app = context.getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());

        new Thread(() -> {
            File saved = null;
            String error = null;
            try {
                File file = CapturePaths.newScreenshot(app);
                try (FileOutputStream out = new FileOutputStream(file)) {
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                        throw new IllegalStateException("PNG encode failed");
                    }
                }
                saved = file;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    publishToGallery(app, file);
                }
            } catch (Throwable t) {
                error = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
            } finally {
                if (!bitmap.isRecycled()) bitmap.recycle();
            }

            final File result = saved;
            final String message = error;
            main.post(() -> callback.onResult(result, result == null
                    ? (message != null ? message : app.getString(R.string.zero_capture_failed))
                    : null));
        }, "zero-screenshot").start();
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private static void publishToGallery(Context context, File file) {
        Uri uri = null;
        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Images.Media.DISPLAY_NAME, file.getName());
            values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
            values.put(MediaStore.Images.Media.RELATIVE_PATH,
                    Environment.DIRECTORY_PICTURES + "/Zero Launcher X");
            values.put(MediaStore.Images.Media.IS_PENDING, 1);

            uri = context.getContentResolver()
                    .insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (uri == null) return;

            try (OutputStream out = context.getContentResolver().openOutputStream(uri)) {
                if (out == null) return;
                try (FileInputStream in = new FileInputStream(file)) {
                    byte[] buffer = new byte[16 * 1024];
                    int read;
                    while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
                }
                out.flush();
            }

            values.clear();
            values.put(MediaStore.Images.Media.IS_PENDING, 0);
            context.getContentResolver().update(uri, values, null, null);
        } catch (Throwable ignored) {
            // Gallery copy is best-effort; the PNG in screenshots/ is the source.
            if (uri != null) {
                try {
                    context.getContentResolver().delete(uri, null, null);
                } catch (Throwable ignoredAgain) {
                }
            }
        }
    }

    private static void fail(Context context, Callback callback, int messageRes) {
        String message = context != null
                ? context.getString(messageRes)
                : "Screenshot unavailable";
        if (callback == null) return;
        new Handler(Looper.getMainLooper()).post(() -> callback.onResult(null, message));
    }
}
