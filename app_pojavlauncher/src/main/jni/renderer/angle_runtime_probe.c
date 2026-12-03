#include <jni.h>
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES2/gl2.h>
#include <dlfcn.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

static char result[8192];

static int append_error(const char *stage, const char *detail) {
    snprintf(result, sizeof(result), "%s failed: %s", stage, detail ? detail : "unknown error");
    return 0;
}

static int run_egl_probe(const char *native_dir, const char *mg_dir, int renderer_mode) {
    char library_path[1024];
    if (renderer_mode == 1) {
        if (!native_dir || !mg_dir) return append_error("arguments", "missing MobileGlues paths");
        setenv("MG_DIR_PATH", mg_dir, 1);
        setenv("MG_ANGLE_DIR", native_dir, 1);
        setenv("LIBGL_ES", "3", 1);
        snprintf(library_path, sizeof(library_path), "%s/libmobileglues.so", native_dir);
    } else if (renderer_mode == 2) {
        if (!native_dir) return append_error("arguments", "missing LTW native library path");
        char angle_egl_path[1024];
        snprintf(angle_egl_path, sizeof(angle_egl_path), "%s/libEGL_angle.so", native_dir);
        setenv("LIBGL_EGL", angle_egl_path, 1);
        setenv("LIBGL_ES", "3", 1);
        snprintf(library_path, sizeof(library_path), "%s/libltw.so", native_dir);
    } else {
        snprintf(library_path, sizeof(library_path), "%s/libEGL_angle.so", native_dir);
    }

    void *library = dlopen(library_path, RTLD_NOW | RTLD_GLOBAL);
    if (!library) return append_error("dlopen", dlerror());

    EGLDisplay (*get_display)(EGLNativeDisplayType) =
            (EGLDisplay (*)(EGLNativeDisplayType)) dlsym(library, "eglGetDisplay");
    EGLBoolean (*initialize)(EGLDisplay, EGLint *, EGLint *) =
            (EGLBoolean (*)(EGLDisplay, EGLint *, EGLint *)) dlsym(library, "eglInitialize");
    EGLBoolean (*choose_config)(EGLDisplay, const EGLint *, EGLConfig *, EGLint, EGLint *) =
            (EGLBoolean (*)(EGLDisplay, const EGLint *, EGLConfig *, EGLint, EGLint *)) dlsym(library, "eglChooseConfig");
    EGLBoolean (*bind_api)(EGLenum) = (EGLBoolean (*)(EGLenum)) dlsym(library, "eglBindAPI");
    EGLSurface (*create_pbuffer)(EGLDisplay, EGLConfig, const EGLint *) =
            (EGLSurface (*)(EGLDisplay, EGLConfig, const EGLint *)) dlsym(library, "eglCreatePbufferSurface");
    EGLContext (*create_context)(EGLDisplay, EGLConfig, EGLContext, const EGLint *) =
            (EGLContext (*)(EGLDisplay, EGLConfig, EGLContext, const EGLint *)) dlsym(library, "eglCreateContext");
    EGLBoolean (*make_current)(EGLDisplay, EGLSurface, EGLSurface, EGLContext) =
            (EGLBoolean (*)(EGLDisplay, EGLSurface, EGLSurface, EGLContext)) dlsym(library, "eglMakeCurrent");
    EGLBoolean (*destroy_context)(EGLDisplay, EGLContext) =
            (EGLBoolean (*)(EGLDisplay, EGLContext)) dlsym(library, "eglDestroyContext");
    EGLBoolean (*destroy_surface)(EGLDisplay, EGLSurface) =
            (EGLBoolean (*)(EGLDisplay, EGLSurface)) dlsym(library, "eglDestroySurface");
    EGLBoolean (*terminate)(EGLDisplay) = (EGLBoolean (*)(EGLDisplay)) dlsym(library, "eglTerminate");
    __eglMustCastToProperFunctionPointerType (*get_proc_address)(const char *) =
            (__eglMustCastToProperFunctionPointerType (*)(const char *)) dlsym(library, "eglGetProcAddress");
    if (!get_display || !initialize || !choose_config || !bind_api || !create_pbuffer
            || !create_context || !make_current || !destroy_context || !destroy_surface
            || !terminate || !get_proc_address) return append_error("EGL symbols", dlerror());

    EGLDisplay display = get_display(EGL_DEFAULT_DISPLAY);
    EGLint major = 0, minor = 0;
    if (display == EGL_NO_DISPLAY || !initialize(display, &major, &minor))
        return append_error("eglInitialize", "no ANGLE/MobileGlues display");

    const EGLint config_attributes[] = {
            EGL_SURFACE_TYPE, EGL_PBUFFER_BIT,
            EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT | 0x40 /* EGL_OPENGL_ES3_BIT_KHR */,
            EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
            EGL_NONE
    };
    EGLConfig config = NULL;
    EGLint config_count = 0;
    if (!bind_api(EGL_OPENGL_ES_API)
            || !choose_config(display, config_attributes, &config, 1, &config_count)
            || config_count < 1) return append_error("eglChooseConfig", "no GLES3 pbuffer config");

    const EGLint pbuffer_attributes[] = {EGL_WIDTH, 16, EGL_HEIGHT, 16, EGL_NONE};
    const EGLint context_attributes[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
    EGLSurface surface = create_pbuffer(display, config, pbuffer_attributes);
    EGLContext context = create_context(display, config, EGL_NO_CONTEXT, context_attributes);
    if (surface == EGL_NO_SURFACE || context == EGL_NO_CONTEXT
            || !make_current(display, surface, surface, context))
        return append_error("EGL context", "could not create and make a GLES3 pbuffer current");

    const GLubyte *(*get_string)(GLenum) =
            (const GLubyte *(*)(GLenum)) get_proc_address("glGetString");
    if (!get_string) return append_error("glGetString", "ANGLE/MobileGlues did not expose glGetString");
    const GLubyte *renderer = get_string(GL_RENDERER);
    const GLubyte *version = get_string(GL_VERSION);
    if (!renderer || !version) return append_error("glGetString", "no current GLES context");

    FILE *maps = fopen("/proc/self/maps", "r");
    if (!maps) return append_error("/proc/self/maps", "unable to inspect loaded EGL/GLES images");
    char line[2048];
    int has_egl_angle = 0, has_gles_angle = 0;
    while (fgets(line, sizeof(line), maps)) {
        if (strstr(line, "libEGL_angle.so")) has_egl_angle = 1;
        if (strstr(line, "libGLESv2_angle.so")) has_gles_angle = 1;
    }
    fclose(maps);

    snprintf(result, sizeof(result), "GL_RENDERER=%s; GL_VERSION=%s; ANGLE_EGL_mapped=%d; ANGLE_GLES_mapped=%d",
             renderer, version, has_egl_angle, has_gles_angle);
    if (!destroy_context(display, context) || !destroy_surface(display, surface) || !terminate(display))
        return append_error("EGL cleanup", "failed to release the smoke-test context");
    if (!has_egl_angle || !has_gles_angle)
        return append_error("ANGLE mapping", "both ANGLE libraries were not present in the process maps");
    return 1;
}

JNIEXPORT jstring JNICALL
Java_net_kdt_pojavlaunch_renderer_AngleRendererRuntimeTest_nativeProbe(
        JNIEnv *env, jclass clazz, jstring native_dir_value, jstring mg_dir_value,
        jint renderer_mode) {
    const char *native_dir = (*env)->GetStringUTFChars(env, native_dir_value, NULL);
    const char *mg_dir = (*env)->GetStringUTFChars(env, mg_dir_value, NULL);
    int ok = run_egl_probe(native_dir, mg_dir, renderer_mode);
    (*env)->ReleaseStringUTFChars(env, native_dir_value, native_dir);
    (*env)->ReleaseStringUTFChars(env, mg_dir_value, mg_dir);
    if (!ok) {
        jclass exception = (*env)->FindClass(env, "java/lang/AssertionError");
        (*env)->ThrowNew(env, exception, result);
        return NULL;
    }
    return (*env)->NewStringUTF(env, result);
}
