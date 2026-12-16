package net.kdt.pojavlaunch.ui;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

import androidx.annotation.Keep;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import net.kdt.pojavlaunch.R;
import net.kdt.pojavlaunch.utils.animation.MotionSpeed;

/**
 * Isometric 3D voxel showcase view for the Zero Launcher X Hero card.
 *
 * Renders floating purple/violet and dark obsidian isometric voxel cubes
 * with fine wireframe face subdivisions over an isometric base plane and
 * subtle purple radial glow, driven by a slow 10-second ObjectAnimator loop.
 */
public class ZeroVoxelBackgroundView extends View {

    private static final long ANIM_DURATION_MS = 10_000L;

    // Unit cube vertices in model space (+Y up)
    private static final float[] CUBE_VX = {-1f, 1f, 1f, -1f, -1f, 1f, 1f, -1f};
    private static final float[] CUBE_VY = {-1f, -1f, 1f, 1f, -1f, -1f, 1f, 1f};
    private static final float[] CUBE_VZ = {-1f, -1f, -1f, -1f, 1f, 1f, 1f, 1f};

    // Outward clockwise winding in screen coordinates (sx = +x, sy = -y)
    private static final int[][] FACES = {
            {3, 2, 6, 7}, // 0: +Y top
            {0, 4, 5, 1}, // 1: -Y bottom
            {3, 7, 4, 0}, // 2: -X left
            {6, 2, 1, 5}, // 3: +X right
            {7, 6, 5, 4}, // 4: +Z front
            {2, 3, 0, 1}  // 5: -Z back
    };

    private static final class VoxelCube {
        final float normX;
        final float normY;
        final float radiusFraction;
        final float depth;
        final float baseYawRad;
        final float yawAmpRad;
        final float basePitchRad;
        final float bobDp;
        final float phaseOffsetRad;
        final int topColor;
        final int litColor;
        final int shadowColor;
        final int gridColor;
        final int gridSteps;

        VoxelCube(float normX, float normY, float radiusFraction, float depth,
                  float baseYawDeg, float yawAmpDeg, float basePitchDeg,
                  float bobDp, float phaseOffsetDeg,
                  int topColor, int litColor, int shadowColor, int gridColor, int gridSteps) {
            this.normX = normX;
            this.normY = normY;
            this.radiusFraction = radiusFraction;
            this.depth = depth;
            this.baseYawRad = (float) Math.toRadians(baseYawDeg);
            this.yawAmpRad = (float) Math.toRadians(yawAmpDeg);
            this.basePitchRad = (float) Math.toRadians(basePitchDeg);
            this.bobDp = bobDp;
            this.phaseOffsetRad = (float) Math.toRadians(phaseOffsetDeg);
            this.topColor = topColor;
            this.litColor = litColor;
            this.shadowColor = shadowColor;
            this.gridColor = gridColor;
            this.gridSteps = gridSteps;
        }
    }

    // Back-to-front layered composition matching the Zero Hero prototype
    private final VoxelCube[] mCubes = new VoxelCube[]{
            // 1. Large primary glowing purple translucent cube
            new VoxelCube(0.58f, 0.49f, 0.255f, 0.25f, 34f, 6f, 26f, 5f, 0f,
                    0xCCA78BFA, 0xB87C3AED, 0xA85B21B6, 0x45EDE9FE, 6),
            // 2. Medium dark charcoal wireframe cube floating on the left
            new VoxelCube(0.28f, 0.38f, 0.125f, 0.42f, 26f, 8f, 24f, 6.5f, 110f,
                    0xF0242429, 0xF018181D, 0xF0101014, 0x38A1A1AA, 5),
            // 3. Smaller bright light-violet cube overlapping front-top of the large cube
            new VoxelCube(0.55f, 0.35f, 0.088f, 0.56f, 36f, 7f, 25f, 7f, 210f,
                    0xDCE0D4FF, 0xCCA78BFA, 0xBA7C3AED, 0x55FFFFFF, 4),
            // 4. Tiny foreground purple cube near bottom-right edge
            new VoxelCube(0.71f, 0.87f, 0.056f, 0.72f, 30f, 9f, 28f, 4.5f, 305f,
                    0xE6C4B5FD, 0xDC8B5CF6, 0xCC6D28D9, 0x48FFFFFF, 3)
    };

