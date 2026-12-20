#define _GNU_SOURCE
#include <EGL/egl.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <string.h>
#include <malloc.h>
#include <stdlib.h>
#include <dlfcn.h>
#include <pthread.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <environ/environ.h>
#include "gl_bridge.h"
#include "egl_loader.h"

#define TAG __FILE_NAME__
#include <unistd.h>
#include <log.h>

#ifndef EGL_OPENGL_ES3_BIT_KHR
#define EGL_OPENGL_ES3_BIT_KHR 0x0040
#endif

//
// Created by maks on 17.09.2022.
//

static __thread gl_render_window_t* currentBundle;
static EGLDisplay g_EglDisplay;

bool gl_init() {
    if(!dlsym_EGL()) return false;
    g_EglDisplay = eglGetDisplay_p(EGL_DEFAULT_DISPLAY);
    if (g_EglDisplay == EGL_NO_DISPLAY) {
        LOGE("%s", "eglGetDisplay_p(EGL_DEFAULT_DISPLAY) returned EGL_NO_DISPLAY");
        return false;
    }
    if (eglInitialize_p(g_EglDisplay, 0, 0) != EGL_TRUE) {
        LOGE("eglInitialize_p() failed: %04x", eglGetError_p());
        return false;
    }
    return true;
}

gl_render_window_t* gl_get_current() {
    return currentBundle;
}

static void gl4esi_get_display_dimensions(int* width, int* height) {
    if(currentBundle == NULL) goto zero;
    EGLSurface surface = currentBundle->surface;
    // Fetch dimensions from the EGL surface - the most reliable way
    EGLBoolean result_width = eglQuerySurface_p(g_EglDisplay, surface, EGL_WIDTH, width);
    EGLBoolean result_height = eglQuerySurface_p(g_EglDisplay, surface, EGL_HEIGHT, height);
    if(!result_width || !result_height) goto zero;
    return;

    zero:
    // No idea what to do, but feeding gl4es incorrect or non-initialized dimensions may be
    // a bad idea. Set to zero in case of errors.
    *width = 0;
    *height = 0;
}

gl_render_window_t* gl_init_context(gl_render_window_t *share) {
    gl_render_window_t* bundle = malloc(sizeof(gl_render_window_t));
    memset(bundle, 0, sizeof(gl_render_window_t));
    const char *libgl_es_env = getenv("LIBGL_ES");
    int libgl_es = libgl_es_env != NULL ? (int) strtol(libgl_es_env, NULL, 0) : 2;
    if(libgl_es < 0 || libgl_es > INT16_MAX) libgl_es = 2;
    EGLint renderable_type = EGL_OPENGL_ES2_BIT;
    if(libgl_es >= 3) renderable_type |= EGL_OPENGL_ES3_BIT_KHR;
    EGLint egl_attributes[] = { EGL_BLUE_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_RED_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_DEPTH_SIZE, 24, EGL_SURFACE_TYPE, EGL_WINDOW_BIT|EGL_PBUFFER_BIT, EGL_RENDERABLE_TYPE, renderable_type, EGL_NONE };
    EGLint num_configs = 0;

    if (eglChooseConfig_p(g_EglDisplay, egl_attributes, NULL, 0, &num_configs) != EGL_TRUE) {
        LOGE("eglChooseConfig_p() failed: %04x", eglGetError_p());
        free(bundle);
        return NULL;
    }
    if (num_configs == 0) {
        LOGE("%s", "eglChooseConfig_p() found no matching config");
        free(bundle);
        return NULL;
    }

    // Get the first matching config
    eglChooseConfig_p(g_EglDisplay, egl_attributes, &bundle->config, 1, &num_configs);
    eglGetConfigAttrib_p(g_EglDisplay, bundle->config, EGL_NATIVE_VISUAL_ID, &bundle->format);

    {
        EGLBoolean bindResult;
        const char *renderer = getenv("AMETHYST_RENDERER");
        if (renderer != NULL && strncmp(renderer, "opengles3_desktopgl", 19) == 0) {
            printf("EGLBridge: Binding to desktop OpenGL\n");
            bindResult = eglBindAPI_p(EGL_OPENGL_API);
        } else {
            printf("EGLBridge: Binding to OpenGL ES\n");
            bindResult = eglBindAPI_p(EGL_OPENGL_ES_API);
        }
        if (!bindResult) printf("EGLBridge: bind failed: %p\n", eglGetError_p());
    }

    const EGLint egl_context_attributes[] = { EGL_CONTEXT_CLIENT_VERSION, libgl_es, EGL_NONE };
    bundle->context = eglCreateContext_p(g_EglDisplay, bundle->config, share == NULL ? EGL_NO_CONTEXT : share->context, egl_context_attributes);

    if (bundle->context == EGL_NO_CONTEXT) {
        LOGE("eglCreateContext_p() finished with error: %04x", eglGetError_p());
        free(bundle);
        return NULL;
    }
    return bundle;
}

