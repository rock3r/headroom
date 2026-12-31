#include "scene.h"
#include "tiles.h"
#include <SDL3/SDL.h>
#include <fstream>
#include <ft2build.h>
#include FT_FREETYPE_H
#include <array>
#include <cstdio>
#include <stdexcept>
#include <string>

using Frame = std::array<uint16_t, 466 * 466>;
constexpr int white = 0xf5f6ef, legacyMuted = 0xa3b3bb, mint = 0x75ffcf;
struct Simulator {
  Ring ring;
  Dial dial;
  Frame frame{}, last{};
  FT_Library library{};
  FT_Face font{};
  Simulator() {
    if (FT_Init_FreeType(&library) ||
        FT_New_Face(
            library,
            "../core/designsystem/src/main/res/font/google_sans_flex.ttf", 0,
            &font))
      throw std::runtime_error("Run from desk/ with Headroom's font available");
  }
  ~Simulator() {
    FT_Done_Face(font);
    FT_Done_FreeType(library);
  }
  void dot(int x, int y, int radius, int color) {
    for (int j = -radius; j <= radius; j++)
      for (int i = -radius; i <= radius; i++)
        if (i * i + j * j <= radius * radius)
          frame[(y + j) * 466 + x + i] =
              rgb(color >> 16, (color >> 8) & 255, color & 255);
  }
  void text(std::string s, int x, int baseline, int size, int color,
            float opacity = 1, int tracking = 0) {
    FT_Set_Pixel_Sizes(font, 0, size);
    int width = -tracking;
    for (char c : s) {
      FT_Load_Char(font, c, FT_LOAD_DEFAULT);
      width += (font->glyph->advance.x >> 6) + tracking;
    }
    x -= width / 2;
    for (char c : s) {
      FT_Load_Char(font, c, FT_LOAD_RENDER);
      auto glyph = font->glyph;
      auto &bitmap = glyph->bitmap;
      for (unsigned j = 0; j < bitmap.rows; j++)
        for (unsigned i = 0; i < bitmap.width; i++) {
          int px = x + glyph->bitmap_left + int(i),
              py = baseline - glyph->bitmap_top + int(j);
          if (px < 0 || py < 0 || px >= 466 || py >= 466)
            continue;
          float a = opacity * bitmap.buffer[j * bitmap.pitch + i] / 255;
          if (a > 0)
            frame[py * 466 + px] = rgb((color >> 16) * a + 5 * (1 - a),
                                       ((color >> 8) & 255) * a + 9 * (1 - a),
                                       (color & 255) * a + 13 * (1 - a));
        }
      x += (glyph->advance.x >> 6) + tracking;
    }
  }
  void render(uint32_t now) {
    frame.fill(rgb(5, 9, 13));
    float t = dial.progress(now), level = dial.level(now);
    ring.draw(frame.data(), level, dial.reduced ? 0 : now);
    for (int i = 0; i <= 50; i++) {
      float a = (30 + i * 6) * .017453293f;
      for (int radius = i % 5 ? 175 : 170; radius <= 177; radius++)
        dot(int(233 - radius * std::sin(a)), int(233 + radius * std::cos(a)), 0,
            i % 5 ? 0x34434a : 0x778588);
    }
    int step = int(42 * (1 - t) * dial.direction);
    int x = 233 + (dial.vertical ? 0 : step), y = dial.vertical ? step : 0;
    int accent = level < 0     ? legacyMuted
                 : level <= 10 ? 0xff7357
                 : level <= 20 ? 0xffbd61
                               : mint;
    const char *names[] = {"CLAUDE", "CODEX", "COPILOT"};
    float alpha = dial.direction ? .15f + .85f * t : 1;
    text(names[dial.provider], x, 110, 23, white, dial.vertical ? 1 : alpha, 4);
    int number = dial.direction ? dial.value() : std::lround(level);
    text(level < 0 ? "--" : std::to_string(number), x - (level < 0 ? 0 : 16),
         226 + y, 126, white, alpha, -4);
    if (level >= 0)
      text("%",
           x + (number >= 100  ? 100
                : number >= 10 ? 74
                               : 45),
           222 + y, 37, accent, alpha);
    text(level < 0 ? "NO DATA" : "REMAINING", x, 261 + y, 17, accent, alpha, 3);
    text(dial.window() ? "Weekly limit" : "5h session", x, 319 + y, 27, white,
         alpha);
    text(level < 0       ? "Awaiting update"
         : dial.window() ? "Resets in 3d 6h"
                         : "Resets in 2h 18m",
         x, 352 + y, 21, legacyMuted, alpha);
    for (int i = 0; i < 3; i++)
      dot(211 + 22 * i, 415, i == dial.provider ? 5 : 3,
          i == dial.provider ? white : 0x506273);
    if (dial.reset && t < 1) {
      int radius = int(12 * std::sin(t * 3.14159f));
      for (int i = -radius; i <= radius; i++) {
        dot(315 + i, 100, (radius - std::abs(i)) / 4, white);
        dot(315, 100 + i, (radius - std::abs(i)) / 4, white);
      }
    }
  }
  void demo(bool movie) {
    Frame replay{};
    int pixels = 0, calls = 0;
    for (int i = 0; i < 300; i++) {
      int now = i * 1000 / 30;
      if (i == 52 || i == 98)
        dial.press(now);
      if (i == 135 || i == 180)
        dial.turn(1, now);
      if (i == 215)
        dial.read(96, now, true);
      if (i == 264)
        dial.turn(1, now);
      render(now);
      pixels += flush(i ? last.data() : nullptr, frame.data(),
                      [&](int x, int y, int w, int h) {
                        calls++;
                        for (int j = y; j < y + h; j++)
                          std::copy_n(frame.data() + 466 * j + x, w,
                                      replay.data() + 466 * j + x);
                      });
      if (replay != frame)
        throw std::runtime_error("Partial update mismatch");
      if (movie)
        std::fwrite(frame.data(), 2, frame.size(), stdout);
      last = frame;
    }
    std::fprintf(stderr,
                 "300 frames, mean %.1f%% of panel, %.1f writes/frame\n",
                 100. * pixels / (300 * frame.size()), calls / 300.);
  }
};
int main(int argc, char **argv) {
  if (argc > 1) {
    Simulator sim;
    sim.demo(std::string(argv[1]) == "--movie");
    return 0;
  }
  SDL_Window *window = nullptr;
  SDL_Renderer *renderer = nullptr;
  if (!SDL_Init(SDL_INIT_VIDEO) ||
      !SDL_CreateWindowAndRenderer("Headroom Desk   /   Demo", 466, 466, 0,
                                   &window, &renderer)) {
    std::fprintf(stderr, "%s\n", SDL_GetError());
    return 1;
  }
  auto texture = SDL_CreateTexture(renderer, SDL_PIXELFORMAT_RGB565,
                                   SDL_TEXTUREACCESS_STREAMING, 466, 466);
  if (!texture) {
    std::fprintf(stderr, "%s\n", SDL_GetError());
    return 1;
  }
  static Scene scene;
  std::vector<uint16_t> frame(466 * 466);
  std::ifstream input("firmware/faces.bin", std::ios::binary | std::ios::ate);
  if (!input)
    throw std::runtime_error("Run make run from desk/");
  std::vector<uint16_t> atlas((size_t(input.tellg()) + 1) / 2);
  input.seekg(0);
  input.read(reinterpret_cast<char *>(atlas.data()), atlas.size() * 2);
  scene.init(frame.data(), atlas.data());
  bool down = false;
  bool reduced = false;
  float x = 0, y = 0;
  while (true) {
    uint32_t now = SDL_GetTicks();
    SDL_Event e;
    while (SDL_PollEvent(&e)) {
      switch (e.type) {
      case SDL_EVENT_QUIT:
        return 0;
      case SDL_EVENT_MOUSE_BUTTON_DOWN:
        down = true;
        x = e.button.x;
        y = e.button.y;
        break;
      case SDL_EVENT_MOUSE_BUTTON_UP:
        if (down) {
          down = false;
          float dx = e.button.x - x, dy = e.button.y - y;
          if (std::max(std::abs(dx), std::abs(dy)) < 18)
            scene.start(Tap, now);
          else if (std::abs(dx) > std::abs(dy))
            scene.start(dx < 0 ? Next : Prev, now);
          else
            scene.start(dy < 0 ? Up : Down, now);
        }
        break;
      case SDL_EVENT_MOUSE_WHEEL:
        if (e.wheel.y)
          scene.start(e.wheel.y < 0 ? Next : Prev, now);
        break;
      case SDL_EVENT_KEY_DOWN:
        switch (e.key.key) {
        case SDLK_ESCAPE:
          return 0;
        case SDLK_RIGHT:
          scene.start(Next, now);
          break;
        case SDLK_LEFT:
          scene.start(Prev, now);
          break;
        case SDLK_UP:
          scene.start(Up, now);
          break;
        case SDLK_DOWN:
        case SDLK_SPACE:
          scene.start(Tap, now);
          break;
        case SDLK_R:
          scene.demoReset(now);
          break;
        case SDLK_M:
          reduced = !reduced;
          break;
        case SDLK_0:
          scene.feed.rows[scene.feed.index].pct = 0;
          scene.restore();
          break;
        case SDLK_N:
          scene.feed.rows[scene.feed.index].pct = -1;
          scene.restore();
          break;
        }
        break;
      }
    }
    if (reduced) {
      scene.initial = true;
      scene.party = false;
    }
    scene.paint(now);
    scene.dirty.send([&](int x, int y, int w, int h) {
      SDL_Rect rect{x, y, w, h};
      if (!SDL_UpdateTexture(texture, &rect, frame.data() + y * 466 + x, 932))
        throw std::runtime_error(SDL_GetError());
    });

    SDL_RenderTexture(renderer, texture, nullptr, nullptr);
    SDL_RenderPresent(renderer);
    auto elapsed = uint32_t(SDL_GetTicks() - now);
    if (elapsed < 16)
      SDL_Delay(16 - elapsed);
  }
}
