#include "feed.h"
#include <cassert>
int main() {
  Feed f;
  assert(f.current().pct == 72);
  assert(!f.apply("bad"));
  assert(f.apply("1234567801234567|Claude|Weekly|43|3d "
                 "5h|0;abcdabcd00000001|Codex|Session|98|2h|0"));
  assert(f.current().pct == 43);
  f.turn(1);
  assert(f.current().pct == 98);
  assert(!f.apply("1234567801234567|Ignore|Week|120|bad|0"));
  assert(f.current().pct == 98);
  assert(f.apply("abcdabcd00000001|Codex|Session|100|5h|1"));
  assert(f.current().celebrate && f.current().pct == 100);
}