void gl_swap_surface(gl_render_window_t* bundle) {
    /*
     * In some cases (see MinecraftGLSurface.start(), android kills the surface automatically for
     * us, if we try to release/destroy it, we SIGSEGV. Check if we are -19x-19 or some other
     * invalid value and skip the release because Android decided to handle releasing it for us.
     * This goes against every piece of documentation I have ever seen but who actually reads those?
     *
     * Some drivers take forever to properly destroy the surface, they do it part at a time or
     * some other garbage while SIGSEGVing us if we try releasing while they're in the middle of
     * turning the surface dead. This makes the width and height make it look valid when it actually
     * isn't so we wait for them and hope there is no race condition of both us and Android trying
     * to release the surface. This seems driver dependent as AVD and Waydroid do not need 0.75s
     * to set the bloody height and width to their proper values. They just do it, instantly.
     */
    usleep(750000); // An overkill amount of time to wait for a surface to finish dying
    int32_t nativeWindowWidth = ANativeWindow_getWidth(pojav_environ->pojavWindow);
    int32_t nativeWindowHeight = ANativeWindow_getHeight(pojav_environ->pojavWindow);
    if ((nativeWindowWidth > 0) || (nativeWindowHeight > 0)) {
        LOGI("Native surface dimensions (%d x %d)\n",
             nativeWindowWidth, nativeWindowHeight);
        if (bundle->nativeSurface != NULL) {
            ANativeWindow_release(bundle->nativeSurface);
        }
        if (bundle->surface != NULL) eglDestroySurface_p(g_EglDisplay, bundle->surface);
    } else {
        LOGW("Native surface dimensions (%d x %d) are invalid! Assuming given nativeSurface is bad.\n",
             nativeWindowWidth, nativeWindowHeight);
    }
    if(bundle->newNativeSurface != NULL) {
        LOGI("Switching to new native surface");
        bundle->nativeSurface = bundle->newNativeSurface;
        bundle->newNativeSurface = NULL;
        ANativeWindow_acquire(bundle->nativeSurface);
        ANativeWindow_setBuffersGeometry(bundle->nativeSurface, 0, 0, bundle->format);
        bundle->surface = eglCreateWindowSurface_p(g_EglDisplay, bundle->config, bundle->nativeSurface, NULL);
    }else{
        LOGI("No new native surface, switching to 1x1 pbuffer");
        bundle->nativeSurface = NULL;
        const EGLint pbuffer_attrs[] = {EGL_WIDTH, 1 , EGL_HEIGHT, 1, EGL_NONE};
        bundle->surface = eglCreatePbufferSurface_p(g_EglDisplay, bundle->config, pbuffer_attrs);
    }
    //eglMakeCurrent_p(g_EglDisplay, bundle->surface, bundle->surface, bundle->context);
}

