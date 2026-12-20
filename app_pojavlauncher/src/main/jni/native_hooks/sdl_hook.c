
#include "environ/environ.h"
#include "utils.h"
#include "native_hooks.h"
#include "ctxbridges/gl_bridge.h"
#include "log.h"

#include <bytehook.h>
#include <dlfcn.h>
#include <jni.h>
#include <pthread.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

extern void* maybe_load_vulkan(void);

typedef bool (*SDL_InitSubSystem_Func)(uint32_t);
typedef void* (*dlopen_func_t)(const char*, int);
typedef void* (*dlsym_func_t)(void*, const char*);
typedef void* (*gl_proc_addr_func_t)(const char*);
typedef void (*gl_get_integerv_plt_func_t)(uint32_t, int32_t*);
typedef void (*gl_get_integeri_v_plt_func_t)(uint32_t, uint32_t, int32_t*);
typedef void (*gl_get_integer64v_plt_func_t)(uint32_t, int64_t*);
typedef uint32_t (*gl_get_error_plt_func_t)(void);
typedef void* (*sdl_gl_create_context_plt_func_t)(void*);
typedef void* (*SDL_CreateWindow_Func)(const char*, int, int, uint64_t);
typedef void* (*SDL_CreateWindowWithProperties_Func)(uint32_t);
typedef void (*SDL_DestroyWindow_Func)(void*);

static pthread_mutex_t s_sdl_win_lock = PTHREAD_MUTEX_INITIALIZER;
static void* s_active_sdl_window = NULL;
static void* s_pre_destroyed_sdl_window = NULL;
static __thread bool s_in_create_window = false;
static __thread bool s_in_vulkan_dlopen = false;

static bool is_vulkan_loader_name(const char* filename) {
    if (filename == NULL) return false;
    if (strcmp(filename, "libvulkan.so") == 0 || strcmp(filename, "libvulkan.so.1") == 0) {
        return true;
    }
    size_t len = strlen(filename);
    if (len >= 13 && strcmp(filename + len - 13, "/libvulkan.so") == 0) {
        return true;
    }
    if (len >= 15 && strcmp(filename + len - 15, "/libvulkan.so.1") == 0) {
        return true;
    }
    return false;
}

static void* custom_dlopen(const char* filename, int flags) {
    if (!s_in_vulkan_dlopen && is_vulkan_loader_name(filename)) {
        if (getenv("AMETHYST_DISABLE_VULKAN") != NULL) {
            LOGI("SDL/Vulkan dlopen hook: blocking Vulkan probe (%s) for 26.3 OpenGL mode", filename);
            BYTEHOOK_POP_STACK();
            return NULL;
        }
        s_in_vulkan_dlopen = true;
        void* vk_handle = maybe_load_vulkan();
        s_in_vulkan_dlopen = false;
        if (vk_handle != NULL) {
            LOGI("SDL/Vulkan dlopen hook: returning unified Vulkan handle %p for %s", vk_handle, filename);
            BYTEHOOK_POP_STACK();
            return vk_handle;
        }
    }
    void* res = BYTEHOOK_CALL_PREV(custom_dlopen, dlopen_func_t, filename, flags);
    BYTEHOOK_POP_STACK();
    return res;
}

static void destroy_stale_sdl_window_locked(void) {
    void* stale = s_active_sdl_window;
    if (stale == NULL) return;
    s_active_sdl_window = NULL;
    s_pre_destroyed_sdl_window = stale;

    void* sdl_handle = dlopen("libSDL3.so", RTLD_LAZY | RTLD_NOLOAD);
    if (sdl_handle != NULL) {
        SDL_DestroyWindow_Func destroy_fn = (SDL_DestroyWindow_Func) dlsym(sdl_handle, "SDL_DestroyWindow");
        if (destroy_fn != NULL) {
            LOGW("SDL3 single-window guard: destroying stale window %p before retry", stale);
            pthread_mutex_unlock(&s_sdl_win_lock);
            destroy_fn(stale);
            pthread_mutex_lock(&s_sdl_win_lock);
            return;
        }
    }
    LOGW("SDL3 single-window guard: could not resolve SDL_DestroyWindow to free %p", stale);
}

