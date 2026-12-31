#include "device.h"
#include "dial.h"
#include <cassert>
#include <vector>
int main() {
  Ring ring;
  ArcIndex arc(ring);
  std::vector<uint16_t> reference(466 * 466), cached(reference);
  for (int end : {2160, 2160, 2210, 541, 0, 0, 3000, 2160}) {
    for (auto p : ring.points)
      reference[p.offset] =
          p.angle < end ? std::min<int>(42, end - p.angle) : 0;
    for (int i = 0; i <= 300; i++) {
      if (!arc.changed(i, end, false))
        continue;
      for (auto k = arc.first[i]; k < arc.first[i + 1]; k++) {
        auto p = ring.points[k];
        assert(p.angle / 10 == i);
        cached[p.offset] = p.angle < end ? std::min<int>(42, end - p.angle) : 0;
      }
    }
    arc.previous = end;
    assert(reference == cached);
    assert(!arc.changed(100, 2160, false) || end < 1050);
  }
  assert(paletteIndex(-1) == 0 && paletteIndex(10) == 0 &&
         paletteIndex(10.1f) == 1 && paletteIndex(20) == 1 &&
         paletteIndex(21) == 2);
  assert(column(0) == 6 && column(465) == 471);
  Timings t;
  for (int i = 1; i <= 100; i++)
    t.add(i * 1000, i * 500);
  assert(t.p95() == 95000 && t.missed == 67 && t.render == 2525000);
  assert(t.peak == 100000 && t.peakCpu == 50000);
  std::vector<uint16_t> panel(466 * 466), frame(panel);
  Dirty dirty;
  for (int y = 0; y < 466; y += 3)
    for (int x = 0; x < 466; x += 5) {
      dirty.mark(x, y);
      frame[y * 466 + x] = 123;
    }
  dirty.mark(465, 465);
  frame.back() = 1;
  dirty.send([&](int x, int y, int w, int h) {
    assert(!(x % 2 || y % 2 || w % 2 || h % 2) && x + w <= 466 &&
           y + h <= 466 && h <= 16);
    for (int j = y; j < y + h; j++)
      std::copy_n(&frame[j * 466 + x], w, &panel[j * 466 + x]);
  });
  assert(panel == frame);
  dirty.send([](int, int, int, int) { assert(false); });
}