    private final Paint mGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mPlanePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mGridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mEdgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path mFacePath = new Path();
    private final Path mPlanePath = new Path();
    private final float[] mProjX = new float[8];
    private final float[] mProjY = new float[8];
    private final float[] mProjZ = new float[8];

    private float mDensity = 1f;
    private int mAccentColor = 0xFF7C3AED;
    private int mAccentLight = 0xFFA78BFA;
    private float mAnimPhase = 0f;
    private float mParallaxDx = 0f;
    private float mParallaxDy = 0f;
    private int mLastW = 0;
    private int mLastH = 0;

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
        mAccentLight = ContextCompat.getColor(context, R.color.zero_accent_light);

        mFillPaint.setStyle(Paint.Style.FILL);
        mPlanePaint.setStyle(Paint.Style.STROKE);
        mPlanePaint.setStrokeWidth(1.1f * mDensity);
        mPlanePaint.setColor(0x385B4B8A);

        mGridPaint.setStyle(Paint.Style.STROKE);
        mGridPaint.setStrokeWidth(0.75f * mDensity);

        mEdgePaint.setStyle(Paint.Style.STROKE);
        mEdgePaint.setStrokeWidth(1.0f * mDensity);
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
            mAnimator.setDuration(Math.max(4000L, MotionSpeed.scale(ANIM_DURATION_MS)));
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
        if (getVisibility() == VISIBLE && !mPausedByLifecycle) {
            ensureAnimatorStarted();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAnimator();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility == VISIBLE && !mPausedByLifecycle && isAttachedToWindow()) {
            ensureAnimatorStarted();
        } else if (visibility != VISIBLE && mAnimator != null && mAnimator.isStarted()) {
            mAnimator.pause();
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        mLastW = 0;
        mLastH = 0;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        // Soft radial purple ambient glow behind the 3D scene
        if (mLastW != w || mLastH != h) {
            mLastW = w;
            mLastH = h;
            float gx = w * 0.56f;
            float gy = h * 0.46f;
            float gr = Math.max(w, h) * 0.62f;
            int glowCenter = (mAccentColor & 0x00FFFFFF) | 0x48000000;
            int glowMid = (mAccentLight & 0x00FFFFFF) | 0x1A000000;
            int glowEdge = (mAccentColor & 0x00FFFFFF);
            mGlowPaint.setShader(new RadialGradient(
                    gx, gy, gr,
                    new int[]{glowCenter, glowMid, glowEdge},
                    new float[]{0f, 0.48f, 1f},
                    Shader.TileMode.CLAMP));
        }
        canvas.drawRect(0, 0, w, h, mGlowPaint);

        // Tilted isometric base platform outline beneath the cubes
        drawIsometricPlatform(canvas, w, h);

        float baseDim = Math.min(w, h);
        double tauPhase = mAnimPhase * Math.PI * 2.0;

        for (VoxelCube cube : mCubes) {
            double theta = tauPhase + cube.phaseOffsetRad;
            float bobY = (float) Math.sin(theta) * cube.bobDp * mDensity;
            float yaw = cube.baseYawRad + (float) Math.sin(theta) * cube.yawAmpRad;
            float pitch = cube.basePitchRad + (float) Math.cos(theta) * 0.03f;

            float cx = w * cube.normX + mParallaxDx * cube.depth;
            float cy = h * cube.normY + bobY + mParallaxDy * cube.depth;
            float radius = baseDim * cube.radiusFraction;

            drawIsoCube(canvas, cx, cy, radius, yaw, pitch, cube);
        }
    }

    private void drawIsometricPlatform(Canvas canvas, int w, int h) {
        float px = w * 0.54f + mParallaxDx * 0.16f;
        float py = h * 0.66f + mParallaxDy * 0.16f;
        float rx = Math.min(w, h) * 0.72f;
        float ry = rx * 0.44f;

        mPlanePath.reset();
        mPlanePath.moveTo(px, py - ry);
        mPlanePath.lineTo(px + rx, py);
        mPlanePath.lineTo(px, py + ry);
        mPlanePath.lineTo(px - rx, py);
        mPlanePath.close();

        mPlanePaint.setStyle(Paint.Style.FILL);
        mPlanePaint.setColor(0x167C3AED);
        canvas.drawPath(mPlanePath, mPlanePaint);

        mPlanePaint.setStyle(Paint.Style.STROKE);
        mPlanePaint.setColor(0x3D6D28D9);
        canvas.drawPath(mPlanePath, mPlanePaint);
    }

