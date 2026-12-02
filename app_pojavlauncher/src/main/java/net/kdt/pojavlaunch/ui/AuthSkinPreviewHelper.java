package net.kdt.pojavlaunch.ui;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.PixelFormat;
import android.opengl.GLSurfaceView;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import net.kdt.pojavlaunch.R;

/**
 * Shared controller for the split-pane 3D skin preview card used across all
 * Zero Launcher authentication screens (Local, Microsoft, Ely.by).
 */
public final class AuthSkinPreviewHelper {

    private static final String TAG = "AuthSkinPreview";

    private final Context mContext;
    @Nullable private GLSurfaceView mSurface;
    @Nullable private SkinGLRenderer mRenderer;
    @Nullable private TextView mNamePill;
    @Nullable private TextView mSkinBadge;
    private boolean mAttached = false;

    public AuthSkinPreviewHelper(@NonNull Context context) {
        mContext = context.getApplicationContext();
    }

    @SuppressLint("ClickableViewAccessibility")
    public void attach(@NonNull View root, @NonNull String initialNameLabel) {
        mNamePill = root.findViewById(R.id.auth_preview_name_pill);
        mSkinBadge = root.findViewById(R.id.auth_preview_skin_badge);
        mSurface = root.findViewById(R.id.auth_skin_gl);

        setNameLabel(initialNameLabel);
        if (mSurface == null || mAttached) return;

        mRenderer = new SkinGLRenderer(mContext);
        mRenderer.mAngleX = 32f;
        mRenderer.mAngleY = 4f;
        mRenderer.mZoomFactor = 0.94f;
        mRenderer.mVerticalShift = -0.35f;
        mRenderer.mHorizontalShift = 0f;
        mRenderer.mAutoRotate = true;
        mRenderer.mRotateSpeed = 0.28f;
        mRenderer.setNametag(null);

        try {
            mSurface.setEGLContextClientVersion(2);
            mSurface.getHolder().setFormat(PixelFormat.TRANSLUCENT);
            mSurface.setZOrderMediaOverlay(true);
            mSurface.setEGLConfigChooser(8, 8, 8, 8, 16, 0);
            mSurface.setRenderer(mRenderer);
            mSurface.setRenderMode(GLSurfaceView.RENDERMODE_CONTINUOUSLY);
            mAttached = true;
        } catch (Throwable t) {
            Log.e(TAG, "3D skin preview unavailable on this device", t);
            mRenderer = null;
            mSurface.setVisibility(View.GONE);
            return;
        }

        loadDefaultSkin();

        final float density = mContext.getResources().getDisplayMetrics().density;
        mSurface.setOnTouchListener(new View.OnTouchListener() {
            private float lastX, lastY;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                if (mRenderer == null) return false;
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        lastX = event.getX();
                        lastY = event.getY();
                        mRenderer.mAutoRotate = false;
                        v.getParent().requestDisallowInterceptTouchEvent(true);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = event.getX() - lastX;
                        float dy = event.getY() - lastY;
                        lastX = event.getX();
                        lastY = event.getY();
                        float sens = 0.45f / Math.max(1f, density * 0.55f);
                        mRenderer.mAngleX = (mRenderer.mAngleX + dx * sens) % 360f;
                        float nextY = mRenderer.mAngleY + dy * (sens * 0.55f);
                        mRenderer.mAngleY = Math.max(-35f, Math.min(35f, nextY));
                        if (mSurface != null) mSurface.requestRender();
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        mRenderer.mAutoRotate = true;
                        v.getParent().requestDisallowInterceptTouchEvent(false);
                        return true;
                }
                return false;
            }
        });
    }

    public void loadDefaultSkin() {
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inScaled = false;
        Bitmap steve = BitmapFactory.decodeResource(mContext.getResources(), R.drawable.cs_default_skin, opts);
        setSkinBitmap(steve, false);
    }

    public void setSkinBitmap(@Nullable Bitmap skin, boolean isCustom) {
        if (mRenderer != null && skin != null) {
            mRenderer.setTexture(skin, null);
            if (mSurface != null) mSurface.requestRender();
        }
        if (mSkinBadge != null) {
            mSkinBadge.setText(isCustom
                    ? R.string.zero_auth_custom_skin
                    : R.string.zero_auth_default_skin);
        }
    }

    public void setNameLabel(@Nullable String label) {
        if (mNamePill == null) return;
        String clean = (label == null || label.trim().isEmpty())
                ? mContext.getString(R.string.zero_auth_player_default)
                : label.trim().toUpperCase(java.util.Locale.ROOT);
        mNamePill.setText(clean);
    }

    public void onResume() {
        if (mSurface != null && mAttached) mSurface.onResume();
    }

    public void onPause() {
        if (mSurface != null && mAttached) mSurface.onPause();
        if (mRenderer != null) mRenderer.onPause();
    }
}
