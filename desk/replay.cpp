#include "scene.h"
#include <cassert>
#include <cstdio>
#include <vector>
int main(int argc, char **) {
  static Scene scene;
  std::vector<uint16_t> frame(466 * 466), panel(frame);
  auto file = fopen("firmware/faces.bin", "rb");
  assert(file);
  fseek(file, 0, SEEK_END);
  long bytes = ftell(file);
  rewind(file);
  std::vector<uint16_t> assets((bytes + 1) / 2);
  assert(fread(assets.data(), 1, bytes, file) == size_t(bytes));
  fclose(file);
  scene.init(frame.data(), assets.data());
  scene.accept("aaaaaaaa00000001|Claude|5h session|72|Resets in 2h 18m|0", 0);
  scene.paint(0);
  const auto quiet = frame;
  for (int n = 0; n < 600; n++) {
    int ms = n * 1000 / 60;
    if (n == 4) {
      scene.accept("aaaaaaaa00000001|Claude|5h session|72|~Resets in 2h 18m|0",
                   ms);
      assert(!scene.party);
    }
    if (n == 37)
      scene.accept("aaaaaaaa00000001|Claude|5h session|72|Resets in 2h 18m|0",
                   ms);
    if (n == 40) {
      scene.feed = Feed{};
      scene.restore();
    }
    if (n == 48)
      scene.start(Next, ms);
    if (n == 112)
      scene.start(Up, ms);
    if (n == 182)
      scene.start(Prev, ms);
    if (n == 225)
      scene.start(Next, ms);
    if (n == 233)
      scene.start(Down, ms);
    if (n == 271)
      scene.start(Prev, ms);
    if (n == 304) {
      scene.accept("aaaaaaaa00000001|Claude|5h session|100|Resets in 5h|1", ms);
      assert(scene.party);
    }
    if (n == 430) {
      std::fill(frame.begin(), frame.end(), 0);
      scene.dirty.all();
    }
    if (n == 536)
      scene.restore();
    if (n >= 430 && n < 536)
      scene.dream.draw(frame.data(), scene.dirty, ms - 7166);
    else
      scene.paint(ms);
    int pixelsSent = 0;
    scene.dirty.send([&](int x, int y, int w, int h) {
      pixelsSent += w * h;
      for (int j = y; j < y + h; j++)
        std::copy_n(&frame[j * 466 + x], w, &panel[j * 466 + x]);
    });
    assert(panel == frame);
    // Filling the ring changes colour only, including at the leading edge.
    for (int i = 0; i < 100; ++i) {
      const auto &tick = scene.ticks[i];
      assert(tick.height == 21);
      assert(tick.shade == 100 || tick.shade % 16 == i / 10);
    }
    if ((n >= 48 && n < 68) || (n >= 182 && n < 202))
      assert(pixelsSent < 44500);
    // Every lit tick, provider badge, window pill and page marker must
    // use the same palette, even when a window swipe interrupts a turn.
    if (n >= 48 && n < 304) {
      auto accent = [&](int top, int bottom) {
        for (int y = top; y <= bottom; ++y)
          for (int x = 145; x < 321; ++x)
            for (int theme = 0; theme < 2; ++theme)
              if (panel[y * 466 + x] == tones[theme])
                return theme;
        return -1;
      };
      int pill = accent(266, 318);
      assert(pill >= 0);
      assert(accent(75, 110) == pill);
      for (int y = 125; y < 245; ++y)
        for (int x = 108; x < 358; ++x)
          assert(panel[y * 466 + x] != tones[1 - pill]);
      for (int i = 0; i < 100; ++i)
        assert(scene.ticks[i].shade == 100 ||
               scene.ticks[i].shade / 16 == pill);
      assert(accent(404, 414) == pill);
    }
    if (n < 40) {
      int changed = 0;
      for (size_t i = 0; i < frame.size(); i++) {
        if (quiet[i] == frame[i])
          continue;
        ++changed;
        assert(i % 466 >= 325 && i % 466 <= 337);
        assert(i / 466 >= 340 && i / 466 <= 342);
      }
      assert((changed > 0) == (n >= 4 && n < 37));
    }
    if (n == 265 || n == 300 || n == 537) {
      auto current = frame;
      scene.restore();
      scene.paint(ms);
      assert(current == frame);
    }
    if (argc > 1)
      std::fwrite(frame.data(), 2, frame.size(), stdout);
  }
}
