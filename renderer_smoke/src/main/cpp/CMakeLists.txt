cmake_minimum_required(VERSION 3.10.0)
project(renderer_smoke C)

add_library(renderer_probe SHARED
        ../../../../app_pojavlauncher/src/main/jni/renderer/angle_runtime_probe.c)
target_link_libraries(renderer_probe ${CMAKE_DL_LIBS})
