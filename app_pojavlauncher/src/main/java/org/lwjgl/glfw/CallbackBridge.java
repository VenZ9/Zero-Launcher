package org.lwjgl.glfw;

import net.kdt.pojavlaunch.*;
import net.kdt.pojavlaunch.customcontrols.gamepad.direct.DirectGamepadEnableHandler;
import net.kdt.pojavlaunch.prefs.LauncherPreferences;

import android.content.*;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.Surface;

import androidx.annotation.Keep;
import androidx.annotation.Nullable;

import org.libsdl.app.SDL;
import org.libsdl.app.SDLActivity;
import org.libsdl.app.SDLInputConnection;
import org.libsdl.app.SDLSurface;

import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.ArrayList;

import dalvik.annotation.optimization.CriticalNative;

public class CallbackBridge {
    private static java.lang.ref.WeakReference<net.kdt.pojavlaunch.MinecraftGLSurface> sMinecraftGLSurface;

    public static void setMinecraftGLSurface(net.kdt.pojavlaunch.MinecraftGLSurface surface) {
        sMinecraftGLSurface = new java.lang.ref.WeakReference<>(surface);
    }

    public static net.kdt.pojavlaunch.MinecraftGLSurface getMinecraftGLSurface() {
        return sMinecraftGLSurface != null ? sMinecraftGLSurface.get() : null;
    }

    public static void glfwSetCursor(long window, long cursor) {
        net.kdt.pojavlaunch.Tools.MAIN_HANDLER.post(() -> {
            net.kdt.pojavlaunch.customcontrols.mouse.CustomCursorRenderer.updateCursorFrame();
        });
    }

    public static final Choreographer sChoreographer = Choreographer.getInstance();
    private static boolean isGrabbing = false;
    private static final ArrayList<GrabListener> grabListeners = new ArrayList<>();
    // Use a weak reference here to avoid possibly statically referencing a Context.
    private static @Nullable WeakReference<DirectGamepadEnableHandler> sDirectGamepadEnableHandler;
    
    public static final int CLIPBOARD_COPY = 2000;
    public static final int CLIPBOARD_PASTE = 2001;
    public static final int CLIPBOARD_OPEN = 2002;
    
    public static volatile int windowWidth, windowHeight;
    public static volatile int physicalWidth, physicalHeight;
    public static float mouseX, mouseY;
    public volatile static boolean holdingAlt, holdingCapslock, holdingCtrl,
            holdingNumlock, holdingShift;

    public static final ByteBuffer sGamepadButtonBuffer;
    public static final FloatBuffer sGamepadAxisBuffer;
    public static boolean sGamepadDirectInput = false;

    public static void putMouseEventWithCoords(int button, float x, float y) {
        putMouseEventWithCoords(button, true, x, y);
        sChoreographer.postFrameCallbackDelayed(l -> putMouseEventWithCoords(button, false, x, y), 33);
    }
    
    public static void putMouseEventWithCoords(int button, boolean isDown, float x, float y /* , int dz, long nanos */) {
        sendCursorPos(x, y);
        sendMouseKeycode(button, CallbackBridge.getCurrentMods(), isDown);
    }


    /** Aggregate Android button state mirrored into SDL. */
    private static int sSdlButtonState;
    /** Last absolute cursor position, used to derive SDL relative deltas. */
    private static float sSdlLastX, sSdlLastY;
    private static boolean sSdlHasLastPosition;
    private static boolean sSdlLastRelative;

    /** Maps a GLFW mouse button index to the Android MotionEvent button bitmask. */
    private static int sdlButtonMask(int glfwButton) {
        switch (glfwButton) {
            case 0: return MotionEvent.BUTTON_PRIMARY;
            case 1: return MotionEvent.BUTTON_SECONDARY;
            case 2: return MotionEvent.BUTTON_TERTIARY;
            case 3: return MotionEvent.BUTTON_BACK;
            case 4: return MotionEvent.BUTTON_FORWARD;
            default: return 0;
        }
    }

    private static float toSdlWindowCoordinate(float value) {
        float scale = LauncherPreferences.PREF_SCALE_FACTOR;
        return scale > 0f ? value / scale : value;
    }

