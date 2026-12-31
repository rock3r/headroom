#pragma once
#include <algorithm>
#include <cstdint>
#include <cstring>

// Merge adjacent changed tiles in each row into one panel write.
template <class Write>
int flush(const uint16_t *old, const uint16_t *frame, Write write) {
  int pixels = 0;
  for (int y = 0; y < 466; y += 8) {
    int h = std::min(8, 466 - y), start = -1;
    for (int x = 0; x < 466; x += 8) {
      int w = std::min(8, 466 - x);
      bool dirty = !old;
      for (int j = 0; !dirty && j < h; j++) {
        int k = (y + j) * 466 + x;
        dirty = std::memcmp(old + k, frame + k, w * 2) != 0;
      }
      if (dirty && start < 0)
        start = x;
      if (start >= 0 && (!dirty || x + w == 466)) {
        int width = x - start + (dirty ? w : 0);
        write(start, y, width, h);
        pixels += width * h;
        start = -1;
      }
    }
  }
  return pixels;
}
