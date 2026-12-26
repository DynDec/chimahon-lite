#include "hoshidicts.h"

#include <filesystem>
#include <fstream>
#include <future>
#include <iostream>
#include <stdexcept>

namespace fs = std::filesystem;
static constexpr int term_count = 4000;

void require(bool condition, const std::string& message) {
  if (!condition) throw std::runtime_error(message);
}

void import_zip(const fs::path& zip, const fs::path& output, bool low_ram) {
  const auto result = dictionary_importer::import(zip.string(), output.string(), low_ram);
  require(result.success, "import failed: " + zip.string());
}

#ifndef IMPORT_ONLY
std::string expression(int i) { return i == 0 ? "食べる" : "term" + std::to_string(i); }
std::string glossary(int i, bool short_glossaries = false) {
  if (short_glossaries) return "[\"" + std::to_string(i) + "\"]";
  return "[\"Definition number " + std::to_string(i) +
      ": This is a dictionary definition with shared vocabulary, grammar and example sentences.\"]";
}

DictionaryQuery load(const fs::path& path) {
  DictionaryQuery query;
  query.add_term_dict(path.string());
  query.add_freq_dict(path.string());
  query.add_pitch_dict(path.string());
  query.add_kanji_dict(path.string());
  return query;
}

void validate(const fs::path& path, int count, bool short_glossaries = false) {
  auto query = load(path);
  for (int i = 0; i < count; ++i) {
    const auto terms = query.query(expression(i));
    require(terms.size() == 1 && terms.front().glossaries.size() == 1, "missing term " + expression(i));
    require(terms.front().glossaries.front().glossary == glossary(i, short_glossaries), "glossary round trip " + expression(i));
    require(terms.front().score == i, "term score changed");
  }
  const auto term = query.query("食べる").front();
  require(term.frequencies.size() == 1 && term.frequencies.front().frequencies.front().value == 42,
          "frequency changed");
  require(term.pitches.size() == 1 && term.pitches.front().pitches.size() == 1 &&
              term.pitches.front().pitches.front().position == 2,
          "pitch changed");
  const auto kanji = query.query_kanji("食");
  require(kanji.entries.size() == 1 && kanji.entries.front().definitions == std::vector<std::string>{"eat"},
          "kanji changed");
  require(query.get_styles().size() == 1 && query.get_styles().front().styles == ".storage-test { color: red; }",
          "styles changed");
  const auto media = query.get_media_file("StorageFixture", "example.bin");
  require(std::string(media.begin(), media.end()) == "storage-media", "media changed");
  Deinflector deinflector;
  Lookup lookup(query, deinflector);
  const auto results = lookup.lookup("食べました");
  require(!results.empty() && results.front().term.expression == "食べる" &&
          results.front().term.glossaries.front().glossary == glossary(0, short_glossaries), "deinflected lookup changed");
}

/** Opening a dictionary from an older build converts it in place: check the result, then reopen it. */
void validate_conversion(const fs::path& path, const char* marker, int count, bool short_glossaries = false) {
  require(fs::exists(path / marker) && fs::exists(path / "hash.table"), "legacy fixture not generated: " + path.string());
  validate(path, count, short_glossaries);
  require(fs::exists(path / "phf.table") && !fs::exists(path / "hash.table"), "dictionary was not converted");
  validate(path, count, short_glossaries);
}

void run(const fs::path& root) {
  const auto legacy = root / "legacy/large/StorageFixture";
  validate_conversion(legacy, ".hoshidicts_4", term_count);
  validate_conversion(root / "legacy/small/StorageFixture", ".hoshidicts_3", 1);
  validate_conversion(root / "legacy/tiny/StorageFixture", ".hoshidicts_3", 8, true);
  const auto metadata = root / "legacy/metadata/MetadataFixture";
  require(load(metadata).query_kanji("食").entries.size() == 1, "metadata-only kanji lost in conversion");

  for (bool low_ram : {false, true}) {
    const auto output = root / (low_ram ? "low-ram" : "normal");
    import_zip(root / "large.zip", output, low_ram);
    require(fs::exists(output / "StorageFixture/.hoshidicts_5"), "unexpected storage format");
    validate(output / "StorageFixture", term_count);
  }

  // A converted dictionary and a new import are queried together from several threads.
  auto mixed = load(root / "normal/StorageFixture");
  mixed.add_term_dict(legacy.string());
  std::vector<std::future<void>> workers;
  for (int thread = 0; thread < 4; ++thread) {
    workers.push_back(std::async(std::launch::async, [&mixed] {
      for (int i = 0; i < 100; ++i) {
        const auto terms = mixed.query(expression(i));
        require(terms.size() == 1 && terms.front().glossaries.size() == 2, "mixed dictionaries lost definitions");
        for (const auto& entry : terms.front().glossaries) require(entry.glossary == glossary(i), "mixed glossary");
      }
    }));
  }
  for (auto& worker : workers) worker.get();
  std::cout << "PASS: v3 and v4 conversion, new imports, metadata, media, lookup and mixed concurrent queries\n";
}
#endif

int main(int argc, char** argv) {
  try {
    if (argc == 4) import_zip(argv[1], argv[2], std::string(argv[3]) == "low");
#ifndef IMPORT_ONLY
    else if (argc == 2) run(argv[1]);
#endif
    else throw std::runtime_error("usage: storage_tests FIXTURE_ROOT or import_fixture ZIP OUTPUT low");
  } catch (const std::exception& e) {
    std::cerr << "FAIL: " << e.what() << '\n';
    return 1;
  }
}