void gl_make_current(gl_render_window_t* bundle) {

    if(bundle == NULL) {
        if(eglMakeCurrent_p(g_EglDisplay, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT)) {
            currentBundle = NULL;
        }
        return;
    }
    bool hasSetMainWindow = false;
    if(pojav_environ->mainWindowBundle == NULL) {
        pojav_environ->mainWindowBundle = (basic_render_window_t*)bundle;
        LOGI("Main window bundle is now %p", pojav_environ->mainWindowBundle);
        pojav_environ->mainWindowBundle->newNativeSurface = pojav_environ->pojavWindow;
        hasSetMainWindow = true;
    }
    LOGI("Making current, surface=%p, nativeSurface=%p, newNativeSurface=%p", bundle->surface, bundle->nativeSurface, bundle->newNativeSurface);
    if(bundle->surface == NULL) { //it likely will be on the first run
        gl_swap_surface(bundle);
    }
    if(eglMakeCurrent_p(g_EglDisplay, bundle->surface, bundle->surface, bundle->context)) {
        currentBundle = bundle;
    }else {
        if(hasSetMainWindow) {
            pojav_environ->mainWindowBundle->newNativeSurface = NULL;
            gl_swap_surface((gl_render_window_t*)pojav_environ->mainWindowBundle);
            pojav_environ->mainWindowBundle = NULL;
        }
        LOGE("eglMakeCurrent returned with error: %04x", eglGetError_p());
    }

}

/* CS: cumulative presented-frame counter shared with egl_bridge.c (FpsCounter.
 * getTotalPresents). The osmesa bridge already bumps it; the EGL bridge (gl4es /
 * Zink — the common path) never did, so every "first frame" latch in the
 * launcher UI (boot log, launch stage, game-state controller) stayed armed
 * until its hard cap. */
extern volatile uint64_t g_csPresentsTotal;

