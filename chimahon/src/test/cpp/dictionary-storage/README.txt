Native dictionary storage regressions

Checks that dictionaries imported by older versions of the app still return the
same entries after hoshidicts converts them in place. The conversion replaces
hash.table with phf.table, so older versions cannot open a converted dictionary.

Requires CMake, Python and a C++23 compiler (GCC 14+ or a suitable Clang/libc++).
From the repository root:

  git clone https://github.com/DynDec/hoshidicts build/hoshidicts-legacy
  git -C build/hoshidicts-legacy checkout 91164452a9555a694ec2beb1f611c67ea2f980cb
  git -C build/hoshidicts-legacy submodule update --init --recursive
  cmake -S chimahon/src/test/cpp/dictionary-storage -B build/storage-legacy \
      -DHOSHIDICTS_DIR="$PWD/build/hoshidicts-legacy"
  cmake --build build/storage-legacy --target import_fixture
  cmake -S chimahon/src/test/cpp/dictionary-storage -B build/storage-tests
  cmake --build build/storage-tests --target storage_tests
  python chimahon/src/test/cpp/dictionary-storage/run_tests.py \
      --native-dir build/storage-tests --legacy-dir build/storage-legacy

91164452 is the last revision that wrote the v3 and v4 formats.
