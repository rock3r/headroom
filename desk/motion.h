#pragma once
#include "device.h"

enum Gesture { None, Next, Prev, Up, Down, Tap, Hold };
inline Gesture probeGesture(int cmd) {
  switch (cmd) {
  case 'n': return Next;
  case 'p': return Prev;
  case 'u': return Up;
  case 'd': return Down;
  default: return None;
  }
}

// A 312 ms switch spans 20 frames. Include the last pacing interval in FPS.
struct SwitchProbe {
  Timings work{};
  Gesture gesture = None;
  int64_t first = 0, elapsed = 0;
  bool active = false;
  void begin(Gesture g, int64_t start) {
    work = {};
    gesture = g;
    first = start;
    active = true;
  }
  bool finishFrame(int64_t start, int64_t done) {
    if (!active)
      return false;
    if (work.count < 20) {
      work.add(done - start, 0);
      return false;
    }
    elapsed = start - first;
    active = false;
    return true;
  }
};
struct Touch {
  int x = 0, y = 0, dx = 0, dy = 0;
  bool tracking = false;
  uint32_t start = 0;
  Gesture sample(bool down, int px, int py, uint32_t now) {
    if (down) {
      if (!tracking) {
        tracking = true;
        start = now;
        x = px;
        y = py;
        dx = dy = 0;
      }
      if (std::abs(px - x) + std::abs(py - y) > std::abs(dx) + std::abs(dy)) {
        dx = px - x;
        dy = py - y;
      }
      return None;
    }
    if (!tracking)
      return None;
    tracking = false;
    if (std::max(std::abs(dx), std::abs(dy)) >= 42)
      return std::abs(dx) > std::abs(dy) ? (dx < 0 ? Next : Prev)
                                         : (dy < 0 ? Up : Down);
    if (now - start >= 850 && std::abs(dx) + std::abs(dy) < 25)
      return Hold;
    return now - start < 450 && std::abs(dx) + std::abs(dy) < 25 ? Tap : None;
  }
};

enum Rest { Active, Dream, Blank };
inline Rest idleMode(uint32_t elapsed) {
  return elapsed >= 600000 ? Blank : elapsed >= 60000 ? Dream : Active;
}

