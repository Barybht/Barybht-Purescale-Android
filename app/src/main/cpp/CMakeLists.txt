cmake_minimum_required(VERSION 3.22.1)
project(purescale_dsp LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

option(PURESCALE_ENABLE_NCNN "Link ncnn inference runtime from third_party/ncnn" ON)

add_library(purescale_core STATIC
    puredsp/tile_runner.cpp
    puredsp/color_tools.cpp
    puredsp/signal_diagnostics.cpp
    puredsp/model_runtime.cpp
    puredsp/pure_dsp.cpp
    puredsp/ncnn_upscaler.cpp
)

target_include_directories(purescale_core PUBLIC ${CMAKE_CURRENT_SOURCE_DIR})
target_compile_options(purescale_core PRIVATE
    -O3
    -fno-math-errno
    -Wall
    -Wextra
    -Werror
)

if(PURESCALE_ENABLE_NCNN)
    set(ncnn_DIR "${CMAKE_CURRENT_SOURCE_DIR}/third_party/ncnn/${ANDROID_ABI}/lib/cmake/ncnn")
    set(NCNN_INCLUDE_DIR "${CMAKE_CURRENT_SOURCE_DIR}/third_party/ncnn/${ANDROID_ABI}/include")
    find_package(ncnn REQUIRED NO_CMAKE_FIND_ROOT_PATH)
    target_compile_definitions(purescale_core PUBLIC PURESCALE_ENABLE_NCNN=1)
    target_include_directories(purescale_core SYSTEM PUBLIC "${NCNN_INCLUDE_DIR}")
    target_link_libraries(purescale_core PUBLIC ncnn)
    if(ANDROID)
        target_link_libraries(purescale_core PUBLIC android log)
    endif()
endif()

if(ANDROID)
    add_library(purescale_dsp SHARED
        jni/purescale_jni.cpp
    )
    target_link_libraries(purescale_dsp
        purescale_core
        jnigraphics
        log
        android
    )
    target_compile_options(purescale_dsp PRIVATE
        -O3
        -Wall
        -Wextra
        -Werror
    )
    target_link_options(purescale_dsp PRIVATE "-Wl,-z,max-page-size=16384")
endif()
