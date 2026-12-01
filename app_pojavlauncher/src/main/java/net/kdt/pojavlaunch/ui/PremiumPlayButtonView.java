package net.kdt.pojavlaunch.ui;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;

import net.kdt.pojavlaunch.progresskeeper.ProgressKeeper;
import net.kdt.pojavlaunch.progresskeeper.TaskCountListener;

/**
 * Primary PLAY / LAUNCH button with purple/violet gradient, pulsing elevation glow,
 * idle sheen, and launch particle burst.
 */
public class PremiumPlayButtonView extends FrameLayout implements TaskCountListener {

    private static final int PARTICLE_COUNT = 14;
    private static final long FAILSAFE_MS = 12000L;

    private final Paint mBasePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mSheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mWavePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mParticlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path mRoundPath = new Path();
    private final RectF mRect = new RectF();

    private LinearGradient mPurpleGradient;
    private LinearGradient mSheenGradient;
    private LinearGradient mWaveGradient;
    private int mAccentColor;
    private int mAccentLight;
    private int mAccentDark;

    private ValueAnimator mIdleAnimator;
    private ValueAnimator mLaunchAnimator;
    private ObjectAnimator mGlowPulseAnimator;
    private float mIdleFraction = 0f;
    private float mLaunchFraction = 0f;
    private boolean mLaunching;
    private boolean mExplicitLaunch;
    private boolean mStopMode;
    private boolean mAnimationsAllowed = true;

    private final float[] mPX = new float[PARTICLE_COUNT];
    private final float[] mPY = new float[PARTICLE_COUNT];
    private final float[] mVX = new float[PARTICLE_COUNT];
    private final float[] mVY = new float[PARTICLE_COUNT];
    private final int[] mPLife = new int[PARTICLE_COUNT];

    private final Runnable mFailsafeReset = () -> {
        mExplicitLaunch = false;
        if (ProgressKeeper.getTaskCount() == 0) setLaunching(false);
    };

    private final net.kdt.pojavlaunch.launch.LaunchTracker.PhaseListener mLaunchPhaseListener =
            phase -> post(() -> {
                if (phase == net.kdt.pojavlaunch.launch.LaunchTracker.Phase.STARTING) {
                    completeLaunch();
                } else if (phase == net.kdt.pojavlaunch.launch.LaunchTracker.Phase.FAILED
                        || phase == net.kdt.pojavlaunch.launch.LaunchTracker.Phase.IDLE) {
                    if (mExplicitLaunch) reset();
                }
            });

    public PremiumPlayButtonView(@NonNull Context context) {
        this(context, null);
    }

    public PremiumPlayButtonView(@NonNull Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public PremiumPlayButtonView(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setWillNotDraw(false);
        setClickable(true);
        setFocusable(true);
        mAccentColor = ContextCompat.getColor(context, net.kdt.pojavlaunch.R.color.zero_accent);
        mAccentLight = ContextCompat.getColor(context, net.kdt.pojavlaunch.R.color.zero_accent_light);
        mAccentDark = ContextCompat.getColor(context, net.kdt.pojavlaunch.R.color.zero_accent_dark);
        if (getBackground() instanceof ColorDrawable) {
            mAccentColor = ((ColorDrawable) getBackground()).getColor();
            setBackground(null);
        }
        mBasePaint.setStyle(Paint.Style.FILL);
        mStrokePaint.setStyle(Paint.Style.STROKE);
        mStrokePaint.setStrokeWidth(dp(1.2f));
        mParticlePaint.setStyle(Paint.Style.FILL);
        setLayerType(View.LAYER_TYPE_HARDWARE, null);

        setElevation(dp(8f));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            setOutlineAmbientShadowColor(mAccentColor);
            setOutlineSpotShadowColor(mAccentLight);
        }
    }

