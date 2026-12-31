#include "storage.h"
#include <cassert>

int main() {
  using namespace deskStorage;
  for (int slot = 0; slot < 6; ++slot) {
    for (unsigned used = 0; used < 64; ++used) {
      auto protectedSlot = [=](int n) { return n == slot && (used & (1u << n)); };
      int expected = used & (1u << slot) ? slot : -1;
      assert(selectKey(slot, false, protectedSlot) == expected);
      assert(selectKey(-1, false, protectedSlot) == -1);
      assert(selectKey(-1, true, protectedSlot) == (slot == 0 ? expected : -1));
    }
  }
  assert(mode(false, -1, false, false) == Missing);
  assert(mode(true, -1, true, false) == Locked);
  assert(mode(true, 5, true, false) == Locked);
  assert(mode(true, 5, true, true) == Encrypted);
  assert(mode(true, 3, false, false) == Encrypted);
  assert(mode(true, -1, false, false) == Plaintext);
  assert(!allowPairing(Plaintext, false));
  assert(allowPairing(Plaintext, true));
  assert(!allowPairing(Locked, true) && !allowPairing(Missing, true));
  assert(allowPairing(Encrypted, false));
}
