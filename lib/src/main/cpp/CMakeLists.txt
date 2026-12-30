cmake_minimum_required(VERSION 3.18.1)

project("cb_term")

# libvterm static library
add_library(vterm STATIC
    ${CMAKE_CURRENT_SOURCE_DIR}/libvterm/src/encoding.c
    ${CMAKE_CURRENT_SOURCE_DIR}/libvterm/src/keyboard.c
    ${CMAKE_CURRENT_SOURCE_DIR}/libvterm/src/mouse.c
    ${CMAKE_CURRENT_SOURCE_DIR}/libvterm/src/parser.c
    ${CMAKE_CURRENT_SOURCE_DIR}/libvterm/src/pen.c
    ${CMAKE_CURRENT_SOURCE_DIR}/libvterm/src/screen.c
    ${CMAKE_CURRENT_SOURCE_DIR}/libvterm/src/state.c
    ${CMAKE_CURRENT_SOURCE_DIR}/libvterm/src/unicode.c
    ${CMAKE_CURRENT_SOURCE_DIR}/libvterm/src/vterm.c
)

target_include_directories(vterm PUBLIC
    ${CMAKE_CURRENT_SOURCE_DIR}/libvterm/include
)

target_compile_definitions(vterm PRIVATE
    VTERM_STATIC
)

set_target_properties(vterm PROPERTIES POSITION_INDEPENDENT_CODE ON)

set(CB_HARDENING_FLAGS
    -fstack-protector-strong
    -ftrivial-auto-var-init=zero
    -fvisibility=hidden
    -ffunction-sections
    -fdata-sections
)

if(CMAKE_C_COMPILER_ID MATCHES "Clang")
    list(APPEND CB_HARDENING_FLAGS
        -fsanitize=bounds,signed-integer-overflow
        -fsanitize-trap=bounds,signed-integer-overflow
    )
endif()

if(ANDROID AND ANDROID_ABI STREQUAL "arm64-v8a")
    list(APPEND CB_HARDENING_FLAGS
        -mbranch-protection=standard
    )
endif()

target_compile_options(vterm PRIVATE ${CB_HARDENING_FLAGS})

# JNI wrapper library
add_library(jni_cb_term SHARED
    ${CMAKE_CURRENT_SOURCE_DIR}/Terminal.cpp
)

target_include_directories(jni_cb_term PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}/libvterm/include
)

target_compile_features(jni_cb_term PRIVATE cxx_std_17)
target_compile_options(jni_cb_term PRIVATE ${CB_HARDENING_FLAGS})

if(ANDROID)
    target_compile_definitions(jni_cb_term PRIVATE
        _LIBCPP_HARDENING_MODE=_LIBCPP_HARDENING_MODE_FAST
    )

    target_link_options(jni_cb_term PRIVATE
        "-Wl,-z,max-page-size=16384"
        "-Wl,-z,relro,-z,now"
        "-Wl,--gc-sections"
    )

    target_link_libraries(jni_cb_term
        vterm
        android
        log
    )
else()
    find_package(JNI REQUIRED)
    target_include_directories(jni_cb_term PRIVATE ${JNI_INCLUDE_DIRS})
    if(APPLE)
        target_link_options(jni_cb_term PRIVATE "-Wl,-dead_strip")
    elseif(UNIX)
        target_link_options(jni_cb_term PRIVATE "-Wl,--gc-sections")
    endif()
    target_link_libraries(jni_cb_term
        vterm
    )
endif()
