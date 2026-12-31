#include "motion.h"
#include <cassert>
#include <vector>
int main() {
  assert(probeGesture('n') == Next && probeGesture('p') == Prev);
  assert(probeGesture('u') == Up && probeGesture('d') == Down);
  assert(probeGesture(-1) == None && probeGesture('w') == None);
  SwitchProbe probe;
  assert(!probe.finishFrame(1000, 2000));
  probe.begin(Next, 1000);
  for (int i = 0; i < 20; ++i)
    assert(!probe.finishFrame(1000 + i * 16667, 11000 + i * 16667));
  assert(probe.finishFrame(1000 + 20 * 16667, 350000));
  assert(probe.elapsed == 333340 && probe.work.count == 20);
  assert(probe.work.peak == 10000 && !probe.finishFrame(360000, 370000));
  Touch t;
  assert(t.sample(true, 300, 120, 0) == None);
  assert(t.sample(true, 170, 123, 30) == None);
  assert(t.sample(false, 0, 0, 60) == Next);
  assert(t.sample(false, 0, 0, 70) == None);
  t.sample(true, 100, 150, 80);
  t.sample(true, 111, 290, 100);
  assert(t.sample(false, 0, 0, 120) == Down);
  t.sample(true, 160, 100, 200);
  assert(t.sample(false, 0, 0, 230) == Tap);
  t.sample(true, 233, 233, 300);
  assert(t.sample(false, 0, 0, 1800) == Hold);
  assert(idleMode(59999) == Active && idleMode(60000) == Dream &&
         idleMode(600000) == Blank);
  assert(idleMode(uint32_t(10u - 0xfffffff0u)) == Active);
  std::vector<uint16_t> buf(466 * 466, 123), a(240 * 280, 123),
      b(240 * 280, 321);
  Dirty dirty;
  for (bool vertical : {false, true})
    for (int sign : {-1, 1}) {
      Lens lens;
      lens.begin(vertical, sign);
      for (int k = 0; k <= 20; k++) {
        lens.draw(buf.data(), a.data(), b.data(), k / 20.f, dirty);
        for (int y = 0; y < 280; y++)
          for (int x = 0; x < 240; x++) {
            int r = (x - 120) * (x - 120) + (y - 153) * (y - 153);
            auto v = buf[(y + 80) * 466 + x + 113];
            if (k == 0 || r >= 166 * 166)
              assert(v == 123);
            if (k == 20 && r < 166 * 166)
              assert(v == 321);
          }
      }
      std::fill(buf.begin(), buf.end(), 123);
    }
  std::fill(buf.begin(), buf.end(), 0);
  Dreamer dream;
  dream.draw(buf.data(), dirty, 100);
  auto first = buf;
  dream.draw(buf.data(), dirty, 6000);
  assert(first != buf && std::count(buf.begin(), buf.end(), 0) > 200000);
  std::vector<uint16_t> clean(buf.size());
  Dreamer fresh;
  fresh.draw(clean.data(), dirty, 6000);
  assert(clean == buf);
}
