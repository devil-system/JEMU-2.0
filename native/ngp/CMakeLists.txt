cmake_minimum_required(VERSION 3.16)
project(jemu_ngp LANGUAGES CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_MSVC_RUNTIME_LIBRARY "MultiThreaded$<$<CONFIG:Debug>:Debug>")
find_package(JNI REQUIRED)
add_library(jemu_ngp SHARED bridge.cpp vendor/src/core.cpp vendor/src/memory.cpp
 vendor/src/execute.cpp vendor/src/mem_family.cpp vendor/src/reg_family.cpp
 vendor/src/z80.cpp vendor/src/apu.cpp vendor/src/render.cpp)
target_include_directories(jemu_ngp PRIVATE ${JNI_INCLUDE_DIRS} vendor/include vendor/src)
if(MSVC)
 target_compile_options(jemu_ngp PRIVATE /O2 /utf-8 /EHsc)
endif()
