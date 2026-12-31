#pragma once
#include "feed.h"
#include "motion.h"
#include <cmath>

struct Glyph {
  uint32_t offset;
  int8_t left, top;
  uint8_t w, h, advance, reserved[3];
};
static_assert(sizeof(Glyph) == 12);
constexpr uint16_t color(unsigned c) {
  return ((c >> 8) & 0xf800) | ((c >> 5) & 0x7e0) | ((c >> 3) & 31);
}
inline uint16_t mix565(uint16_t a, uint16_t b, int t) {
  int u = 15 - t;
  return (((a & 0xf800) * u + (b & 0xf800) * t) / 15 & 0xf800) |
         (((a & 31) * u + (b & 31) * t) / 15) |
         (((a & 0x7e0) * u + (b & 0x7e0) * t) / 15 & 0x7e0);
}
constexpr uint16_t bg = color(0x100f16), milk = color(0xfff7ea),
                   muted = color(0xbcb8ca);
constexpr uint16_t tones[] = {color(0xff996f), color(0x70efd3), color(0xc8afff),
                              color(0xff9fca), color(0xe4f782)};
struct Scene {
  Feed feed;
  uint16_t *frame = nullptr;
  const uint8_t *atlas = nullptr;
  Dirty dirty;
  Dreamer dream;
  uint32_t started = 0, partyStart = 0;
  bool vertical = false, party = false, initial = true, offline = false;
  int dir = 1;
  Reading before{};
  int lastValue = -99, lastHead = -1, lastTail = -1, lastDot = -1,
      lastIndex = -1;
  // Cache a typeset number once per gesture. Only the moving fold needs
  // uploading.
  static constexpr int W = 250, H = 120, X = 108, Y = 125;
  uint16_t digitsCache[W * H];
  bool composing = false;
  int fold = 0;
  int beforeIndex = 0;
  float from = 0;
  struct Tick {
    unsigned first = 0;
    int height = -1, shade = -1;
  };
  Tick ticks[101];
  struct Radial {
    uint32_t at;
    int16_t depth;
    uint8_t cross, which;
  };
  std::vector<Radial> pixels;
  struct Saved {
    uint32_t at;
    uint16_t value;
  };
  Saved undo[3200];
  int saved = 0;
  const Glyph &glyph(int slot, char c) const {
    return reinterpret_cast<const Glyph *>(
        atlas)[96 * slot + ((c >= 32 && c < 127) ? c - 32 : 0)];
  }
  int width(int slot, const char *s, int gap = 0) const {
    int w = 0;
    for (; *s; s++)
      w += glyph(slot, *s).advance + gap;
    return w - gap;
  }
  void rect(int x, int y, int w, int h, uint16_t c) {
    for (int j = y; j < y + h; j++)
      std::fill_n(frame + j * 466 + x, w, c);
    for (int j = y / 16; j <= (y + h - 1) / 16; j++)
      for (int i = x / 16; i <= (x + w - 1) / 16; i++)
        dirty.mark(i * 16, j * 16);
  }
  void pixel(int x, int y, uint16_t c) {
    if (unsigned(x) >= 466 || unsigned(y) >= 466)
      return;
    frame[y * 466 + x] = c;
    dirty.mark(x, y);
  }
  void circle(int x, int y, int r, uint16_t c) {
    for (int j = -r; j <= r; j++)
      for (int i = -r; i <= r; i++) {
        int v = r * r - i * i - j * j;
        if (v >= 0)
          pixel(x + i, y + j, c);
        else if (v > -2 * r)
          pixel(x + i, y + j, mix565(bg, c, 15 + v * 15 / (2 * r)));
      }
  }
  void text(int slot, const char *s, int cx, int baseline, uint16_t c,
            int gap = 0, uint16_t paper = bg) {
    int x = cx - width(slot, s, gap) / 2;
    uint16_t lut[16];
    for (int i = 0; i < 16; i++)
      lut[i] = mix565(paper, c, i);
    for (; *s; s++) {
      auto &g = glyph(slot, *s);
      auto src = atlas + g.offset;
      for (int j = 0; j < g.h; j++) {
        int y = baseline + g.top + j;
        int left = x + g.left;
        if (composing &&
            (y < Y || y >= Y + H || left < X || left + g.w > X + W)) {
          src += g.w;
          continue;
        }
        auto dest = composing ? digitsCache + ((y - Y) * W + left - X)
                              : frame + 466 * y + left;
        for (int i = 0; i < g.w; i++) {
          auto a = *src++;
          if (a)
            dest[i] = lut[a];
        }
      }
      x += g.advance + gap;
    }
  }
  void fit(const char *s, char *target, int maxWidth, int slot) {
    snprintf(target, 24, "%.20s", s);
    int n = strlen(target);
    if (width(slot, target) > maxWidth) {
      do {
        n--;
        target[n] = 0;
      } while (n && width(slot, target) + width(slot, "..") > maxWidth);
      strcat(target, "..");
    }
  }
  int tone(const Reading &r) const {
    if (!strcmp(r.name, "Claude"))
      return 0;
    if (!strcmp(r.name, "Codex") || !strcmp(r.name, "ChatGPT"))
      return 1;
    if (!strcmp(r.name, "Copilot"))
      return 2;
    return (r.key[0] + r.key[1]) % 5;
  }
  void head(const Reading &r, int dx) {
    rect(144, 75, 181, 37, bg);
    char name[24];
    fit(r.name, name, 104, 0);
    int mid = 233 + dx, x = mid - width(0, name) / 2 - 12;
    auto c = tones[tone(r)];
    int count = 8 + tone(r) * 2;
    for (int i = 0; i < count; i++) {
      float a = 6.283185f * i / count + .035f * dx;
      circle(x + std::lround(10 * cosf(a)), 92 + std::lround(10 * sinf(a)), 5,
             c);
    }
    circle(x, 92, 10, c);
    circle(x, 92, 4, bg);
    text(0, name, mid + 20, 101, milk);
  }
  void number(const Reading &r, int dx, int dy, uint16_t c) {
    std::fill_n(digitsCache, W * H, bg);
    char digits[12];
    if (r.pct == -2) {
      text(3, "--", 233, 200, c);
      text(2, "UNLIMITED", 233, 239, milk, 2);
      return;
    }
    if (r.pct < 0)
      strcpy(digits, "--");
    else
      snprintf(digits, sizeof digits, "%d", r.pct);
    int slot = r.pct >= 100 ? 5 : 4;
    int w = width(slot, digits, -2);
    int mid = 233 + dx - (r.pct >= 0 ? 25 : 0);
    text(slot, digits, mid, (slot == 4 ? 239 : 229) + dy, milk, -2);
    if (r.pct >= 0) {
      int x = mid + w / 2 + 27;
      text(3, "%", x, 184 + dy, c);
      text(2, "LEFT", x, 213 + dy, c);
    }
  }
  int digitTheme = -1;
  // The number wipe keeps pixels from both providers. Recolour the exposed
  // accent glyphs without restarting the wipe or touching the white digits.
  void retint(int theme) {
    uint16_t old[16], next[16];
    for (int i = 1; i < 16; ++i) {
      old[i] = mix565(bg, tones[digitTheme], i);
      next[i] = mix565(bg, tones[theme], i);
    }
    int left = before.pct == -2 || feed.current().pct == -2 ? X : 228;
    for (int y = Y + 10; y < Y + H; ++y)
      for (int x = left; x < X + W; ++x) {
        auto &c = frame[y * 466 + x];
        if (c == bg || c == milk)
          continue;
        for (int i = 15; i > 0; --i)
          if (c == old[i]) {
            pixel(x, y, next[i]);
            break;
          }
      }
  }
  void reveal(const Reading &r, float t, int theme) {
    if (digitTheme >= 0 && digitTheme != theme && t < 1) {
      retint(theme);
      // Spend the handoff frame on the new palette. The wipe catches up
      // from its previous position on the next time-based sample.
      if (!vertical && lastIndex == -2) {
        digitTheme = theme;
        lastValue = -99;
        return;
      }
    }
    if (lastValue != r.pct || digitTheme != theme) {
      digitTheme = theme;
      composing = true;
      number(r, 0, 0, tones[theme]);
      composing = false;
      lastValue = r.pct;
    }
    int length = vertical ? H : W;
    int pos = int((length + 48) * t);
    if (pos == fold)
      return;
    for (int y = 0; y < H; y++) {
      int l = 0, h = W;
      if (!vertical) {
        int lag = (y - H / 2) * (y - H / 2) / 180;
        l = std::max(0, fold - 22 - lag);
        h = std::min(W, pos - lag);
        if (h <= l)
          continue;
        if (dir > 0) {
          int tmp = W - l;
          l = W - h;
          h = tmp;
        }
      } else {
        int u = dir > 0 ? H - 1 - y : y;
        if (u < fold - 46 || u >= pos)
          continue;
      }
      auto dst = frame + (Y + y) * 466 + X;
      int first = W, last = -1;
      for (int x = l; x < h; x++) {
        int cross = vertical ? x : y;
        int lag =
            vertical ? cross / 11 : (cross - H / 2) * (cross - H / 2) / 180;
        int u =
            vertical ? (dir > 0 ? H - 1 - y : y) : (dir > 0 ? W - 1 - x : x);
        int d = pos - lag - u;
        if (d <= 0)
          continue;
        int shift = d >= 22 ? 0 : dir * (22 - d) / 2;
        uint16_t c = vertical
                         ? digitsCache[std::clamp(y + shift, 0, H - 1) * W + x]
                         : digitsCache[y * W + std::clamp(x + shift, 0, W - 1)];
        if (d < 7)
          c = bg;
        else if (d < 15 && c != bg)
          c = mix565(bg, c, (d - 7) * 2);
        if (c != dst[x]) {
          dst[x] = c;
          first = std::min(x, first);
          last = x;
        }
      }
      if (last >= 0)
        for (int j = (X + first) / 16; j <= (X + last) / 16; j++)
          dirty.mark(j * 16, Y + y);
    }
    fold = pos;
  }
  int pillWidth = 0;
  void tail(const Reading &r, int dy) {
    char label[24];
    fit(r.label, label, 160, 0);
    int w = width(0, label) + 38;
    int half = std::max(w, pillWidth) / 2 + 1;
    rect(233 - half, 264, 2 * half + 1, 57, bg);
    pillWidth = w;
    auto c = tones[tone(r)];
    int y = 292 + dy;
    circle(233 - w / 2 + 21, y, 21, c);
    circle(233 + w / 2 - 21, y, 21, c);
    rect(233 - w / 2 + 21, y - 21, w - 42, 43, c);
    text(0, label, 233, y + 9, bg, 0, c);
  }
  void footer(const Reading &r) {
    rect(144, 323, 196, 29, bg);
    char label[24];
    fit(offline ? "Hub offline" : r.footer + (r.footer[0] == '~'), label, 172,
        1);
    text(1, label, 233, 345, muted);
    lastDot = -1;
  }
  void pages(int selected, int theme) {
    rect(156, 403, 155, 13, bg);
    int count = 0, current = 0;
    for (int i = 0; i < feed.size; i++) {
      if (i == 0 || !Feed::same(feed.rows[i], feed.rows[i - 1]))
        count++;
      if (i == selected)
        current = count - 1;
    }
    int base = std::clamp(current - 3, 0, std::max(0, count - 7));
    int n = std::min(count, 7);
    for (int i = 0; i < n; i++) {
      int x = 233 + (i * 2 - n + 1) * 11;
      if (i + base == current) {
        auto c = tones[theme];
        circle(x - 5, 409, 4, c);
        circle(x + 5, 409, 4, c);
        rect(x - 5, 405, 10, 9, c);
      } else
        circle(x, 409, 3, color(0x595461));
    }
  }
  void gauge(int fill, int theme) {
    for (int i = 0; i < 100; i++) {
      Tick &p = ticks[i];
      constexpr int height = 21;
      int shade = i < fill ? theme * 16 + i / 10 : 100;
      if (p.height == height && p.shade == shade)
        continue;
      auto c = i < fill ? mix565(tones[theme], milk, shade % 16) : color(0x36333f);
      p.height = height;
      p.shade = shade;
      for (unsigned j = p.first; j < ticks[i + 1].first; j++) {
        auto point = pixels[j];
        int delta =
            std::max({0, -int(point.depth), int(point.depth) - height * 4});
        int ds = point.cross * point.cross + delta * delta;
        uint16_t value = ds <= 169   ? c
                         : ds >= 289 ? bg
                                     : mix565(bg, c, (289 - ds) / 8);
        if (frame[point.at] != value) {
          frame[point.at] = value;
          dirty.mark(point.at % 466, point.at / 466);
        }
      }
    }
  }
  void clearParty() {
    while (saved) {
      auto p = undo[--saved];
      frame[p.at] = p.value;
      dirty.mark(p.at % 466, p.at / 466);
    }
  }
  void confetti(uint32_t now) {
    float t = float(now - partyStart) / 1000;
    if (t > 1.65f) {
      party = false;
      footer(feed.current());
      return;
    }
    for (int i = 0; i < 46; i++) {
      float u = t - .30f - .026f * (i % 7);
      if (u < 0)
        continue;
      float a = i * 2.39996f + u * (3 + i % 9);
      float x = 233 + ((i % 2) ? 1 : -1) * (110 + u * ((i * 47) % 300 - 190));
      float y = 306 - u * (510 + (i * 83) % 325) + 580 * u * u;
      float c = cosf(a), s = sinf(a);
      int len = 2 + int(4 * std::abs(cosf(1.7f * a)));
      for (int j = -len; j <= len; j++)
        for (int k = -1; k <= 1; k++) {
          int px = int(x + j * c - k * s), py = int(y + j * s + k * c);
          if (unsigned(px) >= 466 || unsigned(py) >= 466)
            continue;
          int offset = py * 466 + px;
          undo[saved++] = {uint32_t(offset), frame[offset]};
          pixel(px, py, i % 6 == 5 ? milk : tones[i % 5]);
        }
    }
  }
  void init(uint16_t *out, const uint16_t *assets) {
    frame = out;
    atlas = reinterpret_cast<const uint8_t *>(assets);
    pixels.reserve(45000);
    for (int y = 0; y < 466; y++)
      for (int x = 0; x < 466; x++) {
        float dx = x - 232.5f, dy = y - 232.5f;
        float radius = std::hypot(dx, dy);
        if (radius < 182 || radius > 222)
          continue;
        float angle = std::atan2(-dx, dy) * 57.29578f - 30;
        if (angle < 0)
          angle += 360;
        int i = int(angle / 3);
        if (i >= 100)
          continue;
        float a = (angle - i * 3 - 1.5f) * .017453293f;
        int cross = std::lround(4 * radius * std::abs(std::sin(a)));
        if (cross > 17)
          continue;
        pixels.push_back({uint32_t(y * 466 + x),
                          int16_t(std::lround(4 * (217 - radius))),
                          uint8_t(cross), uint8_t(i)});
        ticks[i + 1].first++;
      }
    std::sort(pixels.begin(), pixels.end(),
              [](auto a, auto b) { return a.which < b.which; });
    for (int i = 1; i <= 100; i++)
      ticks[i].first += ticks[i - 1].first;
    restore();
  }
  void restore() {
    fold = 0;
    saved = 0;
    std::fill_n(frame, 466 * 466, bg);
    dirty.all();
    initial = true;
    for (auto &p : ticks)
      p.height = -1;
    lastIndex = lastHead = lastTail = lastValue = -99;
  }
  void demoReset(uint32_t now) {
    auto prior = feed.current();
    feed.rows[feed.index].pct = 100;
    update(prior, now, true);
  }
  void start(Gesture g, uint32_t now) {
    auto prior = feed.current();

    bool axis = g != Next && g != Prev;
    int direction = g == Prev || g == Down ? -1 : 1;
    int previousIndex = feed.index;
    if (axis)
      feed.press(direction);
    else
      feed.turn(direction);
    if (!strcmp(prior.key, feed.current().key))
      return;
    before = prior;
    from = std::max(0, prior.pct);
    vertical = axis;
    dir = direction;
    beforeIndex = previousIndex;
    if (lastIndex == -2)
      lastIndex = -99;
    fold = 0;
    lastValue = -99;
    initial = false;
    started = now;
    party = false;
  }
  void update(Reading prior, uint32_t now, bool celebrate) {
    fold = 0;
    beforeIndex = feed.index;
    before = prior;
    from = std::max(0, prior.pct);
    initial = !celebrate;
    started = now;
    vertical = true;
    dir = 1;
    party = celebrate;
    if (party)
      partyStart = now;
    lastIndex = lastHead = lastTail = lastValue = -99;
  }
  bool accept(const char *body, uint32_t now) {
    Reading prior = feed.current();
    int priorSize = feed.size, priorIndex = feed.index;
    if (!feed.apply(body))
      return false;
    auto &r = feed.current();
    bool reset = r.celebrate && !strcmp(prior.key, r.key) &&
                 r.pct > prior.pct && prior.pct >= 0;
    bool same = !strcmp(prior.key, r.key) && prior.pct == r.pct &&
                !strcmp(prior.name, r.name) && !strcmp(prior.label, r.label);
    if (!same)
      update(prior, now, reset);
    else if (offline || strcmp(prior.footer, r.footer) ||
             priorSize != feed.size || priorIndex != feed.index)
      lastIndex = -99;
    offline = false;
    return true;
  }
  void paint(uint32_t now) {
    clearParty();
    float t = initial
                  ? 1.f
                  : std::min(1.f, (now - started) / (party ? 650.f : 312.f));
    auto &r = feed.current();
    float ease = t * t * (3 - 2 * t);
    int fill = r.pct < 0 ? 0 : std::lround(from + (r.pct - from) * ease);
    int shift = std::lround(
        (t < .42f ? -t / .42f : std::cos((t - .42f) * 7.4f) * (1 - t) / .58f) *
        dir * 9);
    bool incoming = t >= .42f;
    Reading shown = incoming ? r : before;
    if (party)
      strcpy(shown.footer, "Quota reset!");
    int hx = vertical ? 0 : shift;
    int vy = vertical ? shift * 2 / 3 : 0;
    int target = incoming ? feed.index : -2;
    if (lastHead != hx || lastIndex == -99 ||
        (!vertical && lastIndex != target))
      head(shown, hx);
    reveal(r, party ? std::min(t * 2.6f, 1.f) : ease, tone(shown));
    if (lastTail != vy || lastIndex != target)
      tail(shown, vy);
    if (lastIndex != target) {
      footer(shown);
      if ((!vertical && incoming) || lastIndex == -99)
        pages(incoming ? feed.index : beforeIndex, tone(shown));
    }
    lastIndex = target;
    lastHead = hx;
    lastTail = vy;
    if (!offline && shown.footer[0] == '~') {
      int i = (now / 180) % 3;
      if (i != lastDot) {
        for (int j = 0; j < 3; j++)
          circle(326 + 5 * j, 341, 1, i == j ? milk : color(0x504958));
        lastDot = i;
      }
    }
    if (!vertical && t < 1) {
      // Return the outgoing arc to its origin, then extend the incoming
      // arc. Only the leading edge changes on the palette switch frame.
      float u = incoming ? (t - .42f) / .58f : (.42f - t) / .42f;
      fill = std::lround(std::max(0, shown.pct) * u);
    }
    gauge(fill, tone(shown));
    if (party)
      confetti(now);
  }
};
