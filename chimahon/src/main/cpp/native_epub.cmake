set(NATIVE_EPUB_DIR "${CMAKE_CURRENT_LIST_DIR}/native_epub")
add_library(native_epub STATIC
    "${NATIVE_EPUB_DIR}/src/epub.cpp"
    "${NATIVE_EPUB_DIR}/src/xhtml.cpp"
    "${NATIVE_EPUB_DIR}/src/style.cpp"
    "${NATIVE_EPUB_DIR}/src/layout.cpp"
    "${NATIVE_EPUB_DIR}/src/fragment.cpp"
    "${NATIVE_EPUB_DIR}/src/font_engine.cpp"
    "${NATIVE_EPUB_DIR}/src/render.cpp"
    "${NATIVE_EPUB_DIR}/src/image.cpp"
)
target_include_directories(native_epub
    PUBLIC "${NATIVE_EPUB_DIR}/src"
    PRIVATE "${NATIVE_EPUB_DIR}/third_party/stb"
)
target_link_libraries(native_epub PRIVATE harfbuzz freetype zlibstatic)
set_target_properties(native_epub PROPERTIES
    POSITION_INDEPENDENT_CODE ON
    CXX_VISIBILITY_PRESET hidden
)
if(ANDROID)
    target_compile_options(native_epub PRIVATE -O3 -ffunction-sections -fdata-sections)
endif()
if(MSVC)
    target_compile_options(native_epub PUBLIC /utf-8)
endif()
