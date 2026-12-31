#pragma once
#include <algorithm>
#include <cstdint>

inline int column(int x) { return x + 6; }

struct Timings {
  uint32_t samples[100]{}, count = 0, missed = 0;
  uint32_t peak = 0, peakCpu = 0;
  uint64_t total = 0, render = 0, pixels = 0;
  void add(uint32_t us, uint32_t cpu) {
    if (us > peak) {
      peak = us;
      peakCpu = cpu;
    }
    samples[count++] = us;
    total += us;
    render += cpu;
    missed += us > 33333;
  }
  uint32_t p95() {
    std::sort(samples, samples + count);
    return samples[(count * 95 - 1) / 100];
  }
};

// 16x16 tiles. A row fits in a 32 bit mask.
struct Dirty {
  uint32_t rows[30]{};
  void mark(int x, int y) { rows[y >> 4] |= 1u << (x >> 4); }
  void all() { std::fill_n(rows, 30, (1u << 30) - 1); }
  template <class Send> void send(Send fn) {
    for (int y = 0; y < 466; y += 16) {
      auto &bits = rows[y >> 4];
      while (bits) {
        int left = __builtin_ctz(bits);
        int right = left + __builtin_ctz(~(bits >> left));
        fn(left * 16, y, std::min(466, right * 16) - left * 16,
           std::min(16, 466 - y));
        bits &= ~((1u << right) - 1);
      }
    }
  }
};

#include "dial.h"

// Group the annulus by degree so unchanged lighting skips entire PSRAM spans.
struct ArcIndex {
  int previous = -1;
  unsigned first[302]{};
  explicit ArcIndex(Ring &ring) {
    std::sort(ring.points.begin(), ring.points.end(),
              [](auto a, auto b) { return a.angle < b.angle; });
    for (auto p : ring.points)
      first[1 + p.angle / 10]++;
    for (int i = 1; i <= 301; i++)
      first[i] += first[i - 1];
  }
  bool changed(int i, int end, bool lighting) const {
    int start = i * 10;
    if (previous < 0)
      return true;
    if (start >= std::max(previous, end))
      return false;
    // Both end caps use continuous lighting and the trailing edge can move.
    return lighting || i < 3 || start + 9 >= std::min(previous, end) - 42;
  }
};

inline int paletteIndex(float level) {
  return level <= 10 ? 0 : level <= 20 ? 1 : 2;
}
