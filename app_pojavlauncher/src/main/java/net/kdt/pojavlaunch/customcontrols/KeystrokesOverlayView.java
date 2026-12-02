package net.kdt.pojavlaunch.customcontrols;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.Nullable;

import java.util.ArrayDeque;

/**
 * Lightweight Obsidian & Violet in-game Keystrokes overlay (WASD + LMB/RMB + CPS + SPACE).
 */
public class KeystrokesOverlayView extends View {

    // LWJGL3 / GLFW key codes
    private static final int KEY_W = 87;
    private static final int KEY_A = 65;
    private static final int KEY_S = 83;
    private static final int KEY_D = 68;
    private static final int KEY_SPACE = 32;

    private final Paint mBgIdle = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mBgActive = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mBorderIdle = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mBorderActive = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mTextMain = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mTextSub = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF mRect = new RectF();

    private final ArrayDeque<Long> mLmbClicks = new ArrayDeque<>();
    private final ArrayDeque<Long> mRmbClicks = new ArrayDeque<>();

    private volatile boolean mW, mA, mS, mD, mSpace, mLmb, mRmb;
    private float mDensity;
    private float mDragDx, mDragDy;

    public KeystrokesOverlayView(Context context) {
        this(context, null);
    }

    public KeystrokesOverlayView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public KeystrokesOverlayView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        mDensity = context.getResources().getDisplayMetrics().density;

        mBgIdle.setStyle(Paint.Style.FILL);
        mBgIdle.setColor(0xC818181B);

        mBgActive.setStyle(Paint.Style.FILL);
        mBgActive.setColor(0xE67C3AED);

        mBorderIdle.setStyle(Paint.Style.STROKE);
        mBorderIdle.setStrokeWidth(1.2f * mDensity);
        mBorderIdle.setColor(0xFF27272A);

        mBorderActive.setStyle(Paint.Style.STROKE);
        mBorderActive.setStrokeWidth(1.4f * mDensity);
        mBorderActive.setColor(0xFFA78BFA);

        mTextMain.setColor(0xFFFFFFFF);
        mTextMain.setTextAlign(Paint.Align.CENTER);
        mTextMain.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        mTextMain.setTextSize(12f * mDensity);

        mTextSub.setColor(0xFFD4C4FA);
        mTextSub.setTextAlign(Paint.Align.CENTER);
        mTextSub.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
        mTextSub.setTextSize(8.5f * mDensity);
    }

    public void onKeyState(int keyCode, boolean down) {
        boolean changed = false;
        switch (keyCode) {
            case KEY_W: if (mW != down) { mW = down; changed = true; } break;
            case KEY_A: if (mA != down) { mA = down; changed = true; } break;
            case KEY_S: if (mS != down) { mS = down; changed = true; } break;
            case KEY_D: if (mD != down) { mD = down; changed = true; } break;
            case KEY_SPACE: if (mSpace != down) { mSpace = down; changed = true; } break;
        }
        if (changed) postInvalidate();
    }

    public void onMouseState(int button, boolean down) {
        long now = SystemClock.uptimeMillis();
        if (button == 0) {
            mLmb = down;
            if (down) {
                synchronized (mLmbClicks) {
                    mLmbClicks.addLast(now);
                }
            }
            postInvalidate();
        } else if (button == 1) {
            mRmb = down;
            if (down) {
                synchronized (mRmbClicks) {
                    mRmbClicks.addLast(now);
                }
            }
            postInvalidate();
        }
    }

    private int countCps(ArrayDeque<Long> q) {
        long cutoff = SystemClock.uptimeMillis() - 1000L;
        synchronized (q) {
            while (!q.isEmpty() && q.peekFirst() < cutoff) {
                q.removeFirst();
            }
            return q.size();
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = (int) (136 * mDensity);
        int h = (int) (156 * mDensity);
        setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(h, heightMeasureSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float gap = 4f * mDensity;
        float r = 7f * mDensity;
        float keySize = (w - gap * 2f) / 3f;

        // Row 1: W centered
        drawKey(canvas, keySize + gap, 0f, keySize, keySize, "W", null, mW, r);

        // Row 2: A S D
        float row2Y = keySize + gap;
        drawKey(canvas, 0f, row2Y, keySize, keySize, "A", null, mA, r);
        drawKey(canvas, keySize + gap, row2Y, keySize, keySize, "S", null, mS, r);
        drawKey(canvas, (keySize + gap) * 2f, row2Y, keySize, keySize, "D", null, mD, r);

        // Row 3: LMB / RMB with live CPS
        float row3Y = (keySize + gap) * 2f;
        float mouseW = (w - gap) / 2f;
        float mouseH = keySize * 0.85f;
        int lCps = countCps(mLmbClicks);
        int rCps = countCps(mRmbClicks);
        drawKey(canvas, 0f, row3Y, mouseW, mouseH, "LMB", lCps > 0 ? lCps + " CPS" : "0 CPS", mLmb, r);
        drawKey(canvas, mouseW + gap, row3Y, mouseW, mouseH, "RMB", rCps > 0 ? rCps + " CPS" : "0 CPS", mRmb, r);

        // Row 4: SPACE bar
        float row4Y = row3Y + mouseH + gap;
        float spaceH = Math.max(20f * mDensity, getHeight() - row4Y);
        drawKey(canvas, 0f, row4Y, w, spaceH, "SPACE", null, mSpace, r);
    }

    private void drawKey(Canvas canvas, float x, float y, float w, float h,
                         String label, @Nullable String sub, boolean active, float radius) {
        mRect.set(x, y, x + w, y + h);
        canvas.drawRoundRect(mRect, radius, radius, active ? mBgActive : mBgIdle);
        canvas.drawRoundRect(mRect, radius, radius, active ? mBorderActive : mBorderIdle);
        if (sub == null) {
            float cy = y + h * 0.5f - (mTextMain.descent() + mTextMain.ascent()) * 0.5f;
            canvas.drawText(label, x + w * 0.5f, cy, mTextMain);
        } else {
            float cy1 = y + h * 0.42f - (mTextMain.descent() + mTextMain.ascent()) * 0.5f;
            float cy2 = y + h * 0.75f - (mTextSub.descent() + mTextSub.ascent()) * 0.5f;
            canvas.drawText(label, x + w * 0.5f, cy1, mTextMain);
            canvas.drawText(sub, x + w * 0.5f, cy2, mTextSub);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                mDragDx = ev.getRawX() - getTranslationX();
                mDragDy = ev.getRawY() - getTranslationY();
                return true;
            case MotionEvent.ACTION_MOVE:
                View parent = (View) getParent();
                if (parent == null) return true;
                float tx = ev.getRawX() - mDragDx;
                float ty = ev.getRawY() - mDragDy;
                tx = Math.max(-getLeft(), Math.min(tx, parent.getWidth() - getWidth() - getLeft()));
                ty = Math.max(-getTop(), Math.min(ty, parent.getHeight() - getHeight() - getTop()));
                setTranslationX(tx);
                setTranslationY(ty);
                return true;
            default:
                return super.onTouchEvent(ev);
        }
    }
}