    /**
     * Map a touch coordinate (view pixels) to the game window (framebuffer
     * pixels). The game window is the fixed-size surface buffer, which is the
     * view size scaled by the resolution ratio, so deriving the ratio from the
     * real sizes stays correct even when rounding or a resized container makes
     * the raw preference inaccurate. This is the single authority for the
     * cursor mapping: the drawn cursor and the click position must agree.
     */
    public static float mapTouchXToWindow(float viewX) {
        MinecraftGLSurface surface = getMinecraftGLSurface();
        int viewWidth = surface == null ? 0 : surface.getWidth();
        return viewWidth > 0 ? viewX * windowWidth / (float) viewWidth
                : viewX * LauncherPreferences.PREF_SCALE_FACTOR;
    }

    /** Y counterpart of {@link #mapTouchXToWindow(float)}. */
    public static float mapTouchYToWindow(float viewY) {
        MinecraftGLSurface surface = getMinecraftGLSurface();
        int viewHeight = surface == null ? 0 : surface.getHeight();
        return viewHeight > 0 ? viewY * windowHeight / (float) viewHeight
                : viewY * LauncherPreferences.PREF_SCALE_FACTOR;
    }

    public static void sendCursorPos(float x, float y) {
        mouseX = x;
        mouseY = y;
        nativeSendCursorPos(mouseX, mouseY);
        if (!MinecraftGLSurface.sdlEnabled) return;
        // HOVER_MOVE and MOVE are equivalent in SDL. While the pointer is
        // grabbed (in game) SDL is in relative mode and only accepts deltas;
        // in menus it wants window pixels.
        boolean relative = isGrabbing();
        if (relative != sSdlLastRelative) {
            // Entering or leaving pointer grab: the next position is not a
            // meaningful delta from the menu cursor (or vice versa).
            sSdlHasLastPosition = false;
            sSdlLastRelative = relative;
        }
        float sdlX = relative ? (sSdlHasLastPosition ? x - sSdlLastX : 0f)
                : toSdlWindowCoordinate(x);
        float sdlY = relative ? (sSdlHasLastPosition ? y - sSdlLastY : 0f)
                : toSdlWindowCoordinate(y);
        sSdlLastX = x;
        sSdlLastY = y;
        sSdlHasLastPosition = true;
        SDLActivity.onNativeMouse(0, MotionEvent.ACTION_MOVE, sdlX, sdlY, relative);
    }

    /**
     * Sends keycodes if keycode is populated. Used for in-game controls.
     * Sends character if keychar is populated. Used for chat and text input.
     * You can refer to glfwSetKeyCallback for the arguments.
     * @param keycode LwjglGlfwKeycode
     * @param keychar Literal char. Modifier keys does not affect this.
     * @param scancode
     * @param modifiers The action is one of The action is one of GLFW_PRESS, or GLFW_RELEASE.
     *                  We don't have GLFW_REPEAT working.
     * @param isDown If its being pressed down or not. 1 is true.
     */
    public interface InputHudListener {
        void onKeyEvent(int keycode, boolean isDown);
        void onMouseEvent(int button, boolean isDown);
    }

    private static volatile InputHudListener sInputHudListener;

    public static void setInputHudListener(@Nullable InputHudListener listener) {
        sInputHudListener = listener;
    }

    public static void sendKeycode(int keycode, char keychar, int scancode, int modifiers, boolean isDown) {
        if (keycode != 0) {
            InputHudListener hud = sInputHudListener;
            if (hud != null) hud.onKeyEvent(keycode, isDown);
            nativeSendKey(keycode, scancode, isDown ? 1 : 0, modifiers);
            // SDL-based Minecraft versions poll SDL events, not the GLFW queue,
            // so mirror the key into SDL as well. GLFW-only versions never set
            // sdlEnabled and keep the old path.
            if (MinecraftGLSurface.sdlEnabled) sendSdlKeycode(keycode, keychar, isDown);
        }
        // Only controlmaps goes through here, that means we need to block ISOControl or else
        // Minecraft tries to type :TAB: as a character in chat, fails, and then ignores the key,
        // breaking the tab autofill function in old versions. (like 1.12.2, 1.8.9).
        if(isDown && !Character.isISOControl(keychar)) {
            nativeSendCharMods(keychar,modifiers);
            nativeSendChar(keychar);
        }
    }

    public static void sendChar(char keychar, int modifiers){
        // Only an EditText goes through here, that means emojis are allowed, so no isISOControl
        // cause we might break emoji mods then.
        // See net/kdt/pojavlaunch/customcontrols/keyboard/TouchCharInput.java#L147 (onTextChanged)
        nativeSendCharMods(keychar,modifiers);
        nativeSendChar(keychar);
        if (MinecraftGLSurface.sdlEnabled) {
            SDLInputConnection.nativeCommitText(String.valueOf(keychar), 1);
        }
    }