    private void drawIsoCube(Canvas canvas, float cx, float cy, float radius,
                             float yaw, float pitch, VoxelCube cube) {
        float cosY = (float) Math.cos(yaw);
        float sinY = (float) Math.sin(yaw);
        float cosP = (float) Math.cos(pitch);
        float sinP = (float) Math.sin(pitch);

        for (int i = 0; i < 8; i++) {
            float vx = CUBE_VX[i];
            float vy = CUBE_VY[i];
            float vz = CUBE_VZ[i];

            float rx = vx * cosY + vz * sinY;
            float rz = -vx * sinY + vz * cosY;

            float ry = vy * cosP - rz * sinP;
            float fz = vy * sinP + rz * cosP;

            mProjX[i] = cx + rx * radius;
            mProjY[i] = cy - ry * radius;
            mProjZ[i] = fz;
        }

        // Draw back faces slightly dimmer first, then front faces cleanly
        for (int pass = 0; pass < 2; pass++) {
            for (int f = 0; f < FACES.length; f++) {
                int[] face = FACES[f];
                int i0 = face[0];
                int i1 = face[1];
                int i2 = face[2];
                int i3 = face[3];

                float cross = (mProjX[i1] - mProjX[i0]) * (mProjY[i2] - mProjY[i0])
                        - (mProjY[i1] - mProjY[i0]) * (mProjX[i2] - mProjX[i0]);
                boolean frontFacing = cross > 0f;
                if ((pass == 0 && frontFacing) || (pass == 1 && !frontFacing)) continue;

                mFacePath.reset();
                mFacePath.moveTo(mProjX[i0], mProjY[i0]);
                mFacePath.lineTo(mProjX[i1], mProjY[i1]);
                mFacePath.lineTo(mProjX[i2], mProjY[i2]);
                mFacePath.lineTo(mProjX[i3], mProjY[i3]);
                mFacePath.close();

                int faceColor;
                if (f == 0) faceColor = cube.topColor;
                else if (f == 2 || f == 3) faceColor = cube.litColor;
                else faceColor = cube.shadowColor;

                if (!frontFacing) {
                    int a = ((faceColor >>> 24) & 0xFF) / 3;
                    faceColor = (faceColor & 0x00FFFFFF) | (a << 24);
                }

                mFillPaint.setColor(faceColor);
                canvas.drawPath(mFacePath, mFillPaint);

                // Subtle voxel grid subdivisions on front-facing faces
                if (frontFacing && cube.gridSteps > 1) {
                    mGridPaint.setColor(cube.gridColor);
                    for (int s = 1; s < cube.gridSteps; s++) {
                        float t = s / (float) cube.gridSteps;
                        // Lines along u (0->1 / 3->2)
                        float ux0 = mProjX[i0] + (mProjX[i3] - mProjX[i0]) * t;
                        float uy0 = mProjY[i0] + (mProjY[i3] - mProjY[i0]) * t;
                        float ux1 = mProjX[i1] + (mProjX[i2] - mProjX[i1]) * t;
                        float uy1 = mProjY[i1] + (mProjY[i2] - mProjY[i1]) * t;
                        canvas.drawLine(ux0, uy0, ux1, uy1, mGridPaint);

                        // Lines along v (0->3 / 1->2)
                        float vx0 = mProjX[i0] + (mProjX[i1] - mProjX[i0]) * t;
                        float vy0 = mProjY[i0] + (mProjY[i1] - mProjY[i0]) * t;
                        float vx1 = mProjX[i3] + (mProjX[i2] - mProjX[i3]) * t;
                        float vy1 = mProjY[i3] + (mProjY[i2] - mProjY[i3]) * t;
                        canvas.drawLine(vx0, vy0, vx1, vy1, mGridPaint);
                    }
                }

                if (frontFacing) {
                    mEdgePaint.setColor((cube.gridColor & 0x00FFFFFF) | 0x66000000);
                    canvas.drawPath(mFacePath, mEdgePaint);
                }
            }
        }
    }
}
