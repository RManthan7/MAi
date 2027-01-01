cmake_minimum_required(VERSION 3.22.1)
project(mai_llama LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(LLAMA_DIR "${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp")

if(EXISTS "${LLAMA_DIR}/CMakeLists.txt")
    # Build llama.cpp as static library linked into a single self-contained libmai_llama.so
    set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
    set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
    set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
    set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
    set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
    set(GGML_CPU_KLEIDIAI OFF CACHE BOOL "" FORCE)

    add_subdirectory("${LLAMA_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/llama_build" EXCLUDE_FROM_ALL)

    add_library(mai_llama SHARED mai_llama_jni.cpp)
    target_include_directories(mai_llama PRIVATE
        "${LLAMA_DIR}/include"
        "${LLAMA_DIR}/ggml/include"
    )
    target_compile_options(mai_llama PRIVATE -O3 -fPIC)
    target_link_libraries(mai_llama PRIVATE llama log android)
else()
    message(STATUS "llama.cpp source not present at ${LLAMA_DIR}; skipping native libmai_llama.so build.")
endif()