static void* custom_SDL_CreateWindow(const char* title, int w, int h, uint64_t flags) {
    if (s_in_create_window) {
        void* win = BYTEHOOK_CALL_PREV(custom_SDL_CreateWindow, SDL_CreateWindow_Func, title, w, h, flags);
        BYTEHOOK_POP_STACK();
        return win;
    }

    s_in_create_window = true;
    void* win = BYTEHOOK_CALL_PREV(custom_SDL_CreateWindow, SDL_CreateWindow_Func, title, w, h, flags);
    if (win == NULL) {
        pthread_mutex_lock(&s_sdl_win_lock);
        if (s_active_sdl_window != NULL) {
            destroy_stale_sdl_window_locked();
            pthread_mutex_unlock(&s_sdl_win_lock);
            win = BYTEHOOK_CALL_PREV(custom_SDL_CreateWindow, SDL_CreateWindow_Func, title, w, h, flags);
        } else {
            pthread_mutex_unlock(&s_sdl_win_lock);
        }
    }
    if (win != NULL) {
        pthread_mutex_lock(&s_sdl_win_lock);
        s_active_sdl_window = win;
        if (s_pre_destroyed_sdl_window == win) s_pre_destroyed_sdl_window = NULL;
        pthread_mutex_unlock(&s_sdl_win_lock);
    }
    s_in_create_window = false;
    BYTEHOOK_POP_STACK();
    return win;
}

static void* custom_SDL_CreateWindowWithProperties(uint32_t props) {
    if (s_in_create_window) {
        void* win = BYTEHOOK_CALL_PREV(custom_SDL_CreateWindowWithProperties, SDL_CreateWindowWithProperties_Func, props);
        BYTEHOOK_POP_STACK();
        return win;
    }

    s_in_create_window = true;
    void* win = BYTEHOOK_CALL_PREV(custom_SDL_CreateWindowWithProperties, SDL_CreateWindowWithProperties_Func, props);
    if (win == NULL) {
        pthread_mutex_lock(&s_sdl_win_lock);
        if (s_active_sdl_window != NULL) {
            destroy_stale_sdl_window_locked();
            pthread_mutex_unlock(&s_sdl_win_lock);
            win = BYTEHOOK_CALL_PREV(custom_SDL_CreateWindowWithProperties, SDL_CreateWindowWithProperties_Func, props);
        } else {
            pthread_mutex_unlock(&s_sdl_win_lock);
        }
    }
    if (win != NULL) {
        pthread_mutex_lock(&s_sdl_win_lock);
        s_active_sdl_window = win;
        if (s_pre_destroyed_sdl_window == win) s_pre_destroyed_sdl_window = NULL;
        pthread_mutex_unlock(&s_sdl_win_lock);
    }
    s_in_create_window = false;
    BYTEHOOK_POP_STACK();
    return win;
}

static void custom_SDL_DestroyWindow(void* window) {
    if (window != NULL) {
        pthread_mutex_lock(&s_sdl_win_lock);
        if (window == s_pre_destroyed_sdl_window) {
            s_pre_destroyed_sdl_window = NULL;
            pthread_mutex_unlock(&s_sdl_win_lock);
            BYTEHOOK_POP_STACK();
            return;
        }
        if (window == s_active_sdl_window) {
            s_active_sdl_window = NULL;
        }
        pthread_mutex_unlock(&s_sdl_win_lock);
    }
    BYTEHOOK_CALL_PREV(custom_SDL_DestroyWindow, SDL_DestroyWindow_Func, window);
    BYTEHOOK_POP_STACK();
}

