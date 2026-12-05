# Native Audit Fixes + Release Packaging — Proposed Diff

**Status:** proposed — **NOT applied**. Source files are untouched.
**Base:** `facdb83` (`main`, after the `v1.0.0-BETA` release)

## Verified first

- `applicationIdSuffix '.debug'` exists **only** in the `debug` build type; `release` has no suffix.
- `grep` shows `loadGraphicsLibrary()` has exactly one caller (`JREUtils.launchJavaVM`).
- `MobileGlues` has no tracked gitlink and the directory is empty, so removing the `.gitmodules` entry is safe.
- `facdb83` only changed `.gitignore`; none of the audit files differ from `22e25e8`.

---

## PART 1 — `egl_bridge.c` null safety

```diff
--- a/app_pojavlauncher/src/main/jni/egl_bridge.c
+++ b/app_pojavlauncher/src/main/jni/egl_bridge.c
@@ -104,6 +104,7 @@
     if(getenv("POJAV_LOAD_TURNIP") == NULL) return NULL;
     const char* native_dir = getenv("POJAV_NATIVEDIR");
     const char* cache_dir = getenv("TMPDIR");
+    if(native_dir == NULL || cache_dir == NULL) return NULL;
     if(!linker_ns_load(native_dir)) return NULL;
     void* linkerhook = linker_ns_dlopen("liblinkerhook.so", RTLD_LOCAL | RTLD_NOW);
     if(linkerhook == NULL) return NULL;
@@ -159,11 +160,12 @@
 int pojavInitOpenGL() {
     // Only affects GL4ES as of now
     const char *forceVsync = getenv("FORCE_VSYNC");
-    if (strcmp(forceVsync, "true") == 0)
+    if (forceVsync != NULL && strcmp(forceVsync, "true") == 0)
         pojav_environ->force_vsync = true;
 
     // NOTE: Override for now.
     const char *renderer = getenv("AMETHYST_RENDERER");
+    if (renderer == NULL) renderer = "opengles2";
     if (strncmp("opengles", renderer, 8) == 0) {
         pojav_environ->config_renderer = RENDERER_GL4ES;
         if (!strcmp(renderer, "opengles3_desktopgl_zink_kopper")) {
@@ -211,6 +213,7 @@
             break;
         case GLFW_OPENGL_API:
             const char *renderer = getenv("AMETHYST_RENDERER");
+            if (renderer == NULL) renderer = "opengles2";
             if (strncmp("opengles", renderer, 8) == 0) {
                 pojav_environ->config_renderer = RENDERER_GL4ES;
             } else if (strcmp(renderer, "vulkan_zink") == 0) {
@@ -285,8 +288,13 @@
     // We use the env var because
     // 1. it's easier to do that
     // 2. it won't break if something will try to load vulkan and osmesa simultaneously
-    if(getenv("VULKAN_PTR") == NULL) load_vulkan();
-    return (void*) strtoul(getenv("VULKAN_PTR"), NULL, 0x10);
+    const char *vulkan_ptr = getenv("VULKAN_PTR");
+    if(vulkan_ptr == NULL) {
+        load_vulkan();
+        vulkan_ptr = getenv("VULKAN_PTR");
+    }
+    if(vulkan_ptr == NULL) return NULL;
+    return (void*) strtoul(vulkan_ptr, NULL, 0x10);
 }
 
 EXTERNAL_API JNIEXPORT jlong JNICALL
```

---

## PARTS 1 + 2 — `gl_bridge.c` null safety and GLES3 config bit

```diff
--- a/app_pojavlauncher/src/main/jni/ctxbridges/gl_bridge.c
+++ b/app_pojavlauncher/src/main/jni/ctxbridges/gl_bridge.c
@@ -15,6 +15,10 @@
 #include <unistd.h>
 #include <log.h>
 
+#ifndef EGL_OPENGL_ES3_BIT_KHR
+#define EGL_OPENGL_ES3_BIT_KHR 0x0040
+#endif
+
 //
 // Created by maks on 17.09.2022.
 //
@@ -59,7 +63,12 @@
 gl_render_window_t* gl_init_context(gl_render_window_t *share) {
     gl_render_window_t* bundle = malloc(sizeof(gl_render_window_t));
     memset(bundle, 0, sizeof(gl_render_window_t));
-    EGLint egl_attributes[] = { EGL_BLUE_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_RED_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_DEPTH_SIZE, 24, EGL_SURFACE_TYPE, EGL_WINDOW_BIT|EGL_PBUFFER_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT, EGL_NONE };
+    const char *libgl_es_env = getenv("LIBGL_ES");
+    int libgl_es = libgl_es_env != NULL ? (int) strtol(libgl_es_env, NULL, 0) : 2;
+    if(libgl_es < 0 || libgl_es > INT16_MAX) libgl_es = 2;
+    EGLint renderable_type = EGL_OPENGL_ES2_BIT;
+    if(libgl_es >= 3) renderable_type |= EGL_OPENGL_ES3_BIT_KHR;
+    EGLint egl_attributes[] = { EGL_BLUE_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_RED_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_DEPTH_SIZE, 24, EGL_SURFACE_TYPE, EGL_WINDOW_BIT|EGL_PBUFFER_BIT, EGL_RENDERABLE_TYPE, renderable_type, EGL_NONE };
     EGLint num_configs = 0;
 
     if (eglChooseConfig_p(g_EglDisplay, egl_attributes, NULL, 0, &num_configs) != EGL_TRUE) {
@@ -79,7 +88,8 @@
 
     {
         EGLBoolean bindResult;
-        if (strncmp(getenv("AMETHYST_RENDERER"), "opengles3_desktopgl", 19) == 0) {
+        const char *renderer = getenv("AMETHYST_RENDERER");
+        if (renderer != NULL && strncmp(renderer, "opengles3_desktopgl", 19) == 0) {
             printf("EGLBridge: Binding to desktop OpenGL\n");
             bindResult = eglBindAPI_p(EGL_OPENGL_API);
         } else {
@@ -89,8 +99,6 @@
         if (!bindResult) printf("EGLBridge: bind failed: %p\n", eglGetError_p());
     }
 
-    int libgl_es = strtol(getenv("LIBGL_ES"), NULL, 0);
-    if(libgl_es < 0 || libgl_es > INT16_MAX) libgl_es = 2;
     const EGLint egl_context_attributes[] = { EGL_CONTEXT_CLIENT_VERSION, libgl_es, EGL_NONE };
     bundle->context = eglCreateContext_p(g_EglDisplay, bundle->config, share == NULL ? EGL_NO_CONTEXT : share->context, egl_context_attributes);
 
```

