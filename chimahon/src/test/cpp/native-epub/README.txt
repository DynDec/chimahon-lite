Native EPUB engine regressions

Opens sample books and lays out and renders them in vertical and horizontal
writing. Needs CMake, Ninja, a C++23 compiler, the dictionary-renderer-core
submodules and a Japanese font. From the repository root:

  cmake -G Ninja -S chimahon/src/test/cpp/native-epub -B build/native-epub-tests
  cmake --build build/native-epub-tests --target native_epub_tests
  build/native-epub-tests/native_epub_tests <font.ttf> [folder for page images]
