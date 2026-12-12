package net.kdt.pojavlaunch.capture;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;

import net.kdt.pojavlaunch.R;

import java.io.File;

/**
 * Foreground {@code mediaProjection} service that owns the recording pipeline.
 *
 * <p>v1 is video only: the service never requests microphone or audio playback
 * capture, so its foreground type is just {@code mediaProjection}.
 */
public class ScreenCaptureService extends Service {
    public static final String ACTION_START = "net.kdt.pojavlaunch.capture.action.START";
    public static final String ACTION_STOP = "net.kdt.pojavlaunch.capture.action.STOP";
    public static final String ACTION_PAUSE = "net.kdt.pojavlaunch.capture.action.PAUSE";
    public static final String ACTION_RESUME = "net.kdt.pojavlaunch.capture.action.RESUME";
    public static final String EXTRA_RESULT_CODE = "result_code";
    public static final String EXTRA_RESULT_DATA = "result_data";

    private static final String TAG = "ZeroCapture";
    private static final String CHANNEL_ID = "zero_recording";
    private static final int NOTIFICATION_ID = 41;

    private static volatile boolean sRecording;
    private static volatile boolean sPaused;
    private static volatile boolean sClean;
    private static volatile long sStartedAt;
    private static volatile long sPausedAt;
    private static volatile long sPausedTotal;

    public static boolean isRecording() {
        return sRecording;
    }

    /**
     * True when the encoder receives only the game view, so the launcher UI
     * (touch controls, HUD, recording pill) is not part of the MP4. In this
     * mode the controls must stay visible to the player.
     */
    public static boolean isCleanRecording() {
        return sRecording && sClean;
    }

    public static boolean isPaused() {
        return sPaused;
    }

    /** Elapsed recording time, excluding the time spent paused. */
    public static long getElapsedMs() {
        long startedAt = sStartedAt;
        if (!sRecording || startedAt <= 0L) return 0L;
        long now = SystemClock.elapsedRealtime();
        long paused = sPausedTotal;
        if (sPaused && sPausedAt > 0L) paused += Math.max(0L, now - sPausedAt);
        return Math.max(0L, now - startedAt - paused);
    }

    public static void start(Context context, int resultCode, Intent data) {
        Intent intent = new Intent(context, ScreenCaptureService.class)
                .setAction(ACTION_START)
                .putExtra(EXTRA_RESULT_CODE, resultCode);
        if (data != null) intent.putExtra(EXTRA_RESULT_DATA, data);
        ContextCompat.startForegroundService(context, intent);
    }

    public static void stop(Context context) {
        context.startService(new Intent(context, ScreenCaptureService.class)
                .setAction(ACTION_STOP));
    }

    public static void pause(Context context) {
        if (!sRecording || sPaused) return;
        context.startService(new Intent(context, ScreenCaptureService.class)
                .setAction(ACTION_PAUSE));
    }

    public static void resume(Context context) {
        if (!sRecording || !sPaused) return;
        context.startService(new Intent(context, ScreenCaptureService.class)
                .setAction(ACTION_RESUME));
    }

    public static void togglePause(Context context) {
        if (sPaused) resume(context);
        else pause(context);
    }

