#include "epub.hpp"
#include "font_engine.hpp"
#include "image.hpp"
#include "layout.hpp"
#include "render.hpp"
#include "style.hpp"
#include "xhtml.hpp"

#include <cmath>
#include <cstdint>
#include <filesystem>
#include <fstream>
#include <iostream>
#include <map>
#include <memory>
#include <random>
#include <stdexcept>
#include <string>
#include <tuple>
#include <vector>
#include <zlib.h>

namespace fs = std::filesystem;

namespace {
constexpr int page_width = 480;
constexpr int page_height = 720;

using Files = std::vector<std::pair<std::string, std::string>>;

void require(bool condition, const std::string& message) {
  if (!condition) throw std::runtime_error(message);
}

template <typename Action>
void require_error(Action action, const std::string& expected) {
  try {
    action();
  } catch (const std::exception& error) {
    require(std::string(error.what()).find(expected) != std::string::npos,
            "expected \"" + expected + "\" but got \"" + error.what() + "\"");
    return;
  }
  throw std::runtime_error("expected an error containing \"" + expected + "\"");
}

void put16(std::string& out, unsigned value) {
  out.push_back(char(value & 0xff));
  out.push_back(char((value >> 8) & 0xff));
}

void put32(std::string& out, std::uint32_t value) {
  put16(out, value & 0xffff);
  put16(out, value >> 16);
}

std::string deflate_raw(const std::string& data) {
  z_stream stream{};
  require(deflateInit2(&stream, 9, Z_DEFLATED, -MAX_WBITS, 8, Z_DEFAULT_STRATEGY) == Z_OK, "deflateInit2");
  std::string out(deflateBound(&stream, uLong(data.size())), '\0');
  stream.next_in = reinterpret_cast<Bytef*>(const_cast<char*>(data.data()));
  stream.avail_in = uInt(data.size());
  stream.next_out = reinterpret_cast<Bytef*>(out.data());
  stream.avail_out = uInt(out.size());
  require(deflate(&stream, Z_FINISH) == Z_STREAM_END, "deflate");
  out.resize(stream.total_out);
  deflateEnd(&stream);
  return out;
}

std::string zip(const Files& files) {
  std::string out, directory;
  for (const auto& [name, data] : files) {
    const bool stored = name == "mimetype" || name.ends_with(".png");
    const std::string body = stored ? data : deflate_raw(data);
    std::string common;
    put16(common, 0x800);
    put16(common, stored ? 0 : 8);
    put32(common, 0);
    put32(common, std::uint32_t(crc32(0, reinterpret_cast<const Bytef*>(data.data()), uInt(data.size()))));
    put32(common, std::uint32_t(body.size()));
    put32(common, std::uint32_t(data.size()));
    put16(common, unsigned(name.size()));
    put16(common, 0);

    put32(directory, 0x02014b50);
    put16(directory, 20);
    put16(directory, 20);
    directory += common;
    directory.append(10, '\0');
    put32(directory, std::uint32_t(out.size()));
    directory += name;

    put32(out, 0x04034b50);
    put16(out, 20);
    out += common + name + body;
  }
  const auto directory_offset = std::uint32_t(out.size());
  out += directory;
  put32(out, 0x06054b50);
  put32(out, 0);
  put16(out, unsigned(files.size()));
  put16(out, unsigned(files.size()));
  put32(out, std::uint32_t(directory.size()));
  put32(out, directory_offset);
  put16(out, 0);
  return out;
}

std::string chapter(const std::string& body) {
  return "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
         "<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>見えない題名</title>"
         "<link rel=\"stylesheet\" href=\"../style/book.css\"/></head><body>" +
         body + "</body></html>";
}

const std::string sentence = "吾輩は猫である。名前はまだ無い。どこで生れたかとんと見当がつかぬ。";
constexpr int paragraphs = 40;

struct TempFile {
  fs::path path;
  explicit TempFile(const std::string& name)
      : path(fs::temp_directory_path() / (std::to_string(std::random_device{}()) + "-" + name)) {}
  ~TempFile() {
    std::error_code ignored;
    fs::remove(path, ignored);
  }
};

std::string png_image() {
  const TempFile file("native-epub-test-image.png");
  epub::write_png(file.path, epub::Canvas(120, 80, 0xff0000ffu));
  std::ifstream in(file.path, std::ios::binary);
  return {std::istreambuf_iterator<char>(in), {}};
}

Files sample_files() {
  std::string text = "<h1 id=\"start\">第一章</h1>";
  for (int i = 0; i < paragraphs; ++i) text += "<p>" + sentence + "</p>";
  text += "<p id=\"end\"><ruby>漢字<rt>かんじ</rt></ruby>の終わり</p>";
  return {
      {"mimetype", "application/epub+zip"},
      {"META-INF/container.xml",
       "<?xml version=\"1.0\"?><container><rootfiles>"
       "<rootfile full-path=\"OEBPS/content.opf\"/></rootfiles></container>"},
      {"OEBPS/content.opf",
       "<?xml version=\"1.0\"?><package><metadata><dc:title>猫</dc:title>"
       "<dc:creator>夏目漱石</dc:creator></metadata><manifest>"
       "<item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>"
       "<item id=\"css\" href=\"style/book.css\" media-type=\"text/css\"/>"
       "<item id=\"c1\" href=\"text/one.xhtml\" media-type=\"application/xhtml+xml\"/>"
       "<item id=\"notes\" href=\"text/notes.xhtml\" media-type=\"application/xhtml+xml\"/>"
       "<item id=\"c2\" href=\"text/two%20b.xhtml\" media-type=\"application/xhtml+xml\"/>"
       "<item id=\"image\" href=\"image/red.png\" media-type=\"image/png\"/>"
       "</manifest><spine page-progression-direction=\"rtl\"><itemref idref=\"c1\"/>"
       "<itemref idref=\"notes\" linear=\"no\"/><itemref idref=\"c2\"/></spine></package>"},
      {"OEBPS/nav.xhtml",
       "<html><body><nav epub:type=\"toc\"><ol><li><a href=\"text/one.xhtml#start\">第一章</a></li>"
       "<li><a href=\"text/two%20b.xhtml\">第二章</a></li></ol></nav></body></html>"},
      {"OEBPS/style/book.css", "p { margin: 0; } h1 { font-size: 1.5em; }"},
      {"OEBPS/text/one.xhtml", chapter(text)},
      {"OEBPS/text/notes.xhtml", chapter("<p>注釈</p>")},
      {"OEBPS/text/two b.xhtml", chapter("<p>図の前</p><img src=\"../image/red.png\"/><p>図の後</p>")},
      {"OEBPS/image/red.png", png_image()},
  };
}

native_epub::Book open_book(const std::string& bytes) {
  const TempFile file("native-epub-test.epub");
  std::ofstream(file.path, std::ios::binary) << bytes;
  return native_epub::Book::open(file.path);
}

native_epub::Book open_mapped(std::string bytes) {
  const auto owner = std::make_shared<const std::string>(std::move(bytes));
  return native_epub::Book::open_view({reinterpret_cast<const std::uint8_t*>(owner->data()), owner->size()}, owner);
}

std::string patched(std::string bytes, const std::string& entry, std::size_t field, std::uint32_t value, int size) {
  const auto header = bytes.rfind(entry) - 46;
  for (int i = 0; i < size; ++i) bytes[header + field + std::size_t(i)] = char(value >> (8 * i));
  return bytes;
}

struct Rendered {
  std::vector<epub::LayoutResult> pages;
  std::vector<epub::Canvas> canvases;
};

class Renderer {
 public:
  explicit Renderer(std::string font) : font_(std::move(font)) {}

