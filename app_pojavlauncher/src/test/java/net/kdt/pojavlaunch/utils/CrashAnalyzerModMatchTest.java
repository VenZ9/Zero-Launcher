package net.kdt.pojavlaunch.utils;

import static org.junit.Assert.*;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.file.Files;

public class CrashAnalyzerModMatchTest {

    @Rule
    public TemporaryFolder tempDir = new TemporaryFolder();

    @Test
    public void exactJarNameInLogWins() throws Exception {
        File dir = tempDir.newFolder("mods");
        File sodium = new File(dir, "sodium-fabric-0.5.1.jar");
        Files.write(sodium.toPath(), new byte[]{1});
        File iris = new File(dir, "iris-1.7.5.jar");
        Files.write(iris.toPath(), new byte[]{1});

        String log = "java.lang.RuntimeException: mixin apply failed\n"
                + "\tat net.caffeinemc.mods.sodium...\n"
                + "Caused by: Mod resolution encountered an incompatible mod set\n"
                + "  mod file: /data/minecraft/mods/sodium-fabric-0.5.1.jar\n";
        CrashAnalyzer.Result result = CrashAnalyzer.analyse(log, 1);
        File suspect = CrashAnalyzer.findSuspectMod(log, dir, result);

        assertNotNull(suspect);
        assertEquals("sodium-fabric-0.5.1.jar", suspect.getName());
        assertEquals("sodium-fabric-0.5.1.jar", result.suspectModName);
        assertFalse(result.suspectModDisabled);
    }

    @Test
    public void culpritClassMapsToModToken() throws Exception {
        File dir = tempDir.newFolder("mods2");
        File iris = new File(dir, "iris-1.7.5.jar");
        Files.write(iris.toPath(), new byte[]{1});

        String log = "java.lang.NoSuchMethodError: net.irisshaders.iris.pipeline.Pipeline.b()V\n"
                + "\tat net.irisshaders.iris.pipeline.Pipeline.b(Pipeline.java:10)\n";
        CrashAnalyzer.Result result = CrashAnalyzer.analyse(log, 1);
        File suspect = CrashAnalyzer.findSuspectMod(log, dir, result);

        assertNotNull(suspect);
        assertEquals("iris-1.7.5.jar", suspect.getName());
    }

    @Test
    public void noModsFolderMeansNoSuspect() {
        String log = "java.lang.OutOfMemoryError: Java heap space";
        CrashAnalyzer.Result result = CrashAnalyzer.analyse(log, 1);
        assertNull(CrashAnalyzer.findSuspectMod(log, null, result));
        assertNull(CrashAnalyzer.findSuspectMod(log, new File("/does/not/exist"), result));
    }
}