// A moving convex boundary. Coordinates behind the rim sample the incoming
// face. The two sides of the meniscus bend light in opposite directions.
struct Lens {
  bool vertical = false;
  int sign = 1, previous = -60;
  int8_t bend[41]{};
  uint16_t tint[16][41]{};
  int xbow[240]{};
  int half[280]{};
  Lens() {
    for (int i = 0; i < 280; i++)
      half[i] = int(std::sqrt(166 * 166 - (i - 153) * (i - 153) - 1));
    for (int i = -12; i <= 12; i++) {
      float k = i / 12.f;
      bend[i + 20] = std::lround(26 * k * (1 - std::abs(k)));
      float s = std::max(0.f, 1 - std::abs(i + 4) / 3.f);
      float a = std::max(0.f, 1 - std::abs(i - 2) / 2.f);
      float haze = (1 - std::abs(k)) * (1 - std::abs(k));
      for (int j = 0; j < 16; j++) {
        float f = j / 15.f;
        float red = std::max(0.f, 1 - std::abs(i - 5) / 4.f);
        float glint = std::max(0.f, 1 - std::abs(i + 1) / 2.f);
        tint[j][i + 20] =
            rgb(18 * haze + 100 * s + 110 * a + 190 * red + 215 * f * glint,
                46 * haze + 194 * s + 15 * a + 38 * red + 205 * f * glint,
                53 * haze + 185 * s + 185 * a + 173 * f * glint);
      }
    }
    for (int x = 0; x < 240; x++)
      xbow[x] = (x - 120) * (x - 120) / 580;
  }
  void begin(bool axis, int dir) {
    vertical = axis;
    sign = dir;
    previous = -60;
  }
  void draw(uint16_t *frame, const uint16_t *old, const uint16_t *next, float t,
            Dirty &dirty) {
    int span = vertical ? 280 : 240;
    int pos = t >= 1 ? span + 60 : int((span + 64) * t) - 48;
    if (pos == previous)
      return;
    int glint = int((.5f + .42f * std::sin(6.283185f * t)) * 260);
    for (int y = 0; y < 280; y++) {
      int lo = std::max(0, 120 - half[y]), hi = std::min(239, 120 + half[y]);
      int cy = y - 140;
      int bow = cy * cy / 580;
      if (!vertical) {
        int l = previous - 12 + bow, r = pos + 12 + bow;
        lo = std::max(lo, sign > 0 ? 239 - r : l);
        hi = std::min(hi, sign > 0 ? 239 - l : r);
      } else {
        int u = sign > 0 ? 279 - y : y;
        if (u < previous - 12 || u > pos + 37)
          continue;
      }
      if (hi < lo)
        continue;
      auto dst = frame + (80 + y) * 466 + 113;
      int first = 240, last = -1;
      for (int x = lo; x <= hi; x++) {

        int d = (vertical ? (sign > 0 ? 279 - y : y) - xbow[x]
                          : (sign > 0 ? 239 - x : x) - bow) -
                pos;
        if (d > 12)
          continue;
        int idx = y * 240 + x;
        uint16_t col;
        if (d < -12)
          col = next[idx];
        else {
          int shift = sign * bend[d + 20];
          int at = vertical ? std::clamp(y + shift, 0, 279) * 240 + x
                            : y * 240 + std::clamp(x + shift, 0, 239);
          auto src = d > 0 ? old : next;
          uint16_t base = src[at];
          // Screen a cool inner caustic and a violet trailing reflection.
          int cross = vertical ? x : y;
          uint16_t glow =
              tint[std::max(0, 15 - (std::abs(cross - glint) >> 2))][d + 20];
          col = std::max(base & 0xf800, glow & 0xf800) |
                std::max(base & 0x7e0, glow & 0x7e0) |
                std::max(base & 31, glow & 31);
        }
        if (dst[x] != col) {
          dst[x] = col;
          first = std::min(x, first);
          last = x;
        }
      }
      if (last >= 0)
        for (int tile = (first + 113) >> 4; tile <= (last + 113) >> 4; tile++)
          dirty.mark(tile * 16, y + 80);
    }
    previous = pos;
  }
};

// A breathing torus knot projected through a rotating camera. Erase the
// previous strand before drawing the next, including self-intersections.
struct Dreamer {
  static constexpr int n = 480;
  uint16_t xs[n]{}, ys[n]{};
  void dab(uint16_t *frame, Dirty &dirty, int x, int y, int r, uint16_t c) {
    for (int j = -r; j <= r; j++)
      for (int i = -r; i <= r; i++) {
        if (i * i + j * j > r * r)
          continue;
        frame[(y + j) * 466 + x + i] = c;
        dirty.mark(x + i, y + j);
      }
  }
  void draw(uint16_t *frame, Dirty &dirty, uint32_t elapsed) {
    for (int i = 0; i < n; i++)
      if (xs[i])
        dab(frame, dirty, xs[i], ys[i], 3, 0);
    float t = elapsed * .001f;
    float c = cosf(.73f * t), s = sinf(.73f * t);
    for (int i = 0; i < n; i++) {
      float a = i * 6.283185f / n;
      float r = 65 + 30 * cosf(3 * a + .61f * t);
      float x = r * cosf(2 * a + .41f * t), y = r * sinf(2 * a + .41f * t),
            z = 42 * sinf(3 * a + .61f * t);
      float depth = (s * y + c * z) / 110;
      float scale = 1 + .2f * depth;
      xs[i] = int(233 + 55 * sinf(.34f * t) + x * scale);
      ys[i] = int(233 + 53 * cosf(.27f * t) + (c * y - s * z) * scale);
      float pulse = .5f + .5f * cosf(5 * a - 2 * t);
      float f = (.72f + .28f * depth) * (.55f + .45f * pulse);
      auto color = rgb(int(f * (85 + 80 * sinf(a + t))),
                       int(f * (118 + 90 * cosf(a + t))), int(f * 205));
      dab(frame, dirty, xs[i], ys[i], depth > .3f ? 3 : 2, color);
    }
  }
};
