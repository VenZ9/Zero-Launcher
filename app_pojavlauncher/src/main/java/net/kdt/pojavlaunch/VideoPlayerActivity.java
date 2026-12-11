package net.kdt.pojavlaunch;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageButton;
import android.widget.MediaController;
import android.widget.Toast;
import android.widget.VideoView;

import java.io.File;

/**
 * Full-screen, in-app clip player.
 *
 * <p>Only local files are played, so no permissions, no chooser and no
 * dependency on an installed gallery or video app are involved.
 */
public class VideoPlayerActivity extends Activity {
    public static final String EXTRA_VIDEO_PATH = "zero_video_path";

    private VideoView mVideoView;
    private MediaController mController;
    private int mResumePosition;
    private boolean mPrepared;
    private boolean mResumeOnStart;

    public static Intent intentFor(Context context, File file) {
        return new Intent(context, VideoPlayerActivity.class)
                .putExtra(EXTRA_VIDEO_PATH, file.getAbsolutePath());
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setImmersive();
        setContentView(R.layout.activity_video_player);

        mVideoView = findViewById(R.id.video_surface);
        ImageButton back = findViewById(R.id.video_back);
        if (back != null) back.setOnClickListener(v -> finish());

        String path = getIntent() == null ? null : getIntent().getStringExtra(EXTRA_VIDEO_PATH);
        if (path == null || !new File(path).isFile()) {
            Toast.makeText(this, R.string.zero_video_error, Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        mController = new MediaController(this);
        mController.setAnchorView(mVideoView);
        mVideoView.setMediaController(mController);
        mVideoView.setOnPreparedListener(mp -> {
            mPrepared = true;
            if (mResumeOnStart && mResumePosition > 0) mVideoView.seekTo(mResumePosition);
            mVideoView.start();
            if (mController != null) mController.show(0);
        });
        mVideoView.setOnErrorListener((mp, what, extra) -> {
            Toast.makeText(this, R.string.zero_video_error, Toast.LENGTH_SHORT).show();
            return true;
        });
        mVideoView.setOnCompletionListener(mp -> {
            if (mController != null) mController.show(0);
        });
        mVideoView.setVideoPath(path);
        mVideoView.requestFocus();
    }

    @Override
    protected void onPause() {
        if (mVideoView != null) {
            mResumePosition = mVideoView.getCurrentPosition();
            mResumeOnStart = mVideoView.isPlaying();
            mVideoView.pause();
        }
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // First resume happens before the media is prepared, so only continue
        // playback when the player is actually ready.
        if (mPrepared && mResumeOnStart && mVideoView != null) {
            mVideoView.seekTo(mResumePosition);
            mVideoView.start();
        }
    }

    @Override
    protected void onDestroy() {
        if (mVideoView != null) {
            mVideoView.stopPlayback();
        }
        super.onDestroy();
    }

    private void setImmersive() {
        View decor = getWindow().getDecorView();
        decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }
}
