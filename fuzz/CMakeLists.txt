cmake_minimum_required(VERSION 3.18.1)

project(termlib_fuzz LANGUAGES C CXX)

if(NOT CMAKE_C_COMPILER_ID MATCHES "Clang" OR NOT CMAKE_CXX_COMPILER_ID MATCHES "Clang")
    message(FATAL_ERROR "Building libFuzzer targets requires Clang (e.g. -DCMAKE_C_COMPILER=/usr/bin/clang -DCMAKE_CXX_COMPILER=/usr/bin/clang++)")
endif()

set(CPP_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../lib/src/main/cpp)
set(LIBVTERM_DIR ${CPP_DIR}/libvterm)

set(FUZZ_SANITIZERS "fuzzer-no-link,address,undefined" CACHE STRING "Sanitizers for instrumented libraries")
set(FUZZ_LINK_SANITIZERS "fuzzer,address,undefined" CACHE STRING "Sanitizers for fuzzer executables")

set(FUZZ_COMMON_FLAGS
    -g
    -O1
    -fno-omit-frame-pointer
    -fsanitize=${FUZZ_SANITIZERS}
    -fno-sanitize-recover=all
)

# Instrumented libvterm static library
add_library(vterm_fuzz STATIC
    ${LIBVTERM_DIR}/src/encoding.c
    ${LIBVTERM_DIR}/src/keyboard.c
    ${LIBVTERM_DIR}/src/mouse.c
    ${LIBVTERM_DIR}/src/parser.c
    ${LIBVTERM_DIR}/src/pen.c
    ${LIBVTERM_DIR}/src/screen.c
    ${LIBVTERM_DIR}/src/state.c
    ${LIBVTERM_DIR}/src/unicode.c
    ${LIBVTERM_DIR}/src/vterm.c
)
target_include_directories(vterm_fuzz PUBLIC
    ${LIBVTERM_DIR}/include
    ${LIBVTERM_DIR}/src
)
target_compile_definitions(vterm_fuzz PRIVATE VTERM_STATIC)
target_compile_options(vterm_fuzz PRIVATE ${FUZZ_COMMON_FLAGS})

# Target 1: raw byte-stream libvterm fuzzer
add_executable(fuzz_libvterm_stream fuzz_libvterm_stream.cc)
target_compile_features(fuzz_libvterm_stream PRIVATE cxx_std_17)
target_compile_options(fuzz_libvterm_stream PRIVATE ${FUZZ_COMMON_FLAGS})
target_link_options(fuzz_libvterm_stream PRIVATE -fsanitize=${FUZZ_LINK_SANITIZERS})
target_link_libraries(fuzz_libvterm_stream PRIVATE vterm_fuzz)

# Target 2: stateful multi-operation libvterm fuzzer
add_executable(fuzz_libvterm_ops fuzz_libvterm_ops.cc)
target_compile_features(fuzz_libvterm_ops PRIVATE cxx_std_17)
target_compile_options(fuzz_libvterm_ops PRIVATE ${FUZZ_COMMON_FLAGS})
target_link_options(fuzz_libvterm_ops PRIVATE -fsanitize=${FUZZ_LINK_SANITIZERS})
target_link_libraries(fuzz_libvterm_ops PRIVATE vterm_fuzz)

# Target 3: Terminal.cpp JNI bridge fuzzer (uses JDK jni.h + lightweight MockJNIEnv)
find_package(JNI REQUIRED)
add_executable(fuzz_terminal_jni
    fuzz_terminal_jni.cc
    ${CPP_DIR}/Terminal.cpp
)
target_include_directories(fuzz_terminal_jni PRIVATE
    ${CPP_DIR}
    ${LIBVTERM_DIR}/include
    ${JNI_INCLUDE_DIRS}
)
target_compile_features(fuzz_terminal_jni PRIVATE cxx_std_17)
target_compile_options(fuzz_terminal_jni PRIVATE ${FUZZ_COMMON_FLAGS})
target_link_options(fuzz_terminal_jni PRIVATE -fsanitize=${FUZZ_LINK_SANITIZERS})
target_link_libraries(fuzz_terminal_jni PRIVATE vterm_fuzz)
