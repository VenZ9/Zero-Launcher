package net.kdt.pojavlaunch.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.SweepGradient;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

import androidx.annotation.Nullable;

/**
 * Lightweight animated Violet orbital ring behind the Zero emblem during launch startup.
 */
public class ZeroStartupRingView extends View {

    private final Paint mOuterGlow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mSweepPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mOval = new RectF();
    private ValueAnimator mSpinAnimator;
    private float mAngle = 0f;

    public ZeroStartupRingView(Context context) {
        this(context, null);
    }

    public ZeroStartupRingView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public ZeroStartupRingView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        float d = context.getResources().getDisplayMetrics().density;

        mOuterGlow.setStyle(Paint.Style.STROKE);
        mOuterGlow.setStrokeWidth(1.5f * d);
        mOuterGlow.setColor(0x337C3AED);

        mSweepPaint.setStyle(Paint.Style.STROKE);
        mSweepPaint.setStrokeCap(Paint.Cap.ROUND);
        mSweepPaint.setStrokeWidth(3.2f * d);
    }

    public void startSpin() {
        stopSpin();
        mSpinAnimator = ValueAnimator.ofFloat(0f, 360f);
        mSpinAnimator.setDuration(1200L);
        mSpinAnimator.setRepeatCount(ValueAnimator.INFINITE);
        mSpinAnimator.setInterpolator(new LinearInterpolator());
        mSpinAnimator.addUpdateListener(anim -> {
            mAngle = (float) anim.getAnimatedValue();
            invalidate();
        });
        mSpinAnimator.start();
    }

    public void stopSpin() {
        if (mSpinAnimator != null) {
            mSpinAnimator.cancel();
            mSpinAnimator = null;
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        float d = getResources().getDisplayMetrics().density;
        float pad = 6f * d;
        mOval.set(pad, pad, w - pad, h - pad);
        mSweepPaint.setShader(new SweepGradient(
                w * 0.5f, h * 0.5f,
                new int[]{0x007C3AED, 0xFF7C3AED, 0xFFA78BFA, 0xFFFFFFFF},
                new float[]{0f, 0.55f, 0.85f, 1f}
        ));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float cx = getWidth() * 0.5f;
        float cy = getHeight() * 0.5f;
        canvas.drawCircle(cx, cy, Math.min(mOval.width(), mOval.height()) * 0.5f, mOuterGlow);
        canvas.save();
        canvas.rotate(mAngle, cx, cy);
        canvas.drawArc(mOval, -90f, 240f, false, mSweepPaint);
        canvas.restore();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopSpin();
        super.onDetachedFromWindow();
    }
}
