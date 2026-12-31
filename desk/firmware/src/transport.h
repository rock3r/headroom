#pragma once
#include <WiFi.h>
#include <esp_crt_bundle.h>
#include <esp_system.h>
#include <lwip/sockets.h>
#include <mbedtls/net_sockets.h>
#include <mbedtls/sha256.h>
#include <mbedtls/ssl.h>

namespace lan {
// Use nonblocking sockets so one unreachable LAN IP cannot consume the entire
// fallback budget. Public DNS lookup is only reached after the LAN attempts.
struct Deadline {
  uint32_t start, budget;
  bool expired() const { return millis() - start >= budget; }
};
struct Transport {
  bool tcpConnected = false;
  mbedtls_net_context net;
  mbedtls_ssl_context ssl;
  mbedtls_ssl_config config;
  Transport() {
    mbedtls_net_init(&net);
    mbedtls_ssl_init(&ssl);
    mbedtls_ssl_config_init(&config);
  }
  ~Transport() {
    mbedtls_net_free(&net);
    mbedtls_ssl_free(&ssl);
    mbedtls_ssl_config_free(&config);
  }
  static bool pending(int n) {
    return n == MBEDTLS_ERR_SSL_WANT_READ || n == MBEDTLS_ERR_SSL_WANT_WRITE;
  }
  bool open(const char *host, uint16_t port, const char *homePin,
            Deadline deadline) {
    IPAddress ip;
    if (homePin) {
      if (!ip.fromString(host))
        return false;
    } else if (!WiFi.hostByName(host, ip))
      return false;
    sockaddr_in target{};
    target.sin_family = AF_INET;
    target.sin_addr.s_addr = uint32_t(ip);
    target.sin_port = htons(port);
    net.fd = socket(AF_INET, SOCK_STREAM, IPPROTO_TCP);
    if (net.fd < 0 || mbedtls_net_set_nonblock(&net))
      return false;
    if (connect(net.fd, reinterpret_cast<sockaddr *>(&target), sizeof target) <
        0) {
      if (errno != EINPROGRESS)
        return false;
      int ready = 0;
      while (!deadline.expired()) {
        fd_set w;
        FD_ZERO(&w);
        FD_SET(net.fd, &w);
        timeval tv{0, 5000};
        ready = select(net.fd + 1, nullptr, &w, nullptr, &tv);
        if (ready)
          break;
      }
      int error = 0;
      socklen_t size = sizeof error;
      if (ready <= 0 ||
          getsockopt(net.fd, SOL_SOCKET, SO_ERROR, &error, &size) || error)
        return false;
    }
    tcpConnected = true;
    if (mbedtls_ssl_config_defaults(&config, MBEDTLS_SSL_IS_CLIENT,
                                    MBEDTLS_SSL_TRANSPORT_STREAM,
                                    MBEDTLS_SSL_PRESET_DEFAULT))
      return false;
    mbedtls_ssl_conf_rng(
        &config,
        [](void *, unsigned char *dst, size_t n) {
          esp_fill_random(dst, n);
          return 0;
        },
        nullptr);
    // LAN identity is the exact pairing certificate, checked before any writes.
    if (homePin)
      mbedtls_ssl_conf_authmode(&config, MBEDTLS_SSL_VERIFY_NONE);
    else {
      mbedtls_ssl_conf_authmode(&config, MBEDTLS_SSL_VERIFY_REQUIRED);
      if (esp_crt_bundle_attach(&config) != ESP_OK)
        return false;
    }
    if (mbedtls_ssl_setup(&ssl, &config))
      return false;
    // This sets both SNI and the expected certificate name.
    if (!homePin && mbedtls_ssl_set_hostname(&ssl, host))
      return false;
    mbedtls_ssl_set_bio(&ssl, &net, mbedtls_net_send, mbedtls_net_recv,
                        nullptr);
    for (;;) {
      if (deadline.expired())
        return false;
      int rc = mbedtls_ssl_handshake(&ssl);
      if (!rc)
        break;
      if (!pending(rc))
        return false;
      delay(1);
    }
    if (!homePin)
      return mbedtls_ssl_get_verify_result(&ssl) == 0;
    auto *cert = mbedtls_ssl_get_peer_cert(&ssl);
    uint8_t digest[32];
    if (!cert || mbedtls_sha256_ret(cert->raw.p, cert->raw.len, digest, 0))
      return false;
    const char *hex = "0123456789abcdef";
    for (unsigned i = 0; i < 32; ++i)
      if (homePin[2 * i] != hex[digest[i] >> 4] ||
          homePin[2 * i + 1] != hex[digest[i] & 15])
        return false;
    return true;
  }
  bool sendAll(const char *s, Deadline deadline) {
    size_t left = strlen(s);
    while (left) {
      if (deadline.expired())
        return false;
      int n = mbedtls_ssl_write(
          &ssl, reinterpret_cast<const unsigned char *>(s), left);
      if (pending(n)) {
        delay(2);
        continue;
      }
      if (n <= 0)
        return false;
      s += n;
      left -= n;
    }
    return true;
  }
  int read(uint8_t *dst, size_t len) {
    int n = mbedtls_ssl_read(&ssl, dst, len);
    if (pending(n))
      return -1;
    return n > 0 ? n : 0;
  }
};
} // namespace lan