    private int resolveBaseColor() {
        ColorStateList tint = ViewCompat.getBackgroundTintList(this);
        if (tint != null) {
            return tint.getColorForState(getDrawableState(), tint.getDefaultColor());
        }
        return mAccentColor;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        float radius = dp(18f);
        mRect.set(0.5f, 0.5f, w - 0.5f, h - 0.5f);
        mRoundPath.reset();
        mRoundPath.addRoundRect(mRect, radius, radius, Path.Direction.CW);

        mPurpleGradient = new LinearGradient(0, 0, w, h,
                new int[]{0xFF8B5CF6, mAccentColor, mAccentDark},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        mSheenGradient = new LinearGradient(0, 0, w * 0.32f, h,
                new int[]{0x00FFFFFF, 0x45FFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        mWaveGradient = new LinearGradient(0, 0, Math.max(1, w), 0,
                new int[]{0x00FFFFFF, 0x55FFFFFF, 0x99FFFFFF, 0x55FFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.28f, 0.5f, 0.72f, 1f}, Shader.TileMode.CLAMP);
        mSheenPaint.setShader(mSheenGradient);
        mWavePaint.setShader(mWaveGradient);
    }

    public void beginLaunch() {
        mExplicitLaunch = true;
        setLaunching(true);
        spawnParticles();
        animate().cancel();
        animate().scaleX(0.965f).scaleY(0.92f).setDuration(80)
                .withEndAction(() -> animate().scaleX(1.03f).scaleY(1.04f)
                        .setDuration(180)
                        .setInterpolator(new AccelerateDecelerateInterpolator())
                        .withEndAction(() -> animate().scaleX(1f).scaleY(1f)
                                .setDuration(120).start())
                        .start())
                .start();
        removeCallbacks(mFailsafeReset);
        postDelayed(() -> {
            if (mExplicitLaunch) setStopMode(true);
        }, 360);
        postDelayed(mFailsafeReset, FAILSAFE_MS);
    }

    public void reset() {
        mExplicitLaunch = false;
        setStopMode(false);
        setLaunching(false);
    }

    public boolean isStopMode() { return mStopMode; }

    public void cancelPendingLaunch() {
        net.kdt.pojavlaunch.utils.DownloadControl.requestCancel(com.kdt.mcgui.ProgressLayout.DOWNLOAD_MINECRAFT);
        net.kdt.pojavlaunch.utils.DownloadControl.requestCancel(com.kdt.mcgui.ProgressLayout.UNPACK_RUNTIME);
        net.kdt.pojavlaunch.utils.DownloadControl.requestCancel(com.kdt.mcgui.ProgressLayout.INSTALL_MODPACK);
        net.kdt.pojavlaunch.launch.LaunchTracker.idle();
        reset();
    }

    private void setStopMode(boolean stop) {
        if (mStopMode == stop) return;
        mStopMode = stop;
        if (getChildCount() > 0 && getChildAt(0) instanceof android.widget.ImageView) {
            android.widget.ImageView icon = (android.widget.ImageView) getChildAt(0);
            icon.setImageResource(stop ? net.kdt.pojavlaunch.R.drawable.ic_stop_square
                    : net.kdt.pojavlaunch.R.drawable.ic_play_arrow);
            icon.setColorFilter(0xFFFFFFFF);
        }
        invalidate();
    }

    public void completeLaunch() {
        mExplicitLaunch = false;
        spawnParticles();
        animate().cancel();
        animate().scaleX(1.05f).scaleY(1.06f).setDuration(140)
                .withEndAction(() -> animate().scaleX(1f).scaleY(1f).setDuration(170)
                        .setInterpolator(new AccelerateDecelerateInterpolator())
                        .start())
                .start();
    }

    public boolean isLaunching() {
        return mLaunching;
    }

    private void setLaunching(boolean launching) {
        if (mLaunching == launching) return;
        mLaunching = launching;
        if (launching) startLaunchAnimator();
        else stopLaunchAnimator();
        setSelected(launching);
        invalidate();
    }

    @Override
    public void onUpdateTaskCount(int taskCount) {
        post(() -> {
            if (taskCount > 0) {
                setLaunching(true);
            } else {
                postDelayed(() -> {
                    if (ProgressKeeper.getTaskCount() == 0) {
                        mExplicitLaunch = false;
                        setLaunching(false);
                    }
                }, 360);
            }
        });
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        ProgressKeeper.addTaskCountListener(this, false);
        net.kdt.pojavlaunch.launch.LaunchTracker.addListener(mLaunchPhaseListener);
        onUpdateTaskCount(ProgressKeeper.getTaskCount());
        if (mAnimationsAllowed) {
            startIdleAnimator();
            startGlowPulse();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(mFailsafeReset);
        ProgressKeeper.removeTaskCountListener(this);
        net.kdt.pojavlaunch.launch.LaunchTracker.removeListener(mLaunchPhaseListener);
        stopIdleAnimator();
        stopGlowPulse();
        stopLaunchAnimator();
        mLaunching = false;
        mExplicitLaunch = false;
        mStopMode = false;
        clearParticles();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        mAnimationsAllowed = visibility == View.VISIBLE;
        if (!mAnimationsAllowed) {
            stopIdleAnimator();
            stopGlowPulse();
            stopLaunchAnimator();
        } else {
            startIdleAnimator();
            startGlowPulse();
            if (mLaunching) startLaunchAnimator();
        }
    }

    private void startGlowPulse() {
        if (!mAnimationsAllowed || !isAttachedToWindow()) return;
        if (mGlowPulseAnimator == null) {
            mGlowPulseAnimator = ObjectAnimator.ofFloat(this, "elevation", dp(6f), dp(16f));
            mGlowPulseAnimator.setDuration(1800L);
            mGlowPulseAnimator.setRepeatCount(ValueAnimator.INFINITE);
            mGlowPulseAnimator.setRepeatMode(ValueAnimator.REVERSE);
            mGlowPulseAnimator.setInterpolator(new AccelerateDecelerateInterpolator());
            mGlowPulseAnimator.start();
        } else if (mGlowPulseAnimator.isPaused()) {
            mGlowPulseAnimator.resume();
        } else if (!mGlowPulseAnimator.isStarted()) {
            mGlowPulseAnimator.start();
        }
    }

    private void stopGlowPulse() {
        if (mGlowPulseAnimator != null) {
            mGlowPulseAnimator.cancel();
            mGlowPulseAnimator = null;
        }
    }

    private void startIdleAnimator() {
        if (mIdleAnimator != null || !mAnimationsAllowed || !isAttachedToWindow()) return;
        mIdleAnimator = ValueAnimator.ofFloat(0f, 1f);
        mIdleAnimator.setDuration(2600);
        mIdleAnimator.setRepeatCount(ValueAnimator.INFINITE);
        mIdleAnimator.setInterpolator(new LinearInterpolator());
        mIdleAnimator.addUpdateListener(a -> {
            mIdleFraction = (Float) a.getAnimatedValue();
            if (!mLaunching) invalidate();
        });
        mIdleAnimator.start();
    }

    private void stopIdleAnimator() {
        if (mIdleAnimator != null) {
            mIdleAnimator.cancel();
            mIdleAnimator = null;
        }
    }

    private void startLaunchAnimator() {
        if (!mAnimationsAllowed || !isAttachedToWindow()) return;
        if (mLaunchAnimator == null) {
            mLaunchAnimator = ValueAnimator.ofFloat(-0.25f, 1.25f);
            mLaunchAnimator.setDuration(1150);
            mLaunchAnimator.setRepeatCount(ValueAnimator.INFINITE);
            mLaunchAnimator.setInterpolator(new AccelerateDecelerateInterpolator());
            mLaunchAnimator.addUpdateListener(a -> {
                mLaunchFraction = (Float) a.getAnimatedValue();
                stepParticles();
                invalidate();
            });
        }
        if (!mLaunchAnimator.isStarted()) mLaunchAnimator.start();
    }

    private void stopLaunchAnimator() {
        if (mLaunchAnimator != null) {
            mLaunchAnimator.cancel();
            mLaunchAnimator = null;
        }
        clearParticles();
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        int save = canvas.save();
        canvas.clipPath(mRoundPath);
        int baseColor = resolveBaseColor();
        if (mStopMode) {
            mBasePaint.setShader(null);
            mBasePaint.setColor(0xFFE53945);
        } else {
            mBasePaint.setShader(mPurpleGradient);
            mBasePaint.setColor(baseColor);
        }
        canvas.drawPath(mRoundPath, mBasePaint);
        mBasePaint.setShader(null);

        // Idle sheen
        float sheenX = (-0.35f + mIdleFraction * 1.7f) * getWidth();
        canvas.save();
        canvas.translate(sheenX, 0);
        canvas.skew(-0.25f, 0f);
        canvas.drawRect(-getWidth() * 0.25f, 0, getWidth() * 0.5f, getHeight(), mSheenPaint);
        canvas.restore();

        if (mLaunching) {
            canvas.save();
            canvas.translate((mLaunchFraction - 0.5f) * getWidth(), 0);
            canvas.drawRect(-getWidth(), 0, getWidth(), getHeight(), mWavePaint);
            canvas.restore();
        }
        canvas.restoreToCount(save);

        super.dispatchDraw(canvas);

        if (mLaunching) {
            float pulse = 0.5f + 0.5f * (float) Math.sin(mLaunchFraction * Math.PI * 2.0);
            mStrokePaint.setColor((mAccentLight & 0x00FFFFFF) | 0x66000000);
            mStrokePaint.setStrokeWidth(dp(4.0f + pulse * 1.3f));
            canvas.drawPath(mRoundPath, mStrokePaint);
        }
        mStrokePaint.setColor(mStopMode ? 0xFFFFA0A7 : mLaunching ? 0xB3FFFFFF : 0x55C4B5FD);
        mStrokePaint.setStrokeWidth(dp(1.1f));
        canvas.drawPath(mRoundPath, mStrokePaint);

        drawParticles(canvas, baseColor);
    }

    private void spawnParticles() {
        float cx = getWidth() * 0.5f;
        float cy = getHeight() * 0.5f;
        for (int i = 0; i < PARTICLE_COUNT; i++) {
            double a = (Math.PI * 2.0 * i / PARTICLE_COUNT) + (Math.random() * 0.22);
            float speed = dp(1.2f + (float) Math.random() * 2.8f);
            mPX[i] = cx;
            mPY[i] = cy;
            mVX[i] = (float) Math.cos(a) * speed;
            mVY[i] = (float) Math.sin(a) * speed - dp(0.6f);
            mPLife[i] = 18 + (int) (Math.random() * 16);
        }
    }

    private void stepParticles() {
        for (int i = 0; i < PARTICLE_COUNT; i++) {
            if (mPLife[i] <= 0) continue;
            mPLife[i]--;
            mPX[i] += mVX[i];
            mPY[i] += mVY[i];
            mVY[i] += dp(0.035f);
        }
    }

    private void drawParticles(Canvas canvas, int baseColor) {
        int accentRgb = baseColor & 0x00FFFFFF;
        for (int i = 0; i < PARTICLE_COUNT; i++) {
            int life = mPLife[i];
            if (life <= 0) continue;
            int alpha = Math.min(220, life * 9);
            mParticlePaint.setColor((alpha << 24) | (i % 3 == 0 ? accentRgb : 0xFFFFFF));
            canvas.drawCircle(mPX[i], mPY[i], dp(i % 4 == 0 ? 1.7f : 1.1f), mParticlePaint);
        }
    }

    private void clearParticles() {
        for (int i = 0; i < PARTICLE_COUNT; i++) mPLife[i] = 0;
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }
}
