package net.kdt.pojavlaunch.ui;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

import androidx.annotation.Keep;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import net.kdt.pojavlaunch.R;
import net.kdt.pojavlaunch.utils.animation.MotionSpeed;

/**
 * Ambient 3D isometric voxel background for the Zero Launcher Home dashboard.
 *
 * Renders 4 floating obsidian/graphite Minecraft-style voxel cubes with subtle
 * cyan wireframe edge highlights, driven by a 10-second ObjectAnimator loop
 * and smooth depth-layered scroll parallax.
 */
public class ZeroVoxelBackgroundView extends View {

    private static final long ANIM_DURATION_MS = 10_000L;

    private static final int COLOR_FACE_TOP = 0xFF14161A;
    private static final int COLOR_FACE_LIT = 0xFF1B1F27;
    private static final int COLOR_FACE_SHADOW = 0xFF101216;

    // Unit cube vertices in model space (+Y up)
    private static final float[] CUBE_VX = {-1f, 1f, 1f, -1f, -1f, 1f, 1f, -1f};
    private static final float[] CUBE_VY = {-1f, -1f, 1f, 1f, -1f, -1f, 1f, 1f};
    private static final float[] CUBE_VZ = {-1f, -1f, -1f, -1f, 1f, 1f, 1f, 1f};

    // Outward clockwise winding in screen coordinates (sx = +x, sy = -y)
    private static final int[][] FACES = {
            {3, 2, 6, 7}, // +Y top
            {0, 4, 5, 1}, // -Y bottom
            {3, 7, 4, 0}, // -X left
            {6, 2, 1, 5}, // +X right
            {7, 6, 5, 4}, // +Z front
            {2, 3, 0, 1}  // -Z back
    };

    private static final int[] FACE_COLORS = {
            COLOR_FACE_TOP,
            COLOR_FACE_SHADOW,
            COLOR_FACE_LIT,
            COLOR_FACE_LIT,
            COLOR_FACE_SHADOW,
            COLOR_FACE_SHADOW
    };

    private static final class VoxelCube {
        final float normX;
        final float normY;
        final float radiusDp;
        final float depth;
        final float baseYawRad;
        final float yawAmpRad;
        final float basePitchRad;
        final float bobDp;
        final float phaseOffsetRad;
        final int edgeAlpha;
        final int faceAlpha;

        VoxelCube(float normX, float normY, float radiusDp, float depth,
                  float baseYawDeg, float yawAmpDeg, float basePitchDeg,
                  float bobDp, float phaseOffsetDeg, int faceAlpha, int edgeAlpha) {
            this.normX = normX;
            this.normY = normY;
            this.radiusDp = radiusDp;
            this.depth = depth;
            this.baseYawRad = (float) Math.toRadians(baseYawDeg);
            this.yawAmpRad = (float) Math.toRadians(yawAmpDeg);
            this.basePitchRad = (float) Math.toRadians(basePitchDeg);
            this.bobDp = bobDp;
            this.phaseOffsetRad = (float) Math.toRadians(phaseOffsetDeg);
            this.faceAlpha = faceAlpha;
            this.edgeAlpha = edgeAlpha;
        }
    }

    // 4 tasteful cubes framing the showcase + dashboard without crowding cards
    private final VoxelCube[] mCubes = new VoxelCube[]{
            new VoxelCube(0.11f, 0.22f, 32f, 0.18f, 38f, 10f, 32f, 5f, 0f, 200, 34),
            new VoxelCube(0.88f, 0.19f, 44f, 0.30f, -42f, 12f, 34f, 7f, 95f, 220, 44),
            new VoxelCube(0.28f, 0.82f, 50f, 0.44f, 48f, 9f, 30f, 8f, 185f, 235, 50),
            new VoxelCube(0.91f, 0.78f, 36f, 0.58f, -34f, 11f, 35f, 6f, 270f, 245, 56)
    };

    private final Paint mFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mEdgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path mFacePath = new Path();
    private final float[] mProjX = new float[8];
    private final float[] mProjY = new float[8];

    private float mDensity = 1f;
    private int mAccentColor = 0xFF00E5FF;
    private float mAnimPhase = 0f;
    private float mParallaxDx = 0f;
    private float mParallaxDy = 0f;

    @Nullable
    private ObjectAnimator mAnimator;
    private boolean mPausedByLifecycle = false;

    public ZeroVoxelBackgroundView(Context context) {
        super(context);
        init(context);
    }

    public ZeroVoxelBackgroundView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public ZeroVoxelBackgroundView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private void init(Context context) {
        mDensity = context.getResources().getDisplayMetrics().density;
        mAccentColor = ContextCompat.getColor(context, R.color.zero_accent);

        mFillPaint.setStyle(Paint.Style.FILL);

        mEdgePaint.setStyle(Paint.Style.STROKE);
        mEdgePaint.setStrokeWidth(1.1f * mDensity);
        mEdgePaint.setStrokeJoin(Paint.Join.ROUND);
        mEdgePaint.setStrokeCap(Paint.Cap.ROUND);
    }

    @Keep
    public float getAnimPhase() {
        return mAnimPhase;
    }

