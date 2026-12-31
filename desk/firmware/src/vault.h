#pragma once
#include <Arduino.h>
#include <Preferences.h>
#include <esp_efuse.h>
#include "../../storage.h"
#include <esp_hmac.h>
#include <mbedtls/gcm.h>
#include <mbedtls/platform_util.h>

namespace vault {
inline Preferences storage;
inline bool mounted = false;
inline constexpr char domain[] = "Headroom Desk credentials v1";
#ifndef DESK_KEY_SLOT
#define DESK_KEY_SLOT -1
#endif
static_assert(DESK_KEY_SLOT >= -1 && DESK_KEY_SLOT <= 5, "Invalid Desk key slot");
inline int slot = -1;
inline deskStorage::Mode policy = deskStorage::Missing;
inline bool usable(int n) {
  auto block = static_cast<esp_efuse_block_t>(EFUSE_BLK_KEY0 + n);
  return esp_efuse_get_key_purpose(block) == ESP_EFUSE_KEY_PURPOSE_HMAC_UP &&
         esp_efuse_get_key_dis_read(block) && esp_efuse_get_key_dis_write(block) &&
         esp_efuse_get_keypurpose_dis_write(block);
}
inline bool ready() { return policy == deskStorage::Encrypted; }
inline const char *status() {
  switch (policy) {
  case deskStorage::Encrypted: return "encrypted";
  case deskStorage::Plaintext: return "plaintext";
  case deskStorage::Locked: return "locked";
  default: return "missing";
  }
}
template <size_t N> struct Record {
  uint8_t nonce[12], data[N], tag[16];
};
struct Gcm {
  mbedtls_gcm_context ctx;
  Gcm() { mbedtls_gcm_init(&ctx); }
  ~Gcm() { mbedtls_gcm_free(&ctx); }
  bool init(const uint8_t *key) {
    return mbedtls_gcm_setkey(&ctx, MBEDTLS_CIPHER_ID_AES, key, 256) == 0;
  }
};
template <class T>
bool seal(const uint8_t *key, const T &value, Record<sizeof(T)> &record) {
  Gcm cipher;
  // Writes run after Wi-Fi starts, with hardware RNG entropy available.
  esp_fill_random(record.nonce, sizeof record.nonce);
  return cipher.init(key) &&
         mbedtls_gcm_crypt_and_tag(
             &cipher.ctx, MBEDTLS_GCM_ENCRYPT, sizeof(T), record.nonce,
             sizeof record.nonce, reinterpret_cast<const uint8_t *>(domain),
             sizeof domain, reinterpret_cast<const uint8_t *>(&value),
             record.data, sizeof record.tag, record.tag) == 0;
}
template <class T>
bool open(const uint8_t *key, const Record<sizeof(T)> &record, T &out) {
  Gcm cipher;
  return cipher.init(key) &&
         mbedtls_gcm_auth_decrypt(
             &cipher.ctx, sizeof(T), record.nonce, sizeof record.nonce,
             reinterpret_cast<const uint8_t *>(domain), sizeof domain,
             record.tag, sizeof record.tag, record.data,
             reinterpret_cast<uint8_t *>(&out)) == 0;
}
struct Key {
  uint8_t bytes[32]{};
  bool derive() {
    return slot >= 0 &&
           esp_hmac_calculate(static_cast<hmac_key_id_t>(slot), domain,
                              sizeof domain, bytes) == ESP_OK;
  }
  ~Key() { mbedtls_platform_zeroize(bytes, sizeof bytes); }
};
template <class T> bool save(const T &value) {
  if (policy == deskStorage::Plaintext)
    return storage.putBytes("plain-v1", &value, sizeof value) == sizeof value;
  if (!ready())
    return false;
  Key key;
  Record<sizeof(T)> record;
  return key.derive() && seal(key.bytes, value, record) &&
         storage.putBytes("sealed", &record, sizeof record) == sizeof record;
}
template <class T> bool load(T &out) {
  Key key;
  Record<sizeof(T)> record;
  return key.derive() && storage.getBytesLength("sealed") == sizeof record &&
         storage.getBytes("sealed", &record, sizeof record) == sizeof record &&
         open(key.bytes, record, out);
}
template <class T> bool begin(T &out) {
  mounted = storage.begin("headroom", false, "desk_keys");
  if (!mounted)
    return false;
  bool sealed = storage.isKey("sealed");
  slot = deskStorage::selectKey(DESK_KEY_SLOT, sealed, usable);
  bool authenticated = sealed && slot >= 0 && load(out);
  policy = deskStorage::mode(mounted, slot, sealed, authenticated);
  if (!storage.isKey("plain-v1"))
    return authenticated;
  // Never mix protection modes or leave an old plaintext copy on upgrade.
  if (policy != deskStorage::Plaintext) {
    policy = deskStorage::Locked;
    return false;
  }
  return storage.getBytesLength("plain-v1") == sizeof out &&
         storage.getBytes("plain-v1", &out, sizeof out) == sizeof out;
}
inline bool erase() { return mounted && storage.clear(); }
} // namespace vault
