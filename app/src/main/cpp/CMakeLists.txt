cmake_minimum_required(VERSION 3.22.1)

project(droiddisasm_core C)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

# Capstone 5.0.9 (stable), decoder only. BSD-3-Clause, see capstone/LICENSE.TXT.
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(BUILD_STATIC_LIBS ON CACHE BOOL "" FORCE)
set(CAPSTONE_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(CAPSTONE_BUILD_CSTOOL OFF CACHE BOOL "" FORCE)
set(CAPSTONE_BUILD_CSTEST OFF CACHE BOOL "" FORCE)
set(CAPSTONE_INSTALL OFF CACHE BOOL "" FORCE)
set(CAPSTONE_ARCHITECTURE_DEFAULT OFF CACHE BOOL "" FORCE)
set(CAPSTONE_ARM_SUPPORT ON CACHE BOOL "" FORCE)
set(CAPSTONE_ARM64_SUPPORT ON CACHE BOOL "" FORCE)
set(CAPSTONE_X86_SUPPORT OFF CACHE BOOL "" FORCE)

add_subdirectory(${CMAKE_CURRENT_SOURCE_DIR}/capstone
        ${CMAKE_CURRENT_BINARY_DIR}/capstone)

add_library(droiddisasm_core SHARED droiddisasm_jni.c)

target_include_directories(droiddisasm_core PRIVATE
        ${CMAKE_CURRENT_SOURCE_DIR}/capstone/include)

target_link_libraries(droiddisasm_core PRIVATE capstone log)

target_compile_options(droiddisasm_core PRIVATE -O2 -fvisibility=hidden -Wall -Wextra)