    /** Mirrors a GLFW key into SDL for Minecraft versions that poll SDL events. */
    private static void sendSdlKeycode(int keycode, char keychar, boolean isDown) {
        int androidKeycode = EfficientAndroidLWJGLKeycode.getAndroidKeycode(keycode);
        if (androidKeycode == 0) return;
        if (isDown) {
            SDLActivity.onNativeKeyDown(androidKeycode);
            if (!Character.isISOControl(keychar) && keychar != '\u0000') {
                SDLInputConnection.nativeCommitText(String.valueOf(keychar), 1);
            }
        } else {
            SDLActivity.onNativeKeyUp(androidKeycode);
        }
    }

    public static void sendKeyPress(int keyCode, int modifiers, boolean status) {
        sendKeyPress(keyCode, 0, modifiers, status);
    }

    public static void sendKeyPress(int keyCode, int scancode, int modifiers, boolean status) {
        sendKeyPress(keyCode, '\u0000', scancode, modifiers, status);
    }

    public static void sendKeyPress(int keyCode, char keyChar, int scancode, int modifiers, boolean status) {
        CallbackBridge.sendKeycode(keyCode, keyChar, scancode, modifiers, status);
    }

    public static void sendKeyPress(int keyCode, char keyChar, int modifiers, boolean status) {
        sendKeyPress(keyCode, keyChar, 0, modifiers, status);
    }

    public static void sendKeyPress(int keyCode) {
        sendKeyPress(keyCode, CallbackBridge.getCurrentMods(), true);
        sendKeyPress(keyCode, CallbackBridge.getCurrentMods(), false);
    }

    public static void sendMouseButton(int button, boolean status) {
        CallbackBridge.sendMouseKeycode(button, CallbackBridge.getCurrentMods(), status);
    }

    public static void sendMouseKeycode(int button, int modifiers, boolean isDown) {
        InputHudListener hud = sInputHudListener;
        if (hud != null) hud.onMouseEvent(button, isDown);
        nativeSendMouseButton(button, isDown ? 1 : 0, modifiers);
        if (!MinecraftGLSurface.sdlEnabled) return;
        int mask = sdlButtonMask(button);
        if (mask == 0) return;
        // SDL's Android glue expects the aggregate MotionEvent button state
        // (BUTTON_PRIMARY is 1), not the GLFW index: index 0 means "no button"
        // and SDL drops the event entirely.
        if (isDown) sSdlButtonState |= mask;
        else sSdlButtonState &= ~mask;
        boolean relative = isGrabbing();
        SDLActivity.onNativeMouse(sSdlButtonState,
                isDown ? MotionEvent.ACTION_DOWN : MotionEvent.ACTION_UP,
                relative ? 0f : toSdlWindowCoordinate(mouseX),
                relative ? 0f : toSdlWindowCoordinate(mouseY),
                relative);
    }

    public static void sendMouseKeycode(int keycode) {
        sendMouseKeycode(keycode, CallbackBridge.getCurrentMods(), true);
        sendMouseKeycode(keycode, CallbackBridge.getCurrentMods(), false);
    }
    
    public static void sendScroll(double xoffset, double yoffset) {
        nativeSendScroll(xoffset, yoffset);
        if (MinecraftGLSurface.sdlEnabled) {
            SDLActivity.onNativeMouse(0, MotionEvent.ACTION_SCROLL,
                    (float) xoffset, (float) yoffset, false);
        }
    }

    public static void sendUpdateWindowSize(int w, int h) {
        nativeSendScreenSize(w, h);
    }

    public static boolean isGrabbing() {
        // Avoid going through the JNI each time.
        return isGrabbing;
    }

