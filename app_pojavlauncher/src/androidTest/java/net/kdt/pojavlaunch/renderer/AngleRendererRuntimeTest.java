package net.kdt.pojavlaunch.renderer;

import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.os.Build;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

@RunWith(AndroidJUnit4.class)
public final class AngleRendererRuntimeTest {
    private static native String nativeProbe(String nativeLibraryDir, String mobileGluesConfigDir,
                                             int rendererMode);

    @Test
    public void bundledAngleInitializesThroughAngleAndMobileGlues() throws Exception {
        // Keep native loading inside the test body. Loading a large launcher JNI library
        // during test discovery can terminate the instrumentation process before JUnit
        // reports which test was being started.
        System.loadLibrary("pojavexec");
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String nativeDir = context.getApplicationInfo().nativeLibraryDir;
        File angleEgl = new File(nativeDir, "libEGL_angle.so");
        File angleGles = new File(nativeDir, "libGLESv2_angle.so");
        assertTrue("ANGLE EGL must be extracted to nativeLibraryDir", angleEgl.isFile() && angleEgl.canRead());
        assertTrue("ANGLE GLES must be extracted to nativeLibraryDir", angleGles.isFile() && angleGles.canRead());
        assertTrue("ANGLE 2.1.1 binaries require Android API 26 or newer", Build.VERSION.SDK_INT >= 26);

        String mobileGluesPath = new File(nativeDir, "libmobileglues.so").getAbsolutePath();
        assertTrue("MobileGlues must be packaged for the runtime test", new File(mobileGluesPath).isFile());
        File configDir = context.getDir("angle-mobileglues-smoke", Context.MODE_PRIVATE);
        File configFile = new File(configDir, "config.json");
        try (FileOutputStream output = new FileOutputStream(configFile)) {
            output.write("{\"enableANGLE\":3}".getBytes(StandardCharsets.UTF_8));
        }

        String ltwResult = nativeProbe(nativeDir, configDir.getAbsolutePath(), 2);
        assertTrue("LTW must map bundled ANGLE EGL and GLES libraries: " + ltwResult,
                ltwResult.contains("libEGL_angle.so") && ltwResult.contains("libGLESv2_angle.so"));

        String mobileGluesResult = nativeProbe(nativeDir, configDir.getAbsolutePath(), 1);
        assertTrue("MobileGlues must map the bundled ANGLE EGL and GLES libraries: " + mobileGluesResult,
                mobileGluesResult.contains("libEGL_angle.so")
                        && mobileGluesResult.contains("libGLESv2_angle.so"));

        String angleResult = nativeProbe(nativeDir, configDir.getAbsolutePath(), 0);
        assertTrue("ANGLE EGL must initialize an OpenGL ES context: " + angleResult,
                angleResult.toLowerCase().contains("angle"));
    }
}