  std::vector<epub::LayoutResult> layout(const native_epub::Book& book, int spine, bool vertical) {
    const auto& href = book.spine().at(std::size_t(spine)).href;
    const auto bytes = book.read_resource(href);
    auto parsed = epub::parse_xhtml({reinterpret_cast<const char*>(bytes.data()), bytes.size()});
    const auto css = book.read_resource(native_epub::Book::resolve_href(href, "../style/book.css"));
    const std::string mode = vertical ? "vertical-rl" : "horizontal-tb";
    epub::apply_css(*parsed.root, {"html { writing-mode: " + mode + "; }", std::string(css.begin(), css.end())});
    require((epub::principal_writing_mode(*parsed.root) != epub::WritingMode::horizontal_tb) == vertical,
            "writing mode was not applied");
    const auto lookup = [this](double px, bool bold, bool italic) -> epub::text::FontFace& {
      return face(px, bold, italic);
    };
    const auto resolve = [&](const std::string& target) { return native_epub::Book::resolve_href(href, target); };
    const auto image_size = [&](const std::string& resource, int& width, int& height) {
      return epub::probe_image_size(book.read_resource(resource), width, height);
    };
    auto flow = epub::layout_shaped_document(
        *parsed.root, vertical ? page_width * epub::kMaxFlowPages : page_width,
        vertical ? page_height : page_height * epub::kMaxFlowPages, lookup, resolve, image_size, page_width,
        page_height, 1.5, 0x000000ffu);
    return epub::fragment_pages(std::move(flow), vertical, vertical, page_width, page_height);
  }