    @Keep
    public void setAnimPhase(float animPhase) {
        mAnimPhase = animPhase;
        invalidate();
    }

    /**
     * Shifts each floating voxel cube smoothly according to its depth layer.
     */
    public void setParallaxOffset(float dx, float dy) {
        if (mParallaxDx == dx && mParallaxDy == dy) return;
        mParallaxDx = dx;
        mParallaxDy = dy;
        invalidate();
    }

    public void pauseAnimation() {
        mPausedByLifecycle = true;
        if (mAnimator != null && mAnimator.isStarted()) {
            mAnimator.pause();
        }
    }

    public void resumeAnimation() {
        mPausedByLifecycle = false;
        if (!MotionSpeed.isEnabled()) {
            stopAnimator();
            invalidate();
            return;
        }
        ensureAnimatorStarted();
    }

    private void ensureAnimatorStarted() {
        if (!MotionSpeed.isEnabled() || mPausedByLifecycle) return;
        if (mAnimator == null) {
            mAnimator = ObjectAnimator.ofFloat(this, "animPhase", 0f, 1f);
            mAnimator.setDuration(ANIM_DURATION_MS);
            mAnimator.setRepeatCount(ValueAnimator.INFINITE);
            mAnimator.setRepeatMode(ValueAnimator.RESTART);
            mAnimator.setInterpolator(new LinearInterpolator());
            mAnimator.start();
        } else if (mAnimator.isPaused()) {
            mAnimator.resume();
        } else if (!mAnimator.isStarted()) {
            mAnimator.start();
        }
    }

    private void stopAnimator() {
        if (mAnimator != null) {
            mAnimator.cancel();
            mAnimator = null;
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (!mPausedByLifecycle && MotionSpeed.isEnabled()) {
            ensureAnimatorStarted();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAnimator();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float twoPiPhase = (float) (mAnimPhase * Math.PI * 2.0);
        // Asymptotically bounded parallax so long scrolls stay balanced
        float softDx = (float) (48.0 * mDensity * Math.tanh(mParallaxDx / (140.0 * mDensity)));
        float softDy = (float) (40.0 * mDensity * Math.tanh(mParallaxDy / (120.0 * mDensity)));

        for (VoxelCube cube : mCubes) {
            float angle = twoPiPhase + cube.phaseOffsetRad;
            float bobY = (float) Math.sin(angle) * cube.bobDp * mDensity;
            float bobX = (float) Math.cos(angle * 0.5f) * (cube.bobDp * 0.35f) * mDensity;

            float cx = w * cube.normX + bobX + softDx * cube.depth;
            float cy = h * cube.normY + bobY + softDy * cube.depth;

            float yaw = cube.baseYawRad + (float) Math.sin(angle) * cube.yawAmpRad;
            float pitch = cube.basePitchRad + (float) Math.cos(angle) * 0.045f;
            float radius = cube.radiusDp * mDensity;

            drawIsometricCube(canvas, cx, cy, radius, yaw, pitch, cube.faceAlpha, cube.edgeAlpha);
        }
    }

    private void drawIsometricCube(Canvas canvas, float cx, float cy, float radius,
                                   float yaw, float pitch, int faceAlpha, int edgeAlpha) {
        float cosY = (float) Math.cos(yaw);
        float sinY = (float) Math.sin(yaw);
        float cosX = (float) Math.cos(pitch);
        float sinX = (float) Math.sin(pitch);

        for (int i = 0; i < 8; i++) {
            float x = CUBE_VX[i] * radius;
            float y = CUBE_VY[i] * radius;
            float z = CUBE_VZ[i] * radius;

            // Rotate around Y (yaw)
            float x1 = x * cosY + z * sinY;
            float z1 = -x * sinY + z * cosY;

            // Rotate around X (isometric pitch)
            float y2 = y * cosX - z1 * sinX;

            mProjX[i] = cx + x1;
            mProjY[i] = cy - y2;
        }

        int edgeColor = (mAccentColor & 0x00FFFFFF) | (edgeAlpha << 24);
        mEdgePaint.setColor(edgeColor);

        for (int f = 0; f < FACES.length; f++) {
            int[] idx = FACES[f];
            float x0 = mProjX[idx[0]], y0 = mProjY[idx[0]];
            float x1 = mProjX[idx[1]], y1 = mProjY[idx[1]];
            float x2 = mProjX[idx[2]], y2 = mProjY[idx[2]];
            float x3 = mProjX[idx[3]], y3 = mProjY[idx[3]];

            // Back-face cull in screen space (positive winding = facing viewer)
            float cross = (x1 - x0) * (y2 - y0) - (y1 - y0) * (x2 - x0);
            if (cross <= 0f) continue;

            mFacePath.reset();
            mFacePath.moveTo(x0, y0);
            mFacePath.lineTo(x1, y1);
            mFacePath.lineTo(x2, y2);
            mFacePath.lineTo(x3, y3);
            mFacePath.close();

            int fillColor = (FACE_COLORS[f] & 0x00FFFFFF) | (faceAlpha << 24);
            mFillPaint.setColor(fillColor);
            canvas.drawPath(mFacePath, mFillPaint);
            canvas.drawPath(mFacePath, mEdgePaint);
        }
    }
}