static bool custom_SDL_InitSubSystem_Func(uint32_t flags) {
    // Call notifyLauncher on SDL_InitSubSystem, this sets up all the JNI stuff needed by SDL.
    if (pojav_environ == NULL
            || pojav_environ->dalvikJavaVMPtr == NULL
            || pojav_environ->bridgeClazz == NULL
            || pojav_environ->method_notifyLauncher == NULL) {
        LOGE("SDL_InitSubSystem notify skipped: pojav_environ JNI references not initialized");
        bool r = BYTEHOOK_CALL_PREV(custom_SDL_InitSubSystem_Func, SDL_InitSubSystem_Func, flags);
        BYTEHOOK_POP_STACK();
        return r;
    }

    JNIEnv *dvm_env = get_attached_env(pojav_environ->dalvikJavaVMPtr);
    if (dvm_env == NULL) {
        LOGE("SDL_InitSubSystem notify to launcher-side integration failed: null JNIEnv");
        bool r = BYTEHOOK_CALL_PREV(custom_SDL_InitSubSystem_Func, SDL_InitSubSystem_Func, flags);
        BYTEHOOK_POP_STACK();
        return r;
    }

    // Just in case of bozo
    jint safeFlags;
    if (flags > INT32_MAX) {
        safeFlags = -1;
    } else safeFlags = (jint)flags;

    jint type = 0; // SDL
    jint action[] = {0, safeFlags}; // INIT, FLAG
    jintArray actionArray = (*dvm_env)->NewIntArray(dvm_env, 2);
    if (actionArray != NULL) {
        (*dvm_env)->SetIntArrayRegion(dvm_env, actionArray, 0, 2, action);
        (*dvm_env)->CallStaticBooleanMethod(dvm_env, pojav_environ->bridgeClazz,
                pojav_environ->method_notifyLauncher, type, actionArray);
        if ((*dvm_env)->ExceptionCheck(dvm_env)) {
            LOGE("SDL_InitSubSystem notifyLauncher threw a Java exception");
            (*dvm_env)->ExceptionClear(dvm_env);
        }
        (*dvm_env)->DeleteLocalRef(dvm_env, actionArray);
    } else {
        LOGE("SDL_InitSubSystem notify failed: NewIntArray returned NULL");
        if ((*dvm_env)->ExceptionCheck(dvm_env)) {
            (*dvm_env)->ExceptionClear(dvm_env);
        }
    }

    // Call original func after doing all the needed setup
    bool r = BYTEHOOK_CALL_PREV(custom_SDL_InitSubSystem_Func, SDL_InitSubSystem_Func, flags);
    BYTEHOOK_POP_STACK();
    return r;
}

static void* custom_dlsym(void* handle, const char* symbol) {
    void* res = BYTEHOOK_CALL_PREV(custom_dlsym, dlsym_func_t, handle, symbol);
    if (symbol != NULL && res != NULL) {
        res = pojav_wrap_gl_proc(symbol, res);
    }
    BYTEHOOK_POP_STACK();
    return res;
}

#define DEFINE_GET_PROC_HOOK(fn_name)                                                   \
static void* fn_name(const char* proc) {                                                \
    void* res = BYTEHOOK_CALL_PREV(fn_name, gl_proc_addr_func_t, proc);                 \
    if (proc != NULL && res != NULL) {                                                  \
        res = pojav_wrap_gl_proc(proc, res);                                            \
    }                                                                                   \
    BYTEHOOK_POP_STACK();                                                               \
    return res;                                                                         \
}

DEFINE_GET_PROC_HOOK(custom_SDL_GL_GetProcAddress)
DEFINE_GET_PROC_HOOK(custom_eglGetProcAddress)
DEFINE_GET_PROC_HOOK(custom_glXGetProcAddress)
DEFINE_GET_PROC_HOOK(custom_glXGetProcAddressARB)

static void custom_plt_glGetIntegerv(uint32_t pname, int32_t* data) {
    if (data != NULL && pojav_is_spoofed_gl_capability(pname)) {
        *data = 0;
    }
    BYTEHOOK_CALL_PREV(custom_plt_glGetIntegerv, gl_get_integerv_plt_func_t, pname, data);
    pojav_spoof_gl_capability_int(pname, data);
    BYTEHOOK_POP_STACK();
}

static void custom_plt_glGetIntegeri_v(uint32_t target, uint32_t index, int32_t* data) {
    if (data != NULL && pojav_is_spoofed_gl_capability(target)) {
        *data = 0;
    }
    BYTEHOOK_CALL_PREV(custom_plt_glGetIntegeri_v, gl_get_integeri_v_plt_func_t, target, index, data);
    pojav_spoof_gl_capability_int(target, data);
    BYTEHOOK_POP_STACK();
}

static void custom_plt_glGetInteger64v(uint32_t pname, int64_t* data) {
    if (data != NULL && pojav_is_spoofed_gl_capability(pname)) {
        *data = 0;
    }
    BYTEHOOK_CALL_PREV(custom_plt_glGetInteger64v, gl_get_integer64v_plt_func_t, pname, data);
    pojav_spoof_gl_capability_int64(pname, data);
    BYTEHOOK_POP_STACK();
}

