#pragma once
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>

struct Dial {
  int samples[3][2] = {{72, 43}, {18, 86}, {0, -1}};
  int selected[3] = {};
  int provider = 0, direction = 0;
  bool vertical = false, reset = false, reduced = false;
  uint32_t start = 0, duration = 0;
  float from = 72;

  int window() const { return selected[provider]; }
  int value() const { return samples[provider][window()]; }
  float progress(uint32_t now) const {
    if (reduced || !duration)
      return 1;
    float t = std::min(1.f, float(now - start) / duration);
    return t * t * (3 - 2 * t);
  }
  float level(uint32_t now) const {
    if (value() < 0)
      return -1;
    return from + (value() - from) * progress(now);
  }
  void begin(uint32_t now, int step, bool up, bool refill = false) {
    from = std::max(0.f, level(now));
    start = now;
    direction = step;
    vertical = up;
    reset = refill;
    duration = step ? 180 : refill ? 650 : 350;
  }
  void turn(int step, uint32_t now) {
    begin(now, step, false);
    provider = (provider + step + 3) % 3;
  }
  void press(uint32_t now, int step = 1) {
    begin(now, step, true);
    selected[provider] ^= 1;
  }
  void read(int pct, uint32_t now, bool refill = false) {
    begin(now, 0, false, refill);
    samples[provider][window()] = std::clamp(pct, -1, 100);
  }
};

inline uint16_t rgb(int r, int g, int b) {
  return (r >> 3) << 11 | (g >> 2) << 5 | (b >> 3);
}

// Map each annulus pixel once. Angle zero is 7 o'clock, clockwise.
struct Ring {
  struct Point {
    uint32_t offset;
    uint16_t angle;
    int16_t depth;
  };
  std::vector<Point> points;
  Ring() {
    points.reserve(70000);
    for (int y = 0; y < 466; y++)
      for (int x = 0; x < 466; x++) {
        float dx = x - 232.5f, dy = y - 232.5f;
        float depth = std::hypot(dx, dy) - 203;
        if (std::abs(depth) > 27)
          continue;
        float angle = std::atan2(-dx, dy) * 180 / 3.14159265f - 30;
        if (angle < 0)
          angle += 360;
        if (angle <= 300)
          points.push_back({uint32_t(y * 466 + x), uint16_t(angle * 10),
                            int16_t(std::round(depth * 4))});
      }
  }
  void draw(uint16_t *out, float level, uint32_t now) const {

    Light lights[301];
    float phase = (now % 8000) * 6.283185f / 8000;
    for (int i = 0; i <= 300; i++) {
      float a = i * .0174533f;
      float s = .5f + .5f * std::cos(a - phase);
      s *= s;
      s *= s;
      s *= s;
      lights[i] = {
          3 * std::sin(3 * a - phase) + 2 * std::cos(5 * a + 2 * phase), s * s};
    }
    const int end = int(30 * level);
    for (auto p : points)
      out[p.offset] = shade(p, level, end, lights[p.angle / 10]);
  }
  struct Light {
    float wave, shine;
  };
  static uint16_t shade(Point p, float level, int end, Light l) {
    float d = p.depth * .25f;
    float edge = std::abs(d);
    auto band = [](float x, float width) {
      return std::max(0.f, 1 - std::abs(x) / width);
    };
    float track = band(edge, 12) * .11f + band(edge - 10, 1.4f) * .21f;
    float r = 5 + 64 * track, g = 9 + 96 * track, b = 13 + 108 * track;
    if (p.angle < end) {

      // Taper both ends into a bright curved lens.
      float distance = std::min<int>(p.angle, end - p.angle) * .3543f;
      float inset = std::max(0.f, 10 - distance);
      float rim = std::sqrt(d * d + inset * inset);
      float core = band(d - l.wave, 9);
      float glow = band(edge, 27);
      float hot = band(d - l.wave, 2.1f) * .55f + band(rim - 9, 1.4f) * .65f +
                  band(end - p.angle, 42) * glow * .7f + l.shine * glow * .68f;
      float energy = core * .76f + glow * glow * .45f;
      float blue = band(d + l.wave + 6, 5);
      float fade =
          std::min(1.f, distance / 9) * band(std::max(0.f, rim - 10), 16);
      r += 235 * hot + (level <= 20 ? 250 : 32) * energy + 64 * blue;
      g += 255 * hot +
           (level <= 10   ? 53
            : level <= 20 ? 145
                          : 216) *
               energy +
           36 * blue;
      b += 255 * hot + (level <= 20 ? 34 : 177) * energy + 146 * blue;
      float lens = std::min(1.f, std::max(0.f, 11 - rim));
      float amount = lens + (1 - lens) * fade * .35f;
      r = 5 + (r - 5) * amount;
      g = 9 + (g - 9) * amount;
      b = 13 + (b - 13) * amount;
    }
    return rgb(std::min(255.f, r), std::min(255.f, g), std::min(255.f, b));
  }
};