  Rendered render(const native_epub::Book& book, int spine, bool vertical) {
    Rendered out;
    out.pages = layout(book, spine, vertical);
    for (const auto& page : out.pages) {
      epub::Canvas canvas(page_width, page_height);
      for (const auto& image : page.images)
        canvas.draw_image(epub::decode_image(book.read_resource(image.resource)), image.bounds);
      for (const auto& fragment : page.fragments) {
        auto& font = face(fragment.font_size, fragment.bold, fragment.italic);
        for (const auto& glyph : fragment.glyphs) {
          require(!glyph.missing, "the test font lacks a glyph of " + fragment.text);
          canvas.blend(font.rasterize(glyph.glyph_id), glyph.pen_x, glyph.baseline_y, fragment.color);
        }
      }
      out.canvases.push_back(std::move(canvas));
    }
    return out;
  }

 private:
  epub::text::FontFace& face(double px, bool bold, bool italic) {
    const auto key = std::make_tuple(int(std::lround(px * 64)), bold, italic);
    return faces_.try_emplace(key, font_, float(px), 0, bold, italic).first->second;
  }

  std::string font_;
  std::map<std::tuple<int, bool, bool>, epub::text::FontFace> faces_;
};

std::string page_text(const std::vector<epub::LayoutResult>& pages) {
  std::string text;
  for (const auto& page : pages)
    for (const auto& fragment : page.fragments)
      if (!fragment.ruby) text += fragment.text;
  std::erase_if(text, [](char c) { return c == ' ' || c == '\n'; });
  return text;
}

std::size_t inked(const epub::Canvas& canvas) {
  std::size_t count = 0;
  for (std::size_t i = 0; i < canvas.rgba.size(); i += 4) count += canvas.rgba[i] < 128;
  return count;
}

void test_package(const native_epub::Book& book) {
  require(book.title() == "猫" && book.author() == "夏目漱石", "metadata");
  require(book.page_progression_direction() == "rtl", "page progression");
  const auto& spine = book.spine();
  require(spine.size() == 3, "every section is counted");
  require(spine[0].linear && !spine[1].linear && spine[2].linear, "linear flags");
  require(spine[2].href == "OEBPS/text/two b.xhtml", "escaped href");
  require(book.toc().size() == 2 && book.toc()[0].fragment == "start" && book.toc()[1].href == spine[2].href,
          "contents");
}

void test_search(const native_epub::Book& book) {
  const auto hits = book.search("漢字の終わり", 10);
  require(hits.size() == 1 && hits[0].spine == 0, "search skips ruby readings");
  require(book.search("注釈", 10).at(0).spine == 1, "search reports the full section number");
  require(book.search("見えない題名", 10).empty(), "search ignores the document title");
}

void test_sentence(const native_epub::Book& book) {
  const auto hit = book.search("名前はまだ", 1).at(0);
  require(book.text_around(hit.spine, hit.offset, 240) == "名前はまだ無い。", "a sentence is whole and keeps its mark");
}

void test_text(Renderer& renderer, const native_epub::Book& book, bool vertical, const fs::path& images) {
  const auto rendered = renderer.render(book, 0, vertical);
  const std::string name = vertical ? "vertical" : "horizontal";
  require(rendered.pages.size() > 1, name + " text spans several pages");
  std::string expected = "第一章";
  for (int i = 0; i < paragraphs; ++i) expected += sentence;
  require(page_text(rendered.pages) == expected + "漢字の終わり", name + " text is complete and in reading order");
  for (std::size_t i = 0; i < rendered.pages.size(); ++i) {
    require(inked(rendered.canvases[i]) > 100, name + " page " + std::to_string(i) + " is blank");
    if (!images.empty()) epub::write_png(images / (name + "-" + std::to_string(i) + ".png"), rendered.canvases[i]);
  }
  const auto& fragments = rendered.pages[1].fragments;
  const auto& first = fragments.front().bounds;
  const auto& last = fragments.back().bounds;
  require(vertical ? first.x > last.x : first.y < last.y, name + " lines progress in the writing direction");
}

void test_image(Renderer& renderer, const native_epub::Book& book) {
  const auto rendered = renderer.render(book, 2, false);
  std::size_t images = 0;
  for (const auto& page : rendered.pages) images += page.images.size();
  require(images == 1, "the illustration is placed once");
  std::size_t red = 0;
  for (const auto& canvas : rendered.canvases)
    for (std::size_t i = 0; i < canvas.rgba.size(); i += 4)
      red += canvas.rgba[i] == 255 && canvas.rgba[i + 1] == 0 && canvas.rgba[i + 2] == 0;
  require(red > 1000, "the illustration is drawn");
}

void test_mapped(Renderer& renderer, const std::string& bytes) {
  auto book = open_mapped(bytes);
  require(book.spine().empty(), "the caller supplies the sections");
  std::vector<native_epub::SpineItem> sections;
  for (const auto* href : {"OEBPS/text/notes.xhtml", "missing.xhtml", "OEBPS/text/two b.xhtml", "OEBPS/text/one.xhtml"})
    sections.push_back({.href = href, .media_type = "application/xhtml+xml"});
  book.set_spine(sections);
  const auto hits = book.search("漢字の終わり", 10);
  require(hits.size() == 1 && hits[0].spine == 3, "search uses the supplied section numbers");
  const auto rendered = renderer.render(book, 3, true);
  require(page_text(rendered.pages).starts_with("第一章" + sentence), "a mapped book is laid out");
}

void test_odd_archives() {
  const auto text = [](const native_epub::Book& book, const std::string& path) {
    const auto bytes = book.read_resource(path);
    return std::string(bytes.begin(), bytes.end());
  };
  const auto bytes = zip({{"content.opf", "<package><broken"},
                          {"one.xhtml", "first"},
                          {"one.xhtml", "second"},
                          {"../outside.txt", "outside"},
                          {"100%.xhtml", "percent"},
                          {"a%20b.xhtml", "escaped name"},
                          {"odd.bin", std::string(4000, 'x')}});
  const auto book = open_mapped(bytes);
  require(text(book, "one.xhtml") == "first", "a repeated entry keeps the first copy");
  require(text(book, "100%.xhtml") == "percent" && text(book, "a%20b.xhtml") == "escaped name",
          "entry names are not decoded");
  require(native_epub::Book::resolve_href("100%/a.xhtml", "b%20c.xhtml#x") == "100%/b c.xhtml", "links are decoded once");
  require_error([&] { text(book, "../outside.txt"); }, "escapes archive root");

  constexpr std::size_t flags = 8, method = 10, size = 24;
  for (const auto& unreadable : {patched(bytes, "odd.bin", flags, 1, 2), patched(bytes, "odd.bin", method, 99, 2)}) {
    const auto other = open_mapped(unreadable);
    require(text(other, "one.xhtml") == "first", "an unreadable entry does not affect the others");
    require_error([&] { text(other, "odd.bin"); }, "not found");
  }
  require_error([&] { text(open_mapped(patched(bytes, "odd.bin", size, 1u << 29, 4)), "odd.bin"); }, "impossible size");
  auto zip64 = bytes;
  zip64.replace(zip64.size() - 14, 4, "\xff\xff\xff\xff");
  require_error([&] { open_mapped(zip64); }, "ZIP64");
}

void test_long_section(Renderer& renderer) {
  constexpr int lines = 12000;
  std::string text, expected;
  for (int i = 0; i < lines; ++i) {
    const auto line = std::to_string(i * 7919);
    text += "<p>" + line + "</p>";
    expected += line;
  }
  auto files = sample_files();
  for (auto& [name, content] : files)
    if (name == "OEBPS/text/one.xhtml") content = chapter(text);
  const auto book = open_book(zip(files));
  for (const bool vertical : {true, false}) {
    const auto pages = renderer.layout(book, 0, vertical);
    require(pages.size() > 400, "a long section spans more than 400 pages");
    require(page_text(pages) == expected, "a long section keeps all of its text");
  }
}

void test_readable_text() {
  constexpr std::uint32_t white = 0xffffffffu, black = 0x000000ffu, blue = 0x0000ffffu, red = 0xff0000ffu;
  const auto shown = [](std::uint32_t color, std::uint32_t text, std::uint32_t background, bool boxed = false) {
    epub::LayoutResult page;
    epub::Fragment fragment;
    fragment.bounds = {10, 10, 20, 20};
    fragment.color = fragment.emphasis_color = color;
    page.fragments.push_back(fragment);
    if (boxed) page.boxes.push_back({{0, 0, 100, 100}, 0, white, 0, 0, 0});
    epub::keep_text_readable(page, text, background);
    return page.fragments[0].color;
  };
  require(shown(blue, white, black) == white && shown(black, white, black) == white, "dark ink on a dark page");
  require(shown(red, white, black) == red, "a readable colour is kept");
  require(shown(blue, white, black, true) == blue, "text on its own background is kept");
  require(shown(blue, black, white) == blue && shown(white, black, white) == white, "a white page is kept as made");
}

void test_damaged(const std::string& bytes) {
  require_error([] { open_book("not a book"); }, "not a ZIP archive");
  require_error([&] { open_book(bytes.substr(0, bytes.size() / 2)); }, "end-of-central-directory");
  require_error([] { open_book(zip({{"mimetype", "application/epub+zip"}})); }, "container.xml");
}
}

int main(int argc, char** argv) {
  if (argc < 2) {
    std::cerr << "usage: native_epub_tests <font> [folder for page images]\n";
    return 2;
  }
  try {
    const fs::path images = argc > 2 ? argv[2] : "";
    if (!images.empty()) fs::create_directories(images);
    const auto bytes = zip(sample_files());
    const auto book = open_book(bytes);
    Renderer renderer(argv[1]);
    test_package(book);
    test_search(book);
    test_sentence(book);
    test_text(renderer, book, true, images);
    test_text(renderer, book, false, images);
    test_image(renderer, book);
    test_mapped(renderer, bytes);
    test_odd_archives();
    test_long_section(renderer);
    test_readable_text();
    test_damaged(bytes);
  } catch (const std::exception& error) {
    std::cerr << "FAILED: " << error.what() << '\n';
    return 1;
  }
  std::cout << "native EPUB engine tests passed\n";
  return 0;
}
