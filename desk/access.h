#pragma once
#include <ArduinoJson.h>
#include <algorithm>
#include <cstdint>
#include <cstring>
#include <strings.h>

namespace accessPolicy {
// Avoid waiting for Wi-Fi beacon intervals during the two LAN TLS handshakes.
template <class Radio> class Handshake {
  Radio &radio;
  decltype(radio.getSleep()) previous;
  bool active = true;

public:
  explicit Handshake(Radio &r) : radio(r), previous(r.getSleep()) {
    radio.setSleep(false);
  }
  void finish() {
    if (active)
      radio.setSleep(previous);
    active = false;
  }
  ~Handshake() { finish(); }
};
inline const char *connectionHeader(bool reuse, const char *path) {
  return reuse && !strcmp(path, "/v1/device") ? "keep-alive" : "close";
}
enum Result { Unavailable, Ok, Removed, Denied, Ended };
constexpr uint32_t remaining(uint32_t start, uint32_t now) {
  return now - start < 1500 ? 1500 - (now - start) : 0;
}
inline unsigned retry(unsigned seconds) {
  return seconds ? std::min(60u, seconds * 2) : 1;
}
struct FragmentedFixture {
  const char *data;
  size_t read(uint8_t *dst, size_t capacity) {
    size_t n = std::min({capacity, size_t(7), strlen(data)});
    memcpy(dst, data, n);
    data += n;
    return n;
  }
};
struct Identity {
  // http_parser can split fields and values at any byte boundary.
  char key[14]{}, id[66]{};
  size_t k = 0, v = 0;
  bool inValue = false, matching = false, found = false, duplicate = false;
  void field(const char *s, size_t n) {
    if (inValue) {
      inValue = false;
      k = 0;
      key[0] = 0;
    }
    n = std::min(n, sizeof(key) - 1 - k);
    memcpy(key + k, s, n);
    k += n;
    key[k] = 0;
  }
  void value(const char *s, size_t n) {
    if (!inValue) {
      inValue = true;
      matching = !strcasecmp(key, "Headroom-Hub");
      if (matching) {
        duplicate = found;
        found = true;
      }
    }
    if (matching) {
      n = std::min(n, sizeof(id) - 1 - v);
      memcpy(id + v, s, n);
      v += n;
      id[v] = 0;
    }
  }
  Result result(const char *expected, int status) const {
    if (!found || duplicate || !*expected || strcmp(id, expected))
      return Unavailable;
    if (status == 401)
      return Removed;
    return status == 200 ? Ok : Unavailable;
  }
};
struct Outside {
  char host[254]{}, clientId[257]{}, clientSecret[513]{};
};
inline bool hostName(const char *s) {
  size_t len = strlen(s);
  const char *suffix = strrchr(s, '.');
  if (len > 253 || !suffix || !strcasecmp(suffix, ".local") ||
      !strcasecmp(suffix, ".localhost") || !isalpha((unsigned char)suffix[1]))
    return false;
  size_t n = 0;
  for (; *s; s++) {
    if (*s == '.') {
      if (!n || s[-1] == '-')
        return false;
      n = 0;
    } else if ((!isalnum((unsigned char)*s) && (*s != '-' || !n)) || ++n > 63)
      return false;
  }
  return n && s[-1] != '-';
}
inline bool visible(const char *s) {
  if (!*s)
    return false;
  for (; *s; s++)
    if (*s < 33 || *s > 126)
      return false;
  return true;
}
inline bool valid(const Outside &o) {
  return hostName(o.host) && visible(o.clientId) && visible(o.clientSecret);
}
template <size_t N> bool copy(char (&dest)[N], JsonVariantConst value) {
  auto str = value.as<JsonString>();
  if (!str || str.size() >= N || strlen(str.c_str()) != str.size())
    return false;
  memcpy(dest, str.c_str(), str.size() + 1);
  return true;
}
inline bool device(const char *json, Outside &out) {
  DynamicJsonDocument doc(4096);
  if (deserializeJson(doc, json) || doc["paired"] != true ||
      doc["readOnly"] != true)
    return false;
  auto o = doc["outside"];
  out = {};
  if (o.isNull())
    return true;
  return copy(out.host, o["host"]) && copy(out.clientId, o["clientId"]) &&
         copy(out.clientSecret, o["clientSecret"]) && valid(out);
}
} // namespace accessPolicy

namespace accessPolicy {
inline bool headers(char *dest, size_t cap, const char *host, uint16_t port,
                    const char *token, const Outside *outside) {
  if (outside &&
      (port != 443 || !valid(*outside) || strcmp(host, outside->host)))
    return false;
  if (!visible(token))
    return false;
  int n = outside ? snprintf(dest, cap,
                             "Authorization: Bearer %s\r\nCF-Access-Client-Id: "
                             "%s\r\nCF-Access-Client-Secret: %s\r\n",
                             token, outside->clientId, outside->clientSecret)
                  : snprintf(dest, cap, "Authorization: Bearer %s\r\n", token);
  return n > 0 && size_t(n) < cap;
}
} // namespace accessPolicy
