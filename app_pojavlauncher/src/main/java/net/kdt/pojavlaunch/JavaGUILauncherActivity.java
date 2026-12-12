package net.kdt.pojavlaunch;

import static net.kdt.pojavlaunch.prefs.LauncherPreferences.DEFAULT_PREF;

import android.annotation.SuppressLint;
import android.app.ProgressDialog;
import android.content.ClipboardManager;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AlertDialog;

import com.kdt.LoggerView;

import net.kdt.pojavlaunch.customcontrols.keyboard.AwtCharSender;
import net.kdt.pojavlaunch.customcontrols.keyboard.TouchCharInput;
import net.kdt.pojavlaunch.multirt.MultiRTUtils;
import net.kdt.pojavlaunch.multirt.Runtime;
import net.kdt.pojavlaunch.prefs.LauncherPreferences;
import net.kdt.pojavlaunch.utils.JREUtils;
import net.kdt.pojavlaunch.utils.MathUtils;

import org.apache.commons.io.IOUtils;
import org.lwjgl.glfw.CallbackBridge;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public class JavaGUILauncherActivity extends BaseActivity implements View.OnTouchListener {

    /** Absolute path of a .jar to execute directly (the launcher caches the picked document first). */
    public static final String INTENT_EXTRA_JAR_PATH = "jarPath";

    private AWTCanvasView mTextureView;
    private LoggerView mLoggerView;
    private TouchCharInput mTouchCharInput;

    private LinearLayout mTouchPad;
    private ImageView mMousePointerImageView;
    private GestureDetector mGestureDetector;

    private boolean mIsVirtualMouseEnabled;
    
    @SuppressLint("ClickableViewAccessibility")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_java_gui_launcher);

        try {
            File latestLogFile = new File(Tools.DIR_GAME_HOME, "latestlog.txt");
            if (!latestLogFile.exists() && !latestLogFile.createNewFile())
                throw new IOException("Failed to create a new log file");
            Logger.begin(latestLogFile.getAbsolutePath());
        }catch (IOException e) {
            Tools.showError(this, e, true);
        }
        MainActivity.GLOBAL_CLIPBOARD = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        mTouchCharInput = findViewById(R.id.awt_touch_char);
        mTouchCharInput.setCharacterSender(new AwtCharSender());

        mTouchPad = findViewById(R.id.main_touchpad);
        mLoggerView = findViewById(R.id.launcherLoggerView);
        // The console is hidden until the user taps "View output". Keep it
        // attached in the background so a JVM crash that happens before it is
        // opened still reaches the adapter instead of only latestlog.txt.
        mLoggerView.beginBackgroundCapture();
        mMousePointerImageView = findViewById(R.id.main_mouse_pointer);
        mTextureView = findViewById(R.id.installmod_surfaceview);
        mGestureDetector = new GestureDetector(this, new SingleTapConfirm());
        mTouchPad.setFocusable(false);
        mTouchPad.setVisibility(View.GONE);

        findViewById(R.id.installmod_mouse_pri).setOnTouchListener(this);
        findViewById(R.id.installmod_mouse_sec).setOnTouchListener(this);
        findViewById(R.id.installmod_window_moveup).setOnTouchListener(this);
        findViewById(R.id.installmod_window_movedown).setOnTouchListener(this);
        findViewById(R.id.installmod_window_moveleft).setOnTouchListener(this);
        findViewById(R.id.installmod_window_moveright).setOnTouchListener(this);

        mMousePointerImageView.post(() -> {
            ViewGroup.LayoutParams params = mMousePointerImageView.getLayoutParams();
            params.width = (int) (36 * LauncherPreferences.PREF_MOUSESCALE);
            params.height = (int) (54 * LauncherPreferences.PREF_MOUSESCALE);
        });

        mTouchPad.setOnTouchListener(new View.OnTouchListener() {
            float prevX = 0, prevY = 0;
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                // MotionEvent reports input details from the touch screen
                // and other input controls. In this case, you are only
                // interested in events where the touch position changed.
                // int index = event.getActionIndex();
                int action = event.getActionMasked();

                float x = event.getX();
                float y = event.getY();
                float mouseX, mouseY;

                mouseX = mMousePointerImageView.getX();
                mouseY = mMousePointerImageView.getY();

                if (mGestureDetector.onTouchEvent(event)) {
                    sendScaledMousePosition(mouseX,mouseY);
                    AWTInputBridge.sendMousePress(AWTInputEvent.BUTTON1_DOWN_MASK);
                } else {
                    if (action == MotionEvent.ACTION_MOVE) { // 2
                        mouseX = Math.max(0, Math.min(CallbackBridge.physicalWidth, mouseX + x - prevX));
                        mouseY = Math.max(0, Math.min(CallbackBridge.physicalHeight, mouseY + y - prevY));
                        placeMouseAt(mouseX, mouseY);
                        sendScaledMousePosition(mouseX, mouseY);
                    }
                }

                prevY = y;
                prevX = x;
                return true;
            }
        });

        mTextureView.setOnTouchListener((v, event) -> {
            float x = event.getX();
            float y = event.getY();
            if (mGestureDetector.onTouchEvent(event)) {
                sendScaledMousePosition(x + mTextureView.getX(), y);
                AWTInputBridge.sendMousePress(AWTInputEvent.BUTTON1_DOWN_MASK);
                return true;
            }

            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_UP: // 1
                case MotionEvent.ACTION_CANCEL: // 3
                case MotionEvent.ACTION_POINTER_UP: // 6
                    break;
                case MotionEvent.ACTION_MOVE: // 2
                    sendScaledMousePosition(x + mTextureView.getX(), y);
                    break;
            }
            return true;
        });

        try {

            placeMouseAt(CallbackBridge.physicalWidth / 2f, CallbackBridge.physicalHeight / 2f);
            Bundle extras = getIntent().getExtras();
            if(extras == null) {
                finish();
                return;
            }
            final String javaArgs = extras.getString("javaArgs");
            final Uri resourceUri = (Uri) extras.getParcelable("modUri");
            final String jarPath = extras.getString(INTENT_EXTRA_JAR_PATH);
            if(extras.getBoolean("openLogOutput", false)) openLogOutput(null);
            if (javaArgs != null) {
                startModInstaller(null, javaArgs);
            }else if(jarPath != null) {
                // View.post() runs after onAttachedToWindow(), which is where
                // beginBackgroundCapture() installs the native log listener.
                // Starting the JVM from there guarantees the first line is captured.
                mLoggerView.post(() -> startModInstaller(new File(jarPath), null, true));
            }else if(resourceUri != null) {
                ProgressDialog barrierDialog = Tools.getWaitingDialog(this, R.string.multirt_progress_caching);
                PojavApplication.sExecutorService.execute(()->{
                    startModInstallerWithUri(resourceUri);
                    runOnUiThread(barrierDialog::dismiss);
                });
            }
        } catch (Throwable th) {
            Tools.showError(this, th, true);
        }


        getOnBackPressedDispatcher().addCallback(new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                Tools.dialogForceClose(JavaGUILauncherActivity.this);
            }
        });
    }

    private void startModInstallerWithUri(Uri uri) {
        try {
            File cacheFile = new File(getCacheDir(), "mod-installer-temp");
            InputStream contentStream = getContentResolver().openInputStream(uri);
            if(contentStream == null) throw new IOException("Failed to open content stream");
            try (FileOutputStream fileOutputStream = new FileOutputStream(cacheFile)) {
                IOUtils.copy(contentStream, fileOutputStream);
            }
            contentStream.close();
            startModInstaller(cacheFile, null);
        }catch (IOException e) {
            Tools.showError(this, e, true);
        }
    }

    public Runtime selectRuntime(File modFile) {
        return selectRuntime(modFile, false);
    }

    /**
     * @param directJar true when the user picked an arbitrary .jar through the
     *                  "Run .jar" entry point. Such archives (e.g. the OptiFine
     *                  1.21.11 installer) ship their UI as Java 8 bytecode but
     *                  also contain Java 21 classes, so the whole archive must
     *                  be scanned and Java 21 must be allowed.
     */
    public Runtime selectRuntime(File modFile, boolean directJar) {
        int javaVersion = getJavaVersion(modFile, directJar);
        if(javaVersion == -1) {
            finalErrorDialog(getString(R.string.execute_jar_failed_to_read_file));
            return null;
        }
        if (directJar) {
            return selectRuntimeForDirectJar(javaVersion);
        }
        String nearestRuntime = MultiRTUtils.getNearestJreName(javaVersion);
        if(nearestRuntime == null) {
            finalErrorDialog(getString(R.string.multirt_nocompatiblert, javaVersion));
            return null;
        }
        Runtime selectedRuntime = MultiRTUtils.forceReread(nearestRuntime);
        int selectedJavaVersion = Math.max(javaVersion, selectedRuntime.javaVersion);
        // The caciocavallo AWT shim only understands up to Java 17, BUT that cap
        // applies to the shim JVM — not to the user's runtime fleet. A Java 25
        // runtime merely happening to be "nearest" must never hard-block a .jar
        // that only needs <= 17: re-pick the best installed runtime the shim can run.
        if(selectedJavaVersion > 17) {
            Runtime compatibleRuntime = null;
            for (Runtime candidate : MultiRTUtils.getInstalledRuntimes()) {
                if (candidate == null) continue;
                if (candidate.javaVersion > 17 || candidate.javaVersion < javaVersion) continue;
                if (compatibleRuntime == null || candidate.javaVersion > compatibleRuntime.javaVersion) {
                    compatibleRuntime = candidate;
                }
            }
            if (compatibleRuntime != null) {
                Log.i("JavaGUILauncher", "Re-picked Java " + compatibleRuntime.javaVersion
                        + " for the .jar AWT shim (nearest was Java " + selectedJavaVersion + ")");
                return compatibleRuntime;
            }
            if (javaVersion > 17) {
                // The installer itself truly needs a newer JVM than the shim supports.
                finalErrorDialog(getString(R.string.execute_jar_incompatible_runtime, selectedJavaVersion));
            } else {
                // Shim-compatible .jar, but nothing <= 17 installed to run it with.
                finalErrorDialog(getString(R.string.execute_jar_no_compatible_runtime));
            }
            return null;
        }
        return selectedRuntime;
    }

    /**
     * Direct .jar execution is not limited by the <=17 installer cap: the same
     * caciocavallo 17 shim is what runs Minecraft on Java 21, so a jar that
     * actually needs 21 (OptiFine 1.21.11) can use the Java 21 runtime.
     * Prefer the smallest runtime >= the required version (21 when available),
     * and only fall back above 21 with an explicit warning.
     */
    private Runtime selectRuntimeForDirectJar(int javaVersion) {
        Runtime bestUpTo21 = null;
        Runtime bestNewer = null;
        for (Runtime candidate : MultiRTUtils.getInstalledRuntimes()) {
            if (candidate == null || candidate.javaVersion < javaVersion) continue;
            if (candidate.javaVersion <= 21) {
                if (bestUpTo21 == null || candidate.javaVersion < bestUpTo21.javaVersion) {
                    bestUpTo21 = candidate;
                }
            } else if (bestNewer == null || candidate.javaVersion < bestNewer.javaVersion) {
                bestNewer = candidate;
            }
        }
        Runtime chosen = bestUpTo21 != null ? bestUpTo21 : bestNewer;
        if (chosen == null) {
            finalErrorDialog(getString(R.string.multirt_nocompatiblert, javaVersion));
            return null;
        }
        if (chosen.javaVersion > 21) {
            Logger.appendToLog("Warning: no Java 21 runtime installed; trying "
                    + chosen.name + " (Java " + chosen.javaVersion
                    + "). The AWT shim is untested above Java 21.");
        }
        Runtime selected = MultiRTUtils.forceReread(chosen.name);
        Log.i("JavaGUILauncher", "Direct .jar needs Java " + javaVersion
                + "; selected " + selected.name + " (Java " + selected.javaVersion + ")");
        return selected;
    }

    private File findModPath(List<String> argList) {
        int argsSize = argList.size();
        for(int i = 0; i < argsSize; i++) {
            // Look for the -jar argument
            if(!argList.get(i).equals("-jar")) continue;
            int pathIndex = i+1;
            // Check if the supposed path is out of the argument bounds
            if(pathIndex >= argsSize) return null;
            // Use the path as a file
            return new File(argList.get(pathIndex));
        }
        return null;
    }

    private void startModInstaller(File modFile, String javaArgs) {
        startModInstaller(modFile, javaArgs, false);
    }

    private void startModInstaller(File modFile, String javaArgs, boolean directJar) {
        new Thread(() -> {
            try {
                // Maybe replace with more advanced arg parsing logic later
                List<String> argList = javaArgs != null ? Arrays.asList(javaArgs.split(" ")) : null;
                File selectedMod = modFile;
                if(selectedMod == null && argList != null) {
                    // If modFile is not specified directly, try to extract the -jar argument from the javaArgs
                    selectedMod = findModPath(argList);
                }
                Runtime selectedRuntime;
                if(selectedMod == null || DEFAULT_PREF.getBoolean("disable_autojre_select", false)) {
                    // If we are unable to find out the path to the mod or the user explicitly desires so, we use the default runtime
                    selectedRuntime = MultiRTUtils.forceReread(LauncherPreferences.PREF_DEFAULT_RUNTIME);
                }else {
                    // Autoselect it properly in the other case.
                    selectedRuntime = selectRuntime(selectedMod, directJar);
                    // If the selection failed, just return. The autoselect function has already shown the dialog.
                    if(selectedRuntime == null) return;
                }
                Logger.appendToLog("=== JAR RUNTIME: " + selectedRuntime.name
                        + " (Java " + selectedRuntime.javaVersion + ") ===");
                launchJavaRuntime(selectedRuntime, modFile, argList);
            } catch (Throwable th) {
                Logger.appendToLog("=== START MOD INSTALLER FAILED ===");
                Logger.appendToLog(Log.getStackTraceString(th));
                runOnUiThread(() -> Tools.showError(this, th, true));
            }
        }, "JREMainThread").start();
    }

    private void finalErrorDialog(CharSequence msg) {
        runOnUiThread(()-> new AlertDialog.Builder(this)
                .setTitle(R.string.global_error)
                .setMessage(msg)
                .setPositiveButton(android.R.string.ok, (d,w)->this.finish())
                .setCancelable(false)
                .show());
    }

    @Override
    public void onResume() {
        super.onResume();
        final int uiOptions = View.SYSTEM_UI_FLAG_HIDE_NAVIGATION;
        final View decorView = getWindow().getDecorView();
        decorView.setSystemUiVisibility(uiOptions);
    }



    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouch(View v, MotionEvent e) {
        boolean isDown;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: // 0
            case MotionEvent.ACTION_POINTER_DOWN: // 5
                isDown = true;
                break;
            case MotionEvent.ACTION_UP: // 1
            case MotionEvent.ACTION_CANCEL: // 3
            case MotionEvent.ACTION_POINTER_UP: // 6
                isDown = false;
                break;
            default:
                return false;
        }
        
        switch (v.getId()) {
            case R.id.installmod_mouse_pri:
                AWTInputBridge.sendMousePress(AWTInputEvent.BUTTON1_DOWN_MASK, isDown);
                break;
                
            case R.id.installmod_mouse_sec:
                AWTInputBridge.sendMousePress(AWTInputEvent.BUTTON3_DOWN_MASK, isDown);
                break;
        }
        if(isDown) switch(v.getId()) {
            case R.id.installmod_window_moveup:
                AWTInputBridge.nativeMoveWindow(0, -10);
                break;
            case R.id.installmod_window_movedown:
                AWTInputBridge.nativeMoveWindow(0, 10);
                break;
            case R.id.installmod_window_moveleft:
                AWTInputBridge.nativeMoveWindow(-10, 0);
                break;
            case R.id.installmod_window_moveright:
                AWTInputBridge.nativeMoveWindow(10, 0);
                break;
        }
        return true;
    }

    public void placeMouseAt(float x, float y) {
        mMousePointerImageView.setX(x);
        mMousePointerImageView.setY(y);
    }

    @SuppressWarnings("SuspiciousNameCombination")
    void sendScaledMousePosition(float x, float y){
        // Clamp positions to the borders of the usable view, then scale them
        x = androidx.core.math.MathUtils.clamp(x, mTextureView.getX(), mTextureView.getX() + mTextureView.getWidth());
        y = androidx.core.math.MathUtils.clamp(y, mTextureView.getY(), mTextureView.getY() + mTextureView.getHeight());

        AWTInputBridge.sendMousePos(
                (int) MathUtils.map(x, mTextureView.getX(), mTextureView.getX() + mTextureView.getWidth(), 0, AWTCanvasView.AWT_CANVAS_WIDTH),
                (int) MathUtils.map(y, mTextureView.getY(), mTextureView.getY() + mTextureView.getHeight(), 0, AWTCanvasView.AWT_CANVAS_HEIGHT)
                );
    }

    public void forceClose(View v) {
        Tools.dialogForceClose(this);
    }

    public void openLogOutput(View v) {
        mLoggerView.setVisibility(View.VISIBLE);
    }

    public void toggleVirtualMouse(View v) {
        mIsVirtualMouseEnabled = !mIsVirtualMouseEnabled;
        mTouchPad.setVisibility(mIsVirtualMouseEnabled ? View.VISIBLE : View.GONE);
        Toast.makeText(this,
                mIsVirtualMouseEnabled ? R.string.control_mouseon : R.string.control_mouseoff,
                Toast.LENGTH_SHORT).show();
    }

    public void launchJavaRuntime(Runtime runtime, File modFile, List<String> javaArgs) {
        JREUtils.redirectAndPrintJRELog();
        try {
            List<String> javaArgList = new ArrayList<>();
            // Enable Caciocavallo
            Tools.getCacioJavaArgs(javaArgList,runtime.javaVersion == 8, this);
            if(javaArgs != null) {
                javaArgList.addAll(javaArgs);
            }
            if(modFile != null) {
                javaArgList.add("-jar");
                javaArgList.add(modFile.getAbsolutePath());
            }
            
            if (LauncherPreferences.PREF_JAVA_SANDBOX) {
                Collections.reverse(javaArgList);
                javaArgList.add("-Xbootclasspath/a:" + Tools.DIR_DATA + "/security/pro-grade.jar");
                javaArgList.add("-Djava.security.manager=net.sourceforge.prograde.sm.ProGradeJSM");
                javaArgList.add("-Djava.security.policy=" + Tools.DIR_DATA + "/security/java_sandbox.policy");
                Collections.reverse(javaArgList);
            }

            // Every launch through this activity is an installer or a direct jar
            // (INTENT_EXTRA_JAR_PATH, modUri, or startModInstaller's -jar args),
            // and all of them need write access to the instance. ProGrade would
            // block that, so drop the sandbox flags before the JVM starts.
            int argCountBeforeStrip = javaArgList.size();
            JREUtils.stripSecuritySandboxArgs(javaArgList);
            if (javaArgList.size() != argCountBeforeStrip) {
                Logger.appendToLog("Info: removed ProGrade sandbox args for installer launch");
            }

            Logger.appendToLog("Info: Java arguments: " + Arrays.toString(javaArgList.toArray(new String[0])));

            File launchedJar = modFile;
            if (launchedJar == null && javaArgs != null) launchedJar = findModPath(javaArgs);
            Logger.appendToLog("=== LAUNCHING JAR: "
                    + (launchedJar != null ? launchedJar.getAbsolutePath() : "(no -jar)") + " ===");
            Logger.appendToLog("Using JVM: "
                    + MultiRTUtils.getRuntimeHome(runtime.name).getAbsolutePath());

            JREUtils.launchJavaVM(this, runtime,null,javaArgList, LauncherPreferences.PREF_CUSTOM_JAVA_ARGS);
        } catch (Throwable th) {
            Logger.appendToLog("=== JVM LAUNCH FAILED ===");
            Logger.appendToLog(Log.getStackTraceString(th));
            Tools.showError(this, th, true);
        }
    }

    public void toggleKeyboard(View view) {
        mTouchCharInput.switchKeyboardState();
    }
    public void performCopy(View view) {
        AWTInputBridge.sendKey(' ', AWTInputEvent.VK_CONTROL, 1);
        AWTInputBridge.sendKey(' ', AWTInputEvent.VK_C);
        AWTInputBridge.sendKey(' ', AWTInputEvent.VK_CONTROL, 0);
    }

    public void performPaste(View view) {
        AWTInputBridge.sendKey(' ', AWTInputEvent.VK_CONTROL, 1);
        AWTInputBridge.sendKey(' ', AWTInputEvent.VK_V);
        AWTInputBridge.sendKey(' ', AWTInputEvent.VK_CONTROL, 0);
    }

    public int getJavaVersion(File modFile) {
        return getJavaVersion(modFile, false);
    }

    /**
     * @param scanEveryClass when true, returns the highest class-file version
     *                       present in the archive rather than only the version
     *                       of the manifest's Main-Class. OptiFine 1.21.11 is
     *                       the motivating case: its installer UI is Java 8
     *                       bytecode, but the jar also carries Java 21 classes
     *                       that the installer can load, so main-class-only
     *                       detection picked a runtime that was too old.
     */
    public int getJavaVersion(File modFile, boolean scanEveryClass) {
        try (ZipFile zipFile = new ZipFile(modFile)){
            ZipEntry manifest = zipFile.getEntry("META-INF/MANIFEST.MF");
            if(manifest == null) return -1;

            String manifestString = Tools.read(zipFile.getInputStream(manifest));
            String mainClass = Tools.extractUntilCharacter(manifestString, "Main-Class:", '\n');
            if(mainClass == null) return -1;

            mainClass = mainClass.trim().replace('.', '/') + ".class";
            ZipEntry mainClassFile = zipFile.getEntry(mainClass);
            if(mainClassFile == null) return -1;

            int mainVersion = readClassVersion(zipFile, mainClassFile);
            if(mainVersion < 46) return -1;
            int requiredVersion = mainVersion;

            if (scanEveryClass) {
                Enumeration<? extends ZipEntry> entries = zipFile.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry entry = entries.nextElement();
                    if (!entry.getName().endsWith(".class")) continue;
                    int version = readClassVersion(zipFile, entry);
                    if (version > requiredVersion) requiredVersion = version;
                }
            }

            Log.i("JavaGUILauncher", "main class Java " + classVersionToJavaVersion(mainVersion)
                    + ", required Java " + classVersionToJavaVersion(requiredVersion)
                    + (scanEveryClass ? " (scanned every class)" : ""));
            return classVersionToJavaVersion(requiredVersion);
        }catch (Exception e) {
            Log.e("JavaVersion", "Exception thrown", e);
            return -1;
        }
    }

    /** Reads the major class-file version from an archive entry, or -1. */
    private static int readClassVersion(ZipFile zipFile, ZipEntry entry) {
        try (InputStream classStream = zipFile.getInputStream(entry)) {
            byte[] bytesWeNeed = new byte[8];
            int readCount = classStream.read(bytesWeNeed);
            if(readCount < 8) return -1;

            ByteBuffer byteBuffer = ByteBuffer.wrap(bytesWeNeed);
            if(byteBuffer.getInt() != 0xCAFEBABE) return -1;
            byteBuffer.getShort(); // minor version
            return byteBuffer.getShort() & 0xFFFF;
        } catch (IOException e) {
            return -1;
        }
    }

    public static int classVersionToJavaVersion(int majorVersion) {
        if(majorVersion < 46) return 2; // there isn't even an arm64 port of jre 1.1 (or anything before 1.8 in fact)
        return majorVersion - 44;
    }
}
