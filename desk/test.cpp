#include "dial.h"
#include <cassert>
#include <vector>

#include "tiles.h"
void testTiles();
int main() {
  testTiles();
  Dial d;
  d.press(0);
  assert(d.window() == 1);
  d.turn(-1, 50);
  assert(d.provider == 2 && d.window() == 0);
  d.turn(1, 60);
  assert(d.provider == 0 && d.window() == 1);
  assert(d.progress(60) == 0 && d.progress(240) == 1);
  d.read(0, 250);
  assert(d.level(600) == 0);
  d.read(-1, 610);
  assert(d.level(610) < 0);
  d.read(0, 700);
  d.read(96, 1100, true);
  assert(d.level(1425) == 48 && d.level(1750) == 96);
  d.turn(1, 1800);
  d.turn(-1, 1810);
  assert(d.value() == 96);

  std::vector<uint16_t> pixels(466 * 466);
  Ring ring;
  ring.draw(pixels.data(), 0, 0);
  auto empty = pixels;
  ring.draw(pixels.data(), -1, 0);
  assert(empty == pixels);
  ring.draw(pixels.data(), 50, 0);
  assert(pixels[233 * 466 + 30] != empty[233 * 466 + 30]);
  assert(pixels[233 * 466 + 435] == empty[233 * 466 + 435]);
  ring.draw(pixels.data(), 100, 0);
  assert(pixels[233 * 466 + 435] != empty[233 * 466 + 435]);
  assert(pixels[0] == 0 && pixels[233 * 466 + 233] == 0);
}

void testTiles() {
  std::vector<uint16_t> before(466 * 466), after(before), copy(before);
  auto replay = [&](int x, int y, int w, int h) {
    assert(x >= 0 && y >= 0 && w > 0 && h > 0 && x + w <= 466 && y + h <= 466);
    for (int j = y; j < y + h; j++)
      std::copy_n(after.data() + 466 * j + x, w, copy.data() + 466 * j + x);
  };
  assert(flush(nullptr, after.data(), replay) == 466 * 466);
  assert(flush(before.data(), after.data(), replay) == 0);
  after.back() = 1;
  assert(flush(before.data(), after.data(), replay) == 4);
  assert(after == copy);
}
