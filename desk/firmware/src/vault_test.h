#pragma once
#include "vault.h"

namespace vault {
// No actual pairing data or persistent root key is used by this test.
inline bool selfTest() {
  const char fixture[] = "disposable test reading";
  char decoded[sizeof fixture]{};
  uint8_t testKey[32]{};
  Record<sizeof fixture> a{}, b{};
  if (!seal(testKey, fixture, a) || !seal(testKey, fixture, b) ||
      !memcmp(a.nonce, b.nonce, sizeof a.nonce) ||
      !memcmp(a.data, fixture, sizeof fixture) ||
      !storage.putBytes("probe", &a, sizeof a) ||
      storage.getBytes("probe", &b, sizeof b) != sizeof b ||
      !storage.remove("probe") || !open(testKey, b, decoded) ||
      memcmp(decoded, fixture, sizeof fixture))
    return false;
  b.data[0] ^= 1;
  if (open(testKey, b, decoded))
    return false;
  b.data[0] ^= 1;
  b.tag[0] ^= 1;
  if (open(testKey, b, decoded))
    return false;
  b.tag[0] ^= 1;
  testKey[0] = 1;
  return !open(testKey, b, decoded);
}
} // namespace vault
