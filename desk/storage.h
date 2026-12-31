#pragma once

namespace deskStorage {
enum Mode { Missing, Locked, Encrypted, Plaintext };

// A locked HMAC_UP key can belong to another application. Only try key 0
// implicitly when authenticating an existing first-generation Desk record.
template <class Protected>
int selectKey(int configured, bool sealed, Protected usable) {
  int slot = configured == -1 && sealed ? 0 : configured;
  return slot >= 0 && slot < 6 && usable(slot) ? slot : -1;
}

inline Mode mode(bool mounted, int slot, bool sealed, bool authenticated) {
  if (!mounted)
    return Missing;
  if (sealed && (slot < 0 || !authenticated))
    return Locked;
  return slot >= 0 ? Encrypted : Plaintext;
}

inline bool allowPairing(Mode m, bool consent) {
  return m == Encrypted || (m == Plaintext && consent);
}
} // namespace deskStorage