    // Called from JRE side
    @SuppressWarnings("unused")
    @Keep
    public static @Nullable String accessAndroidClipboard(int type, String copy) {
        switch (type) {
            case CLIPBOARD_COPY:
                MainActivity.GLOBAL_CLIPBOARD.setPrimaryClip(ClipData.newPlainText("Copy", copy));
                return null;

            case CLIPBOARD_PASTE:
                if (MainActivity.GLOBAL_CLIPBOARD.hasPrimaryClip() && MainActivity.GLOBAL_CLIPBOARD.getPrimaryClipDescription().hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN)) {
                    return MainActivity.GLOBAL_CLIPBOARD.getPrimaryClip().getItemAt(0).getText().toString();
                } else {
                    return "";
                }

            case CLIPBOARD_OPEN:
                MainActivity.openLink(copy);
                return null;
            default: return null;
        }
    }

    // Notification types
    private static final int SDL = 0;

    // Notification actions
    private static final int INIT = 0;
    /**
     * Load libSDL3.so through Java System.load() so ART executes JNI_OnLoad and
     * registers SDL's nativeSetupJNI() / surface / lifecycle bindings.
     * libSDL3.so ships inside assets/components/lwjgl-*-natives rather than
     * jniLibs/, so System.loadLibrary("SDL3") alone fails on Android.
     */
    public static boolean ensureSdl3LibraryLoaded() {
        String arch = Architecture.archAsStringAndroid(Architecture.getDeviceArchitecture());
        String[] candidates = {
                Tools.lwjglNativesDir != null ? Tools.lwjglNativesDir + "/libSDL3.so" : null,
                Tools.DIR_DATA + "/lwjgl-3.4.2-natives/" + arch + "/libSDL3.so",
                Tools.DIR_DATA + "/lwjgl-3.4.1-natives/" + arch + "/libSDL3.so"
        };
        for (String candidate : candidates) {
            if (candidate == null) continue;
            java.io.File lib = new java.io.File(candidate);
            if (!lib.isFile()) continue;
            try {
                System.load(lib.getAbsolutePath());
                Log.i("CallbackBridge", "Loaded libSDL3.so via System.load: " + lib.getAbsolutePath());
                return true;
            } catch (UnsatisfiedLinkError e) {
                Log.w("CallbackBridge", "Failed System.load(" + lib.getAbsolutePath() + ")", e);
            }
        }
        try {
            System.loadLibrary("SDL3");
            return true;
        } catch (UnsatisfiedLinkError e) {
            Log.e("CallbackBridge", "Unable to load libSDL3.so for SDL JNI registration", e);
            return false;
        }
    }

    /**
     * Used for any sort of notification that needs to be given from the JRE side
     * @return if notification successful
     */
    // Called from JRE side via jni
    @SuppressWarnings("unused")
    @Keep
    public static boolean notifyLauncher(int type, int... action) {
        switch (type) {
            case SDL:
                if (action != null && action.length > 0 && action[0] == INIT) {
                    // Load libSDL3.so through ART so JNI_OnLoad registers nativeSetupJNI().
                    ensureSdl3LibraryLoaded();
                    try { System.loadLibrary("SDL2"); } catch (UnsatisfiedLinkError ignored) {}
                    try {
                        org.libsdl.app.SDL.setupJNI();
                    } catch (UnsatisfiedLinkError e) {
                        Logger.appendToLog("Zero Launcher: SDL.setupJNI() failed: " + e.getMessage());
                        Log.e("CallbackBridge", "SDL.setupJNI() failed", e);
                        return false;
                    }
                    SDLActivity.mBrokenLibraries = false;
                    onDirectInputEnable();
                    MinecraftGLSurface.sdlEnabled = true;
                    SDLSurface sdlSurface = SDLActivity.getSDLSurface();
                    if (sdlSurface != null) {
                        Surface nativeSurface = SDLSurface.getNativeSurface();
                        if (nativeSurface != null && nativeSurface.isValid()) {
                            SDLActivity.onNativeSurfaceCreated();
                        }
                        // Notifies SDL of native surface res which is needed for proper input handling.
                        // View mutations inside handleResume() are posted to the UI thread in SDLSurface.
                        sdlSurface.surfaceChanged();
                    }
                    Logger.appendToLog("Zero Launcher: SDL support enabled!");
                    return true;
                }
        }
        return false;
    }

    public static int getCurrentMods() {
        int currMods = 0;
        if (holdingAlt) {
            currMods |= LwjglGlfwKeycode.GLFW_MOD_ALT;
        } if (holdingCapslock) {
            currMods |= LwjglGlfwKeycode.GLFW_MOD_CAPS_LOCK;
        } if (holdingCtrl) {
            currMods |= LwjglGlfwKeycode.GLFW_MOD_CONTROL;
        } if (holdingNumlock) {
            currMods |= LwjglGlfwKeycode.GLFW_MOD_NUM_LOCK;
        } if (holdingShift) {
            currMods |= LwjglGlfwKeycode.GLFW_MOD_SHIFT;
        }
        return currMods;
    }

    public static void setModifiers(int keyCode, boolean isDown){
        switch (keyCode){
            case LwjglGlfwKeycode.GLFW_KEY_LEFT_SHIFT:
                CallbackBridge.holdingShift = isDown;
                return;

            case LwjglGlfwKeycode.GLFW_KEY_LEFT_CONTROL:
                CallbackBridge.holdingCtrl = isDown;
                return;

            case LwjglGlfwKeycode.GLFW_KEY_LEFT_ALT:
                CallbackBridge.holdingAlt = isDown;
                return;

            case LwjglGlfwKeycode.GLFW_KEY_CAPS_LOCK:
                CallbackBridge.holdingCapslock = isDown;
                return;

            case LwjglGlfwKeycode.GLFW_KEY_NUM_LOCK:
                CallbackBridge.holdingNumlock = isDown;
        }
    }

    //Called from JRE side
    @SuppressWarnings("unused")
    @Keep
    private static void onDirectInputEnable() {
        Log.i("CallbackBridge", "onDirectInputEnable()");
        DirectGamepadEnableHandler enableHandler = Tools.getWeakReference(sDirectGamepadEnableHandler);
        if(enableHandler != null) enableHandler.onDirectGamepadEnabled();
        sGamepadDirectInput = true;
    }

    //Called from JRE side
    @SuppressWarnings("unused")
    @Keep
    private static void onGrabStateChanged(final boolean grabbing) {
        isGrabbing = grabbing;
        sChoreographer.postFrameCallbackDelayed((time) -> {
            // If the grab re-changed, skip notify process
            if(isGrabbing != grabbing) return;

            System.out.println("Grab changed : " + grabbing);
            synchronized (grabListeners) {
                for (GrabListener g : grabListeners) g.onGrabState(grabbing);
            }

        }, 16);

    }
    public static void addGrabListener(GrabListener listener) {
        synchronized (grabListeners) {
            listener.onGrabState(isGrabbing);
            grabListeners.add(listener);
        }
    }
    public static void removeGrabListener(GrabListener listener) {
        synchronized (grabListeners) {
            grabListeners.remove(listener);
        }
    }

    public static FloatBuffer createGamepadAxisBuffer() {
        ByteBuffer axisByteBuffer = nativeCreateGamepadAxisBuffer();
        // NOTE: hardcoded order (also in jre_lwjgl3glfw CallbackBridge)
        return axisByteBuffer.order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
    }

    public static void setDirectGamepadEnableHandler(DirectGamepadEnableHandler h) {
        sDirectGamepadEnableHandler = new WeakReference<>(h);
    }
    @Keep // Used to implement glfwGetWindowContentScale for imgui-java
    private static float getAndroidDPI(){
        DisplayMetrics metrics = new DisplayMetrics();
        metrics.setToDefaults();
        // Multiply by scale factor because we scale the resolution on this, so we also scale DPI on it
        return metrics.density * LauncherPreferences.PREF_SCALE_FACTOR;
    }

    @Keep @CriticalNative public static native void nativeSetUseInputStackQueue(boolean useInputStackQueue);

    @Keep @CriticalNative private static native boolean nativeSendChar(char codepoint);
    // GLFW: GLFWCharModsCallback deprecated, but is Minecraft still use?
    @Keep @CriticalNative private static native boolean nativeSendCharMods(char codepoint, int mods);
    @Keep @CriticalNative private static native void nativeSendKey(int key, int scancode, int action, int mods);
    // private static native void nativeSendCursorEnter(int entered);
    @Keep @CriticalNative private static native void nativeSendCursorPos(float x, float y);
    @Keep @CriticalNative private static native void nativeSendMouseButton(int button, int action, int mods);
    @Keep @CriticalNative private static native void nativeSendScroll(double xoffset, double yoffset);
    @Keep @CriticalNative private static native void nativeSendScreenSize(int width, int height);
    public static native void nativeSetWindowAttrib(int attrib, int value);
    private static native ByteBuffer nativeCreateGamepadButtonBuffer();
    private static native ByteBuffer nativeCreateGamepadAxisBuffer();
    static {
        System.loadLibrary("pojavexec");
        sGamepadButtonBuffer = nativeCreateGamepadButtonBuffer();
        sGamepadAxisBuffer = createGamepadAxisBuffer();
    }
}

