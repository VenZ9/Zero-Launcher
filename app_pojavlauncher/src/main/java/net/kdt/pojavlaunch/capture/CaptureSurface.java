package net.kdt.pojavlaunch.capture;

import android.view.View;

/**
 * Process-local bridge between the game view and the recording service.
 *
 * <p>The recording service runs in the same {@code :game} process as
 * {@code MainActivity}, so a static reference is enough to hand it the
 * SurfaceView/TextureView that hosts Minecraft. Keeping the reference here
 * (instead of passing a {@link android.view.Surface} through an Intent) works
 * on every Android version without parceling a surface.
 */
public final class CaptureSurface {
    private static volatile View sGameView;

    private CaptureSurface() {}

    /** Called by {@code MinecraftGLSurface} once the game view exists. */
    public static void set(View gameView) {
        sGameView = gameView;
    }

    /** Called when the game view is torn down; ignored for a stale view. */
    public static void clear(View gameView) {
        if (sGameView == gameView) sGameView = null;
    }

    /** The current game SurfaceView/TextureView, or {@code null} outside a game. */
    public static View get() {
        return sGameView;
    }
}
