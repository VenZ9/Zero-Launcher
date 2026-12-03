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
    public void bundledAngleInitializesThroughLtwAndMobileGlues() throws Exception {
        System.loadLibrary("renderer_probe");
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String nativeDir = context.getApplicationInfo().nativeLibraryDir;
        File angleEgl = new File(nativeDir, "libEGL_angle.so");
        File angleGles = new File(nativeDir, "libGLESv2_angle.so");
        assertTrue("ANGLE EGL must be extracted to nativeLibraryDir", angleEgl.isFile() && angleEgl.canRead());
        assertTrue("ANGLE GLES must be extracted to nativeLibraryDir", angleGles.isFile() && angleGles.canRead());
        assertTrue("Bundled ANGLE requires Android API 26 or newer", Build.VERSION.SDK_INT >= 26);
        assertTrue("LTW must be packaged", new File(nativeDir, "libltw.so").isFile());
        assertTrue("MobileGlues must be packaged", new File(nativeDir, "libmobileglues.so").isFile());

        File configDir = context.getDir("renderer-smoke-mobileglues", Context.MODE_PRIVATE);
        File configFile = new File(configDir, "config.json");
        try (FileOutputStream output = new FileOutputStream(configFile)) {
            output.write("{\"enableANGLE\":3}".getBytes(StandardCharsets.UTF_8));
        }

        String ltwResult = nativeProbe(nativeDir, configDir.getAbsolutePath(), 2);
        assertTrue("LTW must initialize a GLES context with the bundled ANGLE pair: " + ltwResult,
                ltwResult.contains("ANGLE_EGL_mapped=1") && ltwResult.contains("ANGLE_GLES_mapped=1"));

        String mobileGluesResult = nativeProbe(nativeDir, configDir.getAbsolutePath(), 1);
        assertTrue("MobileGlues must borrow the bundled ANGLE pair: " + mobileGluesResult,
                mobileGluesResult.contains("ANGLE_EGL_mapped=1")
                        && mobileGluesResult.contains("ANGLE_GLES_mapped=1"));

        String angleResult = nativeProbe(nativeDir, configDir.getAbsolutePath(), 0);
        assertTrue("ANGLE must initialize a GLES context: " + angleResult,
                angleResult.contains("ANGLE_EGL_mapped=1")
                        && angleResult.contains("ANGLE_GLES_mapped=1"));
    }
}
