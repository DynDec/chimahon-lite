cmake_minimum_required(VERSION 3.22)
project(native_epub_tests LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 23)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

get_filename_component(REPOSITORY_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../.." ABSOLUTE)
set(DC_PORTABLE_RENDERER ON CACHE BOOL "" FORCE)
add_subdirectory("${REPOSITORY_DIR}/dictionary-renderer-core" dictionary-renderer-core EXCLUDE_FROM_ALL)
include("${REPOSITORY_DIR}/chimahon/src/main/cpp/native_epub.cmake")

add_executable(native_epub_tests engine_tests.cpp)
target_link_libraries(native_epub_tests PRIVATE native_epub zlibstatic)