static uint32_t custom_plt_glGetError(void) {
    uint32_t call_idx = pojav_next_gl_get_error_call();
    uint32_t ret = 0u;
    if (call_idx < 1u) {
        for (int i = 0; i < 32; i++) {
            uint32_t err = BYTEHOOK_CALL_PREV(custom_plt_glGetError, gl_get_error_plt_func_t);
            if (err == 0u) break;
            LOGD("glGetError (plt startup drain #%d) -> 0x%x", i, (unsigned)err);
        }
        ret = 0u;
    } else {
        ret = BYTEHOOK_CALL_PREV(custom_plt_glGetError, gl_get_error_plt_func_t);
    }
    LOGD("glGetError -> 0x%x", (unsigned)ret);
    BYTEHOOK_POP_STACK();
    return ret;
}

static void* custom_plt_SDL_GL_CreateContext(void* window) {
    void* ctx = BYTEHOOK_CALL_PREV(custom_plt_SDL_GL_CreateContext, sdl_gl_create_context_plt_func_t, window);
    if (ctx != NULL) {
        pojav_reset_gl_get_error_calls();
        pojav_drain_gl_errors("SDL_GL_CreateContext_plt");
    }
    BYTEHOOK_POP_STACK();
    return ctx;
}

void create_sdl_hooks(bytehook_hook_all_t bytehook_hook_all_p) {
    bytehook_stub_t stub_SDL_InitSubSystem = bytehook_hook_all_p(NULL, "SDL_InitSubSystem", &custom_SDL_InitSubSystem_Func, NULL, NULL);
    bytehook_stub_t stub_dlopen = bytehook_hook_all_p(NULL, "dlopen", &custom_dlopen, NULL, NULL);
    bytehook_stub_t stub_dlsym = bytehook_hook_all_p(NULL, "dlsym", &custom_dlsym, NULL, NULL);
    bytehook_stub_t stub_sdl_proc = bytehook_hook_all_p(NULL, "SDL_GL_GetProcAddress", &custom_SDL_GL_GetProcAddress, NULL, NULL);
    bytehook_stub_t stub_sdl_ctx = bytehook_hook_all_p(NULL, "SDL_GL_CreateContext", &custom_plt_SDL_GL_CreateContext, NULL, NULL);
    bytehook_stub_t stub_egl_proc = bytehook_hook_all_p(NULL, "eglGetProcAddress", &custom_eglGetProcAddress, NULL, NULL);
    bytehook_stub_t stub_glx_proc = bytehook_hook_all_p(NULL, "glXGetProcAddress", &custom_glXGetProcAddress, NULL, NULL);
    bytehook_stub_t stub_glx_arb_proc = bytehook_hook_all_p(NULL, "glXGetProcAddressARB", &custom_glXGetProcAddressARB, NULL, NULL);
    bytehook_stub_t stub_gl_get_int = bytehook_hook_all_p(NULL, "glGetIntegerv", &custom_plt_glGetIntegerv, NULL, NULL);
    bytehook_stub_t stub_gl_get_inti = bytehook_hook_all_p(NULL, "glGetIntegeri_v", &custom_plt_glGetIntegeri_v, NULL, NULL);
    bytehook_stub_t stub_gl_get_int64 = bytehook_hook_all_p(NULL, "glGetInteger64v", &custom_plt_glGetInteger64v, NULL, NULL);
    bytehook_stub_t stub_gl_get_err = bytehook_hook_all_p(NULL, "glGetError", &custom_plt_glGetError, NULL, NULL);
    bytehook_stub_t stub_create_win = bytehook_hook_all_p(NULL, "SDL_CreateWindow", &custom_SDL_CreateWindow, NULL, NULL);
    bytehook_stub_t stub_create_win_props = bytehook_hook_all_p(NULL, "SDL_CreateWindowWithProperties", &custom_SDL_CreateWindowWithProperties, NULL, NULL);
    bytehook_stub_t stub_destroy_win = bytehook_hook_all_p(NULL, "SDL_DestroyWindow", &custom_SDL_DestroyWindow, NULL, NULL);
    LOGI("Successfully initialized SDL hooks, init=%p dlopen=%p dlsym=%p sdlProc=%p sdlCtx=%p eglProc=%p glx=%p/%p glGetInt=%p/%p/%p glErr=%p win=%p winProps=%p destroy=%p",
            stub_SDL_InitSubSystem, stub_dlopen, stub_dlsym, stub_sdl_proc, stub_sdl_ctx, stub_egl_proc,
            stub_glx_proc, stub_glx_arb_proc, stub_gl_get_int, stub_gl_get_inti, stub_gl_get_int64,
            stub_gl_get_err, stub_create_win, stub_create_win_props, stub_destroy_win);
}