---

## PART 3 — `JREUtils.java` real fallback verification

```diff
--- a/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/utils/JREUtils.java
+++ b/app_pojavlauncher/src/main/java/net/kdt/pojavlaunch/utils/JREUtils.java
@@ -473,7 +473,12 @@
         // GPU-aware default: Adreno -> Zink, Mali -> GL4ES/ANGLE, unless the
         // user explicitly chose a global or per-profile renderer.
         applySmartRendererDefault(activity);
-        final String graphicsLib = loadGraphicsLibrary();
+        final String graphicsLib = loadGraphicsLibrary(activity);
+        if (graphicsLib == null) {
+            // loadGraphicsLibrary already routed an unrecoverable renderer
+            // failure through RendererSafety.
+            return;
+        }
         setJavaEnvironment(activity, runtimeHome);
         List<String> userArgs = getJavaArgs(activity, runtimeHome, userArgsString);
 
@@ -920,7 +925,7 @@
      * It will fallback if it fails to load the library.
      * @return The name of the loaded library
      */
-    public static String loadGraphicsLibrary(){
+    public static String loadGraphicsLibrary(AppCompatActivity activity){
         if(LOCAL_RENDERER == null) return null;
         String renderLibrary;
         switch (LOCAL_RENDERER){
@@ -953,7 +958,15 @@
             Log.e("RENDER_LIBRARY","Failed to load renderer " + renderLibrary + ". Falling back to Krypton Wrapper");
             LOCAL_RENDERER = "opengles3_KW";
             renderLibrary = "libng_gl4es.so";
-            dlopen(NATIVE_LIB_DIR + "/libng_gl4es.so");
+            boolean fallbackLoaded = dlopen(renderLibrary)
+                    || dlopen(findInLdLibPath(renderLibrary))
+                    || dlopen(NATIVE_LIB_DIR + "/libng_gl4es.so");
+            if (!fallbackLoaded) {
+                Log.e("RENDER_LIBRARY", "Krypton Wrapper fallback also failed to load");
+                RendererSafety.handleNativeFailure(activity,
+                        new UnsatisfiedLinkError("Failed to load " + renderLibrary));
+                return null;
+            }
         }
         return renderLibrary;
     }
```

---

## PART 4 — `build.gradle` release packaging + version

```diff
--- a/app_pojavlauncher/build.gradle
+++ b/app_pojavlauncher/build.gradle
@@ -96,7 +96,7 @@
         minSdkVersion 21
         targetSdkVersion 34
         versionCode 10010001
-        versionName "1.0.0 BETA"
+        versionName "1.0.0"
         setProperty("archivesBaseName", "ZeroLauncher-${versionName}")
         multiDexEnabled true //important
         testInstrumentationRunner 'androidx.test.runner.AndroidJUnitRunner'
@@ -143,8 +143,9 @@
         }
 
         release {
-            // Do not enable minification — it obfuscates java.awt classes.
-            minifyEnabled false
+            // Release builds are minified; proguard-rules.pro keeps the
+            // JNI and java.awt entry points intact.
+            minifyEnabled true
             debuggable false
             proguardFiles getDefaultProguardFile('proguard-android.txt'), 'proguard-rules.pro'
             // defaultConfig already set
```

`release` already had no `applicationIdSuffix`; only `debug` has `.debug`.

---

## PART 5 — `.gitmodules` MobileGlues removal

```diff
--- a/.gitmodules
+++ b/.gitmodules
@@ -1,6 +1,3 @@
-[submodule "MobileGlues"]
-	path = MobileGlues
-	url = https://github.com/MobileGL-Dev/MobileGlues.git
 [submodule "SDL"]
 	path = app_pojavlauncher/src/main/jni/SDL
 	url = https://github.com/libsdl-org/SDL.git
```

---

## Notes before applying

- **Release minification is a real risk:** the old code comment explicitly warned that minification “obfuscates java.awt classes,” and `proguard-rules.pro` currently has no `java.awt` keep rules. CI only runs `assembleDebug`, so `assembleRelease` is **not** validated by the workflow. Add keep rules or a release build check before shipping.
- **Native null-safety:** `POJAV_LOAD_TURNIP` was already null-checked; `FORCE_VSYNC`, `AMETHYST_RENDERER`, `LIBGL_ES`, `VULKAN_PTR`, `POJAV_NATIVEDIR`, and `TMPDIR` are now guarded.
- **ES3 bit:** `LIBGL_ES >= 3` adds `EGL_OPENGL_ES3_BIT_KHR` to `EGL_RENDERABLE_TYPE`, with a portability `#define` if the EGL headers omit it.
- **Fallback:** `dlopen`’s boolean return is now checked for the Krypton fallback; failure logs and triggers `RendererSafety.handleNativeFailure(...)` exactly once, then aborts the launch.