void gl_swap_buffers() {
    if(currentBundle->state == STATE_RENDERER_NEW_WINDOW) {
        eglMakeCurrent_p(g_EglDisplay, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT); //detach everything to destroy the old EGLSurface
        gl_swap_surface(currentBundle);
        eglMakeCurrent_p(g_EglDisplay, currentBundle->surface, currentBundle->surface, currentBundle->context);
        currentBundle->state = STATE_RENDERER_ALIVE;
    }
    if(currentBundle->surface != NULL)
        if(!eglSwapBuffers_p(g_EglDisplay, currentBundle->surface) && eglGetError_p() == EGL_BAD_SURFACE) {
            eglMakeCurrent_p(g_EglDisplay, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
            currentBundle->newNativeSurface = NULL;
            gl_swap_surface(currentBundle);
            eglMakeCurrent_p(g_EglDisplay, currentBundle->surface, currentBundle->surface, currentBundle->context);
            LOGI("The window has died, awaiting window change");
    }
    g_csPresentsTotal++; // a frame was presented on this bridge

}

void gl_setup_window() {
    if(pojav_environ->mainWindowBundle != NULL) {
        LOGI("Main window bundle is not NULL, changing state");
        pojav_environ->mainWindowBundle->state = STATE_RENDERER_NEW_WINDOW;
        pojav_environ->mainWindowBundle->newNativeSurface = pojav_environ->pojavWindow;
    }
}

// Its not in a .h file because it is shared with osm_bridge.c (same pattern).
extern void setNativeWindowSwapInterval(struct ANativeWindow* nativeWindow, int swapInterval);

void gl_swap_interval(int swapInterval) {
    if(pojav_environ->force_vsync) {
        if(swapInterval != 1) LOGI("VSync forced: clamping swap interval %d -> 1", swapInterval);
        swapInterval = 1;
    }

    eglSwapInterval_p(g_EglDisplay, swapInterval);

    // Some OEM drivers silently clamp eglSwapInterval() to >= 1 — that was the
    // exact "FPS stuck at 60/120 even on Unlimited" bug. When the game asks
    // for UNLIMITED (0), drive the interval straight into the native window
    // as well, so the request is honored on every driver.
    if(swapInterval == 0
       && pojav_environ->mainWindowBundle != NULL
       && pojav_environ->mainWindowBundle->nativeSurface != NULL) {
        LOGI("Unlimited FPS requested: forcing native window swap interval 0");
        setNativeWindowSwapInterval(pojav_environ->mainWindowBundle->nativeSurface, 0);
    }
}

JNIEXPORT void JNICALL
Java_org_lwjgl_opengl_PojavRendererInit_nativeInitGl4esInternals(JNIEnv *env, jclass clazz,
                                                            jobject function_provider) {
    LOGI("GL4ES internals initializing...");
    jclass funcProviderClass = (*env)->GetObjectClass(env, function_provider);
    jmethodID method_getFunctionAddress = (*env)->GetMethodID(env, funcProviderClass, "getFunctionAddress", "(Ljava/lang/CharSequence;)J");
#define GETSYM(N) ((*env)->CallLongMethod(env, function_provider, method_getFunctionAddress, (*env)->NewStringUTF(env, N)));

    void (*set_getmainfbsize)(void (*new_getMainFBSize)(int* width, int* height)) = (void*)GETSYM("set_getmainfbsize");
    if(set_getmainfbsize != NULL) {
        LOGI("GL4ES internals initialized dimension callback");
        set_getmainfbsize(gl4esi_get_display_dimensions);
    }

#undef GETSYM
}

#ifndef GL_UNIFORM_BUFFER_OFFSET_ALIGNMENT
#define GL_UNIFORM_BUFFER_OFFSET_ALIGNMENT 0x8A34u
#endif
#ifndef GL_MIN_MAP_BUFFER_ALIGNMENT
#define GL_MIN_MAP_BUFFER_ALIGNMENT 0x90BCu
#endif
#ifndef GL_MAX_SHADER_STORAGE_BLOCK_SIZE
#define GL_MAX_SHADER_STORAGE_BLOCK_SIZE 0x90DEu
#endif
#ifndef GL_SHADER_STORAGE_BUFFER_OFFSET_ALIGNMENT
#define GL_SHADER_STORAGE_BUFFER_OFFSET_ALIGNMENT 0x90DFu
#endif
#ifndef GL_TEXTURE_BUFFER_OFFSET_ALIGNMENT
#define GL_TEXTURE_BUFFER_OFFSET_ALIGNMENT 0x919Fu
#endif

#define POJAV_SPOOFED_ALIGNMENT 256
#define POJAV_SPOOFED_MAX_SSBO_SIZE (16 * 1024 * 1024)

static int64_t spoofed_gl_capability_value(uint32_t pname) {
    if (pname == GL_MAX_SHADER_STORAGE_BLOCK_SIZE) {
        return POJAV_SPOOFED_MAX_SSBO_SIZE;
    }
    return POJAV_SPOOFED_ALIGNMENT;
}

typedef void (*gl_get_integerv_func_t)(uint32_t, int32_t*);
typedef void (*gl_get_integeri_v_func_t)(uint32_t, uint32_t, int32_t*);
typedef void (*gl_get_integer64v_func_t)(uint32_t, int64_t*);
typedef uint32_t (*gl_get_error_func_t)(void);
typedef void* (*sdl_gl_create_context_func_t)(void*);
typedef void* (*gl_proc_addr_func_t)(const char*);

static void* s_real_glGetIntegerv = NULL;
static void* s_real_glGetIntegeri_v = NULL;
static void* s_real_glGetInteger64v = NULL;
static void* s_real_glGetError = NULL;
static void* s_real_SDL_GL_CreateContext = NULL;
static void* s_real_SDL_GL_GetProcAddress = NULL;
static void* s_real_eglGetProcAddress = NULL;
static void* s_real_glXGetProcAddress = NULL;
static uint32_t s_gl_get_error_calls = 0;

static pthread_mutex_t s_gl_log_lock = PTHREAD_MUTEX_INITIALIZER;
static uint32_t s_logged_pnames[64];
static size_t s_logged_pname_count = 0;

static bool is_system_gles_symbol(void* sym) {
    if (sym == NULL) return false;
    Dl_info info;
    if (dladdr(sym, &info) == 0 || info.dli_fname == NULL) return false;
    return strstr(info.dli_fname, "libGLES") != NULL;
}

static bool record_logged_pname(uint32_t pname) {
    pthread_mutex_lock(&s_gl_log_lock);
    for (size_t i = 0; i < s_logged_pname_count; i++) {
        if (s_logged_pnames[i] == pname) {
            pthread_mutex_unlock(&s_gl_log_lock);
            return false;
        }
    }
    if (s_logged_pname_count >= 64) {
        pthread_mutex_unlock(&s_gl_log_lock);
        return false;
    }
    s_logged_pnames[s_logged_pname_count++] = pname;
    pthread_mutex_unlock(&s_gl_log_lock);
    return true;
}

uint32_t pojav_next_gl_get_error_call(void) {
    return __atomic_fetch_add(&s_gl_get_error_calls, 1u, __ATOMIC_RELAXED);
}

void pojav_reset_gl_get_error_calls(void) {
    __atomic_store_n(&s_gl_get_error_calls, 0u, __ATOMIC_RELEASE);
}

static gl_get_error_func_t resolve_real_glGetError(void) {
    void* p = __atomic_load_n(&s_real_glGetError, __ATOMIC_ACQUIRE);
    if (p != NULL) return (gl_get_error_func_t)p;

    gl_proc_addr_func_t sdl_proc = (gl_proc_addr_func_t)__atomic_load_n(&s_real_SDL_GL_GetProcAddress, __ATOMIC_ACQUIRE);
    if (sdl_proc != NULL) {
        void* sym = sdl_proc("glGetError");
        if (sym != NULL && sym != (void*)&pojav_hooked_glGetError && !is_system_gles_symbol(sym)) {
            __atomic_store_n(&s_real_glGetError, sym, __ATOMIC_RELEASE);
            return (gl_get_error_func_t)sym;
        }
    }

    gl_proc_addr_func_t egl_proc = (gl_proc_addr_func_t)__atomic_load_n(&s_real_eglGetProcAddress, __ATOMIC_ACQUIRE);
    if (egl_proc != NULL) {
        void* sym = egl_proc("glGetError");
        if (sym != NULL && sym != (void*)&pojav_hooked_glGetError && !is_system_gles_symbol(sym)) {
            __atomic_store_n(&s_real_glGetError, sym, __ATOMIC_RELEASE);
            return (gl_get_error_func_t)sym;
        }
    }

    const char* sdl_gl_lib = getenv("SDL_OPENGL_LIBRARY");
    const char* candidates[3] = { sdl_gl_lib, "libmobileglues.so", "libGLESv2.so" };
    for (int i = 0; i < 3; i++) {
        const char* lib_name = candidates[i];
        if (lib_name == NULL || lib_name[0] == '\0') continue;
        void* h = dlopen(lib_name, RTLD_LAZY | RTLD_NOLOAD);
        if (h != NULL) {
            void* sym = dlsym(h, "glGetError");
            void* stored = __atomic_load_n(&s_real_glGetError, __ATOMIC_ACQUIRE);
            if (stored != NULL) return (gl_get_error_func_t)stored;
            if (sym != NULL && sym != (void*)&pojav_hooked_glGetError) {
                __atomic_store_n(&s_real_glGetError, sym, __ATOMIC_RELEASE);
                return (gl_get_error_func_t)sym;
            }
        }
    }
    return NULL;
}

void pojav_drain_gl_errors(const char* reason) {
    static __thread bool s_draining = false;
    if (s_draining) return;
    s_draining = true;
    gl_get_error_func_t fn = resolve_real_glGetError();
    if (fn != NULL) {
        for (int i = 0; i < 32; i++) {
            uint32_t err = fn();
            if (err == 0u) break;
            LOGD("glGetError drain (%s) [%d] -> 0x%x", reason != NULL ? reason : "manual", i, (unsigned)err);
            printf("GLBridge: Drained stale glGetError 0x%x (%s)\n",
                    (unsigned)err, reason != NULL ? reason : "manual");
        }
    }
    s_draining = false;
}

bool pojav_is_spoofed_gl_capability(uint32_t pname) {
    switch (pname) {
        case GL_UNIFORM_BUFFER_OFFSET_ALIGNMENT:
        case GL_SHADER_STORAGE_BUFFER_OFFSET_ALIGNMENT:
        case GL_MAX_SHADER_STORAGE_BLOCK_SIZE:
        case GL_MIN_MAP_BUFFER_ALIGNMENT:
        case GL_TEXTURE_BUFFER_OFFSET_ALIGNMENT:
            return true;
        default:
            return false;
    }
}

void pojav_spoof_gl_capability_int(uint32_t pname, int32_t* data) {
    if (data == NULL) return;
    if (pojav_is_spoofed_gl_capability(pname)) {
        if (*data <= 0) {
            int32_t orig = *data;
            int32_t spoof = (int32_t)spoofed_gl_capability_value(pname);
            *data = spoof;
            LOGD("Spoofed GL capability %d from %d to %d", (int)pname, (int)orig, (int)spoof);
            if (record_logged_pname(pname)) {
                printf("GLBridge: Spoofed GL capability 0x%x (%d) from %d to %d\n",
                        (unsigned)pname, (int)pname, (int)orig, (int)spoof);
            }
            pojav_drain_gl_errors("spoof_capability");
        }
        return;
    }
    if (*data <= 0 && pname >= 0x8000u && record_logged_pname(pname)) {
        LOGD("GL capability query pname=0x%x (%d) returned %d", (unsigned)pname, (int)pname, (int)*data);
    }
}

void pojav_spoof_gl_capability_int64(uint32_t pname, int64_t* data) {
    if (data == NULL) return;
    if (pojav_is_spoofed_gl_capability(pname)) {
        if (*data <= 0) {
            int64_t orig = *data;
            int64_t spoof = spoofed_gl_capability_value(pname);
            *data = spoof;
            LOGD("Spoofed GL capability %d from %lld to %lld", (int)pname, (long long)orig, (long long)spoof);
            if (record_logged_pname(pname)) {
                printf("GLBridge: Spoofed GL capability 0x%x (%d) from %lld to %lld\n",
                        (unsigned)pname, (int)pname, (long long)orig, (long long)spoof);
            }
            pojav_drain_gl_errors("spoof_capability64");
        }
        return;
    }
    if (*data <= 0 && pname >= 0x8000u && record_logged_pname(pname)) {
        LOGD("GL64 capability query pname=0x%x (%d) returned %lld",
                (unsigned)pname, (int)pname, (long long)*data);
    }
}

void pojav_hooked_glGetIntegerv(uint32_t pname, int32_t* data) {
    if (data != NULL && pojav_is_spoofed_gl_capability(pname)) {
        *data = 0;
    }
    gl_get_integerv_func_t fn = (gl_get_integerv_func_t)__atomic_load_n(&s_real_glGetIntegerv, __ATOMIC_ACQUIRE);
    if (fn != NULL) {
        fn(pname, data);
    }
    pojav_spoof_gl_capability_int(pname, data);
}

void pojav_hooked_glGetIntegeri_v(uint32_t target, uint32_t index, int32_t* data) {
    if (data != NULL && pojav_is_spoofed_gl_capability(target)) {
        *data = 0;
    }
    gl_get_integeri_v_func_t fn = (gl_get_integeri_v_func_t)__atomic_load_n(&s_real_glGetIntegeri_v, __ATOMIC_ACQUIRE);
    if (fn != NULL) {
        fn(target, index, data);
    }
    pojav_spoof_gl_capability_int(target, data);
}

void pojav_hooked_glGetInteger64v(uint32_t pname, int64_t* data) {
    if (data != NULL && pojav_is_spoofed_gl_capability(pname)) {
        *data = 0;
    }
    gl_get_integer64v_func_t fn = (gl_get_integer64v_func_t)__atomic_load_n(&s_real_glGetInteger64v, __ATOMIC_ACQUIRE);
    if (fn != NULL) {
        fn(pname, data);
    }
    pojav_spoof_gl_capability_int64(pname, data);
}

uint32_t pojav_hooked_glGetError(void) {
    static __thread bool s_in_gl_get_error = false;
    gl_get_error_func_t fn = resolve_real_glGetError();
    if (s_in_gl_get_error) {
        return fn != NULL ? fn() : 0u;
    }
    s_in_gl_get_error = true;
    uint32_t call_idx = pojav_next_gl_get_error_call();
    uint32_t ret = 0u;
    if (fn != NULL) {
        if (call_idx < 1u) {
            for (int i = 0; i < 32; i++) {
                uint32_t err = fn();
                if (err == 0u) break;
                LOGD("glGetError (startup drain #%d) -> 0x%x", i, (unsigned)err);
                printf("GLBridge: Drained stale glGetError 0x%x on startup call #%u\n",
                        (unsigned)err, (unsigned)call_idx);
            }
            ret = 0u;
        } else {
            ret = fn();
        }
    }
    LOGD("glGetError -> 0x%x", (unsigned)ret);
    s_in_gl_get_error = false;
    return ret;
}

void* pojav_hooked_SDL_GL_CreateContext(void* window) {
    sdl_gl_create_context_func_t fn = (sdl_gl_create_context_func_t)__atomic_load_n(&s_real_SDL_GL_CreateContext, __ATOMIC_ACQUIRE);
    if (fn == NULL) return NULL;
    void* ctx = fn(window);
    if (ctx != NULL) {
        pojav_reset_gl_get_error_calls();
        pojav_drain_gl_errors("SDL_GL_CreateContext");
    }
    return ctx;
}

static void* pojav_hooked_SDL_GL_GetProcAddress(const char* proc) {
    gl_proc_addr_func_t fn = (gl_proc_addr_func_t)__atomic_load_n(&s_real_SDL_GL_GetProcAddress, __ATOMIC_ACQUIRE);
    if (fn == NULL) return NULL;
    return pojav_wrap_gl_proc(proc, fn(proc));
}

static void* pojav_hooked_eglGetProcAddress(const char* proc) {
    gl_proc_addr_func_t fn = (gl_proc_addr_func_t)__atomic_load_n(&s_real_eglGetProcAddress, __ATOMIC_ACQUIRE);
    if (fn == NULL) return NULL;
    return pojav_wrap_gl_proc(proc, fn(proc));
}

static void* pojav_hooked_glXGetProcAddress(const char* proc) {
    gl_proc_addr_func_t fn = (gl_proc_addr_func_t)__atomic_load_n(&s_real_glXGetProcAddress, __ATOMIC_ACQUIRE);
    if (fn == NULL) return NULL;
    return pojav_wrap_gl_proc(proc, fn(proc));
}

static void* store_and_wrap(void** slot, void* real_proc, void* wrapper) {
    if (real_proc == wrapper) return wrapper;
    __atomic_store_n(slot, real_proc, __ATOMIC_RELEASE);
    return wrapper;
}

void* pojav_wrap_gl_proc(const char* name, void* real_proc) {
    if (name == NULL || real_proc == NULL) return real_proc;
    if (name[0] == 'g' && name[1] == 'l') {
        if (strcmp(name, "glGetError") == 0) {
            if (is_system_gles_symbol(real_proc)) return real_proc;
            return store_and_wrap(&s_real_glGetError, real_proc, (void*)&pojav_hooked_glGetError);
        }
        if (strcmp(name, "glGetIntegerv") == 0) {
            if (is_system_gles_symbol(real_proc)) return real_proc;
            return store_and_wrap(&s_real_glGetIntegerv, real_proc, (void*)&pojav_hooked_glGetIntegerv);
        }
        if (strcmp(name, "glGetIntegeri_v") == 0
                || strcmp(name, "glGetIntegeri_vARB") == 0
                || strcmp(name, "glGetIntegerIndexedvEXT") == 0) {
            if (is_system_gles_symbol(real_proc)) return real_proc;
            return store_and_wrap(&s_real_glGetIntegeri_v, real_proc, (void*)&pojav_hooked_glGetIntegeri_v);
        }
        if (strcmp(name, "glGetInteger64v") == 0) {
            if (is_system_gles_symbol(real_proc)) return real_proc;
            return store_and_wrap(&s_real_glGetInteger64v, real_proc, (void*)&pojav_hooked_glGetInteger64v);
        }
        if (strcmp(name, "glXGetProcAddress") == 0 || strcmp(name, "glXGetProcAddressARB") == 0) {
            return store_and_wrap(&s_real_glXGetProcAddress, real_proc, (void*)&pojav_hooked_glXGetProcAddress);
        }
        return real_proc;
    }
    if (strcmp(name, "SDL_GL_GetProcAddress") == 0) {
        return store_and_wrap(&s_real_SDL_GL_GetProcAddress, real_proc, (void*)&pojav_hooked_SDL_GL_GetProcAddress);
    }
    if (strcmp(name, "SDL_GL_CreateContext") == 0) {
        return store_and_wrap(&s_real_SDL_GL_CreateContext, real_proc, (void*)&pojav_hooked_SDL_GL_CreateContext);
    }
    if (strcmp(name, "eglGetProcAddress") == 0) {
        return store_and_wrap(&s_real_eglGetProcAddress, real_proc, (void*)&pojav_hooked_eglGetProcAddress);
    }
    return real_proc;
}
