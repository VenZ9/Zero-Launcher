//
// Created by maks on 17.09.2022.
//
#include <EGL//egl.h>
#include <stdbool.h>
#include <stdint.h>
#ifndef POJAVLAUNCHER_GL_BRIDGE_H
#define POJAVLAUNCHER_GL_BRIDGE_H

typedef struct {
    char       state;
    struct ANativeWindow *nativeSurface;
    struct ANativeWindow *newNativeSurface;
    EGLConfig  config;
    EGLint     format;
    EGLContext context;
    EGLSurface surface;
} gl_render_window_t;

bool gl_init();
gl_render_window_t* gl_get_current();
gl_render_window_t* gl_init_context(gl_render_window_t* share);
void gl_make_current(gl_render_window_t* bundle);
void gl_swap_buffers();
void gl_setup_window();
void gl_swap_interval(int swapInterval);

bool pojav_is_spoofed_gl_capability(uint32_t pname);
void pojav_spoof_gl_capability_int(uint32_t pname, int32_t* data);
void pojav_spoof_gl_capability_int64(uint32_t pname, int64_t* data);
uint32_t pojav_next_gl_get_error_call(void);
void pojav_reset_gl_get_error_calls(void);
void pojav_drain_gl_errors(const char* reason);
void* pojav_wrap_gl_proc(const char* name, void* real_proc);
void pojav_hooked_glGetIntegerv(uint32_t pname, int32_t* data);
void pojav_hooked_glGetIntegeri_v(uint32_t target, uint32_t index, int32_t* data);
void pojav_hooked_glGetInteger64v(uint32_t pname, int64_t* data);
uint32_t pojav_hooked_glGetError(void);
void* pojav_hooked_SDL_GL_CreateContext(void* window);

#endif //POJAVLAUNCHER_GL_BRIDGE_H