    private ScreenRecorder recorder;
    private MediaProjection projection;
    private MediaProjection.Callback projectionCallback;
    private boolean stopping;

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopRecording(true);
        } else if (ACTION_PAUSE.equals(action)) {
            pauseRecording();
        } else if (ACTION_RESUME.equals(action)) {
            resumeRecording();
        } else if (ACTION_START.equals(action)) {
            startRecording(intent);
        }
        return START_NOT_STICKY;
    }

    private void startRecording(Intent intent) {
        if (sRecording) return;

        int resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED);
        Intent resultData = intent.getParcelableExtra(EXTRA_RESULT_DATA);
        if (resultCode != Activity.RESULT_OK || resultData == null) {
            toast(getString(R.string.zero_capture_permission_denied));
            stopSelf();
            return;
        }

        // Android 14 requires the FGS with the mediaProjection type to be live
        // *before* the projection token is redeemed.
        goForeground();

        if (!CapturePaths.hasRoomForRecording(this)) {
            toast(getString(R.string.zero_capture_no_space));
            shutdownForeground();
            return;
        }

        RecordingPlan plan = RecordingPlan.create(getResources().getDisplayMetrics());
        if (plan == null) {
            toast(getString(R.string.zero_capture_unsupported));
            shutdownForeground();
            return;
        }

        try {
            MediaProjectionManager manager =
                    (MediaProjectionManager) getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            if (manager == null) throw new IllegalStateException("No MediaProjectionManager");

            projection = manager.getMediaProjection(resultCode, resultData);
            if (projection == null) throw new IllegalStateException("Projection not granted");

            projectionCallback = new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    // The user (or the system) revoked capture from the status bar.
                    stopRecording(false);
                }
            };
            projection.registerCallback(projectionCallback, new Handler(Looper.getMainLooper()));

            recorder = new ScreenRecorder(projection, plan, CapturePaths.newRecording(this));
            recorder.start();
            final ScreenRecorder startedRecorder = recorder;
            sClean = recorder.isClean();
            sRecording = true;
            sPaused = false;
            sStartedAt = SystemClock.elapsedRealtime();
            sPausedAt = 0L;
            sPausedTotal = 0L;
            toast(getString(R.string.zero_capture_started));
            scheduleCleanVerification(startedRecorder);
        } catch (Throwable t) {
            android.util.Log.e(TAG, "Unable to start recording", t);
            toast(getString(R.string.zero_capture_start_failed));
            stopRecording(false);
        }
    }

    /**
     * Clean capture is set up asynchronously on the encoder thread. If it has
     * not presented a frame after a short grace period, drop to display
     * mirroring so the user still gets a usable recording.
     */
    private void scheduleCleanVerification(final ScreenRecorder startedRecorder) {
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (!sRecording || recorder != startedRecorder || !sClean) return;
            if (!startedRecorder.ensureCleanStarted()) {
                sClean = false;
            }
        }, 2000L);
    }

    private void pauseRecording() {
        if (!sRecording || sPaused) return;
        sPaused = true;
        sPausedAt = SystemClock.elapsedRealtime();
        if (recorder != null) recorder.pause();
        updateNotification();
    }

    private void resumeRecording() {
        if (!sRecording || !sPaused) return;
        long now = SystemClock.elapsedRealtime();
        if (sPausedAt > 0L) sPausedTotal += Math.max(0L, now - sPausedAt);
        sPausedAt = 0L;
        sPaused = false;
        if (recorder != null) recorder.resume();
        updateNotification();
    }

    private void stopRecording(boolean fromUser) {
        if (stopping) return;
        stopping = true;

        final ScreenRecorder active = recorder;
        final MediaProjection activeProjection = projection;
        final MediaProjection.Callback activeCallback = projectionCallback;
        recorder = null;
        projection = null;
        projectionCallback = null;

        final boolean wasRecording = sRecording;
        final boolean wasPaused = sPaused;
        sRecording = false;
        sPaused = false;
        sClean = false;
        sPausedAt = 0L;
        sPausedTotal = 0L;
        sStartedAt = 0L;

        // Finalising the muxer joins the drain thread, so keep it off the main thread.
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            File saved = null;
            if (active != null) {
                if (wasPaused) active.resume();
                saved = active.stop();
            }

            if (activeProjection != null) {
                if (activeCallback != null) {
                    try {
                        activeProjection.unregisterCallback(activeCallback);
                    } catch (Throwable ignored) {
                    }
                }
                try {
                    activeProjection.stop();
                } catch (Throwable ignored) {
                }
            }

            final File result = saved;
            main.post(() -> {
                if (result != null) {
                    toast(getString(R.string.zero_capture_saved, result.getName()));
                } else if (fromUser || wasRecording) {
                    toast(getString(R.string.zero_capture_failed));
                }
                shutdownForeground();
            });
        }, "zero-rec-finish").start();
    }

    private void shutdownForeground() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
        stopping = false;
        stopSelf();
    }

    private void goForeground() {
        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                : 0;
        ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(), type);
    }

    private void updateNotification() {
        NotificationManager manager =
                (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager != null) manager.notify(NOTIFICATION_ID, buildNotification());
    }

    private Notification buildNotification() {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;

        Intent stopIntent = new Intent(this, ScreenCaptureService.class).setAction(ACTION_STOP);
        PendingIntent stop = PendingIntent.getService(this, 1, stopIntent, flags);

        Intent pauseIntent = new Intent(this, ScreenCaptureService.class)
                .setAction(sPaused ? ACTION_RESUME : ACTION_PAUSE);
        PendingIntent pause = PendingIntent.getService(this, 2, pauseIntent, flags);

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_zero_recordings)
                .setContentTitle(getString(sPaused
                        ? R.string.zero_capture_notif_title_paused
                        : R.string.zero_capture_notif_title))
                .setContentText(getString(sPaused
                        ? R.string.zero_capture_notif_text_paused
                        : R.string.zero_capture_notif_text))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .addAction(0, getString(sPaused
                        ? R.string.zero_capture_resume
                        : R.string.zero_capture_pause), pause)
                .addAction(0, getString(R.string.zero_capture_stop), stop)
                .build();
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager manager =
                (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return;
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                getString(R.string.zero_capture_notif_channel),
                NotificationManager.IMPORTANCE_LOW);
        channel.setShowBadge(false);
        manager.createNotificationChannel(channel);
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        if (recorder != null || sRecording) stopRecording(false);
        super.onDestroy();
    }
}
