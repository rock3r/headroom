#pragma once
#include "../../access.h"
#include "../../hub.h"
#include "transport.h"
#include "vault_test.h"
#include <Preferences.h>
#include <WiFi.h>
#include <atomic>
#include <ctime>
#include <esp_sntp.h>
#include <http_parser.h>

namespace lan {
using namespace accessPolicy;
inline std::atomic<bool> synced{false};
struct Home {
  char host[16];
  uint16_t port;
};
struct Config {
  char ssid[33], password[64], id[65], pin[65], token[65];
  Home homes[8];
  unsigned count;
  Outside outside;
};
struct Command {
  char data[1024];
};
struct Snapshot {
  char data[4608];
};
inline QueueHandle_t commands, snapshots;
inline bool configured = false;
inline Config saved{};

inline bool hex(const char *s, size_t n) {
  return s && strlen(s) == n && strspn(s, "0123456789abcdef") == n;
}
template <size_t N> bool terminated(const char (&value)[N]) {
  return memchr(value, 0, N) != nullptr;
}
inline bool valid(const Config &c) {
  if (!terminated(c.id) || !terminated(c.ssid) || !terminated(c.password) ||
      !terminated(c.pin) || !terminated(c.token) || !terminated(c.outside.host) ||
      !terminated(c.outside.clientId) || !terminated(c.outside.clientSecret))
    return false;
  if (!c.count || c.count > 8 || !*c.id || !*c.ssid || strlen(c.password) < 8 ||
      !hex(c.pin, 64))
    return false;
  for (unsigned i = 0; i < c.count; i++) {
    IPAddress ip;
    if (!c.homes[i].port || !ip.fromString(c.homes[i].host) || ip[0] == 127 ||
        ip[0] == 0 || ip[0] >= 224)
      return false;
  }
  return !*c.outside.host || accessPolicy::valid(c.outside);
}
inline int input(char c) {
  static Command command{};
  static int pos = -1;
  if (pos < 0) {
    if (c != '!')
      return c;
    pos = 0;
  } else if (c == '\n') {
    if (pos < int(sizeof command.data)) {
      command.data[pos] = 0;
      if (!xQueueSend(commands, &command, 0))
        Serial.println("Desk setup busy");
    }
    memset(&command, 0, sizeof command);
    pos = -1;
  } else if (pos < int(sizeof command.data))
    command.data[pos++] = c;
  return -1;
}

struct Client {
  Config cfg{};
  HubState hub;
  Snapshot message;
  char *buf = (char *)ps_malloc(131072);
  size_t length = 0;
  bool streaming = false, done = false, seen = false;
  bool testing = false;
  bool remote = false;
  void publish() {
    if (testing)
      return;
    time_t now = time(nullptr);
    strlcpy(message.data,
            hub.render(now > 1600000000 ? int64_t(now) * 1000 : 0),
            sizeof message.data);
    xQueueOverwrite(snapshots, &message);
  }
  // Ktor sends one data line per LiveState, plus comment heartbeats.
  bool consume(const char *s, size_t n) {
    while (n--) {
      char c = *s++;
      if (streaming && c == '\n') {
        buf[length] = 0;
        if (!strncmp(buf, "data:", 5)) {
          if (hub.update(buf + 5) ||
              (hub.number >= 0 && hub.doc["number"].is<int64_t>() &&
               hub.doc["number"].as<int64_t>() == hub.number)) {
            if (!seen && !testing)
              Serial.println(remote ? "Desk Hub outside" : "Desk Hub home");
            seen = true;
            publish();
          }
        } else if (seen && buf[0] == ':')
          publish();
        length = 0;
      } else if (length < (streaming ? 131071u : 2047u))
        buf[length++] = c;
      else
        return false;
    }
    return true;
  }
  unsigned httpStatus = 0;
  Identity identity;
  Result status = Unavailable;
  bool accepted = false;
  void reset(bool events) {
    httpStatus = 0;
    identity = {};
    accepted = done = seen = false;
    status = Unavailable;
    streaming = events;
    length = 0;
  }
  Result request(const char *path, Deadline deadline, const Home *home,
                 const char *body = nullptr) {
    Transport socket;
    return sendRequest(socket, path, deadline, home, body, false);
  }
  Result sendRequest(Transport &socket, const char *path, Deadline deadline,
                     const Home *home, const char *body, bool reuse) {
    bool events = !strcmp(path, "/v1/events");
    if (!home && (body || !synced || time(nullptr) < 1600000000 ||
                  !accessPolicy::valid(cfg.outside)))
      return Unavailable;
    reset(events);
    const char *host = home ? home->host : cfg.outside.host;
    uint16_t port = home ? home->port : 443;
    Handshake awake(WiFi);
    if (!(reuse && events) &&
        !socket.open(host, port, home ? cfg.pin : nullptr, deadline))
      return Unavailable;
    char auth[1024]{};
    if (*cfg.token && !headers(auth, sizeof auth, host, port, cfg.token,
                               home ? nullptr : &cfg.outside))
      return Unavailable;
    char content[128]{};
    if (body)
      snprintf(content, sizeof content,
               "Content-Type: application/json\r\nContent-Length: %u\r\n",
               unsigned(strlen(body)));
    int size = snprintf(buf, 2048,
                        "%s %s HTTP/1.1\r\nHost: %s:%u\r\nConnection: "
                        "%s\r\nAccept: %s\r\n%s%s\r\n%s",
                        body ? "POST" : "GET", path, host, port,
                        connectionHeader(reuse, path),
                        events ? "text/event-stream" : "application/json", auth,
                        content, body ? body : "");
    if (size < 0 || size >= 2048 || !socket.sendAll(buf, deadline))
      return Unavailable;
    if (events)
      awake.finish();
    return receive(socket, deadline);
  }
  template <class Stream> Result receive(Stream &socket, Deadline deadline) {
    http_parser parser{};
    http_parser_init(&parser, HTTP_RESPONSE);
    parser.data = this;
    http_parser_settings handlers{};
    handlers.on_header_field = [](http_parser *p, const char *s,
                                  size_t n) -> int {
      static_cast<Client *>(p->data)->identity.field(s, n);
      return 0;
    };
    handlers.on_header_value = [](http_parser *p, const char *s,
                                  size_t n) -> int {
      static_cast<Client *>(p->data)->identity.value(s, n);
      return 0;
    };
    handlers.on_headers_complete = [](http_parser *p) -> int {
      auto &c = *static_cast<Client *>(p->data);
      c.httpStatus = p->status_code;
      c.status = c.identity.result(c.cfg.id, p->status_code);
      c.accepted = c.status == Ok;
      return c.accepted ? 0 : -1;
    };
    handlers.on_body = [](http_parser *p, const char *s, size_t n) -> int {
      auto &c = *static_cast<Client *>(p->data);
      return c.accepted && c.consume(s, n) ? 0 : 1;
    };
    handlers.on_message_complete = [](http_parser *p) -> int {
      static_cast<Client *>(p->data)->done = true;
      http_parser_pause(p, 1);
      return 0;
    };
    uint32_t last = millis();
    char chunk[1024];
    while (!done) {
      if (streaming && uxQueueMessagesWaiting(commands))
        return Ended;
      if (streaming && accepted) {
        if (millis() - last >= 45000)
          break;
      } else if (deadline.expired())
        break;
      int n = socket.read(reinterpret_cast<uint8_t *>(chunk), sizeof chunk);
      if (n < 0) {
        delay(5);
        continue;
      }
      if (!n) {
        http_parser_execute(&parser, &handlers, nullptr, 0);
        break;
      }
      auto parsed = http_parser_execute(&parser, &handlers, chunk, n);
      if (status == Removed)
        return Removed;
      if (!done &&
          (parsed != size_t(n) || HTTP_PARSER_ERRNO(&parser) != HPE_OK))
        break;
      last = millis();
    }
    buf[length] = 0;
    if (!accepted)
      return Unavailable;
    if (streaming)
      return Ended;
    return done ? Ok : Unavailable;
  }
  bool storeConfig() {
    if (!vault::save(cfg))
      return false;
    saved = cfg;
    return true;
  }
  Result checkDevice(const Home *home, Deadline deadline, bool persist,
                     Transport *session = nullptr) {
    auto result = session ? sendRequest(*session, "/v1/device", deadline, home,
                                        nullptr, true)
                          : request("/v1/device", deadline, home);
    if (result != Ok)
      return result;
    Outside fresh{};
    if (!device(buf, fresh))
      return Denied;
    if (home && memcmp(&fresh, &cfg.outside, sizeof fresh)) {
      cfg.outside = fresh;
      if (persist && !storeConfig()) {
        saved.outside = {};
        vault::erase();
        return Denied;
      }
    }
    return Ok;
  }
  Result connectHub() {
    uint32_t start = millis();
    for (unsigned i = 0; i < cfg.count; i++) {
      auto left = remaining(start, millis());
      if (!left)
        break;
      auto *home = &cfg.homes[i];
      remote = false;
      // Scope the pinned socket to this one address and this one attempt.
      Transport session;
      auto result = checkDevice(home, {millis(), left / (cfg.count - i)}, true,
                                &session);
      Serial.printf("Desk LAN address=%u count=%u elapsed=%lu accepted=%d\n",
                    i, cfg.count, millis() - start, result == Ok);
      if (result == Ok) {
        if (!remaining(start, millis()))
          break;
        result = sendRequest(session, "/v1/events", {start, 1500}, home,
                             nullptr, true);
      }
      if (result != Unavailable)
        return result;
    }
    if (!*cfg.outside.host || uxQueueMessagesWaiting(commands))
      return Unavailable;
    for (int i = 0; i < 100 && !synced && !uxQueueMessagesWaiting(commands);
         i++)
      delay(100);
    remote = true;
    auto result = checkDevice(nullptr, {millis(), 12000}, false);
    if (result != Ok)
      return result;
    return request("/v1/events", {millis(), 12000}, nullptr);
  }
  // Unpaired diagnostic. Exercise the same HTTP chunk decoder and SSE path
  // with deliberately fragmented reads, without displaying fixture data.
  bool selfTest() {
    struct Mock {
      const char *data;
      int available() { return std::min(7, int(strlen(data))); }
      bool connected() { return available() != 0; }
      int read(uint8_t *dst, int n) {
        memcpy(dst, data, n);
        data += n;
        return n;
      }
    };
    const char *event =
        R"(ta: {"number":1,"accounts":[{"id":"fixture","providerName":"Codex","isRefreshing":true,"quota":{"windows":[{"id":"w","label":"Week","usedPercent":38}]}}]})"
        "\n\n";
    char wire[512];
    snprintf(wire, sizeof wire,
             "HTTP/1.1 200 OK\r\nTransfer-Encoding: "
             "chunked\r\nHeadroom-Hub: "
             "fixture\r\n\r\n2\r\nda\r\n%x\r\n%s\r\n0\r\n\r\n",
             unsigned(strlen(event)), event);
    Mock mock{wire};
    strcpy(cfg.id, "fixture");
    reset(true);
    testing = true;
    done = seen = false;
    length = 0;
    receive(mock, {millis(), 2000});
    bool ok = done && seen && hub.count == 1 && hub.items[0].r.pct == 62 &&
              hub.items[0].r.footer[0] == '~';
    hub.count = 0;
    hub.number = -1;
    for (auto wire : {"HTTP/1.1 401 Unauthorized\r\n\r\n",
                      "HTTP/1.1 403 Forbidden\r\nHeadroom-Hub: wrong\r\n\r\n",
                      "HTTP/1.1 302 Found\r\nLocation: "
                      "https://elsewhere.example\r\n\r\n"}) {
      Mock rejected{wire};
      reset(false);
      ok &= receive(rejected, {millis(), 2000}) == Unavailable;
    }
    Mock removed{"HTTP/1.1 401 Unauthorized\r\nHeadroom-Hub: fixture\r\n\r\n"};
    reset(false);
    ok &= receive(removed, {millis(), 2000}) == Removed;
    testing = false;
    return ok;
  }
  bool connectWifi(const char *ssid, const char *password) {
    if (WiFi.status() == WL_CONNECTED && WiFi.SSID() == ssid)
      return true;
    WiFi.disconnect();
    WiFi.begin(ssid, password);
    uint32_t start = millis();
    while (WiFi.status() != WL_CONNECTED && millis() - start < 15000 &&
           !uxQueueMessagesWaiting(commands))
      delay(100);
    if (WiFi.status() != WL_CONNECTED)
      return false;
    configTime(0, 0, "pool.ntp.org", "time.cloudflare.com");
    return true;
  }
  char travelSsid[33]{}, travelPassword[64]{};
  bool setup(Command &cmd) {
    DynamicJsonDocument doc(3072);
    if (deserializeJson(doc, cmd.data))
      return false;
    if (doc["forget"] == true) {
      if (!vault::erase())
        return false;
      Serial.println("Desk setup forgotten");
      delay(300);
      ESP.restart();
    }

    if (doc["hotspot"] == true && *saved.token) {
      if (!copy(travelSsid, doc["ssid"]) ||
          !copy(travelPassword, doc["password"]) || !*travelSsid ||
          strlen(travelPassword) < 8)
        return false;
      WiFi.disconnect();
      return true;
    }
    if (doc["home"] == true && *saved.token) {
      memset(travelSsid, 0, sizeof travelSsid);
      memset(travelPassword, 0, sizeof travelPassword);
      WiFi.disconnect();
      return true;
    }
    if (doc["wrongSecret"] == true && *travelSsid && remote && *saved.token &&
        *saved.outside.host && synced) {
      cfg = saved;
      strcpy(cfg.outside.clientSecret, "invalid-test-value");
      auto result = request("/v1/device", {millis(), 12000}, nullptr);
      cfg = saved;
      return result == Unavailable && !accepted &&
             (httpStatus == 302 || httpStatus == 303 || httpStatus == 307 ||
              httpStatus == 308 || httpStatus == 401 || httpStatus == 403);
    }
    if (!deskStorage::allowPairing(vault::policy, doc["allowPlaintext"] == true))
      return false;
    cfg = {};
    if (!copy(cfg.id, doc["id"]) || !copy(cfg.pin, doc["pin"]) ||
        !copy(cfg.ssid, doc["ssid"]) || !copy(cfg.password, doc["password"]))
      return false;
    for (JsonArray pair : doc["homes"].as<JsonArray>()) {
      if (cfg.count >= 8)
        return false;
      auto &endpoint = cfg.homes[cfg.count++];
      if (!copy(endpoint.host, pair[0]))
        return false;
      endpoint.port = pair[1].as<uint16_t>();
    }
    const char *code = doc["code"];
    bool probe = doc["probe"] == true && !*saved.token;
    if (!valid(cfg) || (!probe && !hex(code, 32)))
      return false;
    WiFi.disconnect();
    if (!connectWifi(cfg.ssid, cfg.password))
      return false;
    if (probe) {
      Transport socket;
      bool ok = socket.open(cfg.homes[0].host, cfg.homes[0].port, cfg.pin,
                            {millis(), 4000});
      Serial.printf("Desk network tcp=%d pinned=%d\n", socket.tcpConnected, ok);
      return ok;
    }
    char body[160];
    snprintf(
        body, sizeof body,
        "{\"code\":\"%s\",\"deviceName\":\"Headroom Desk\",\"readOnly\":true}",
        code);
    if (request("/v1/pair", {millis(), 12000}, cfg.homes, body) != Ok ||
        deserializeJson(doc, buf) || !hex(doc["token"], 64))
      return false;
    strcpy(cfg.token, doc["token"].as<const char *>());
    Serial.println("Desk setup digits");
    if (!xQueueReceive(commands, &cmd, pdMS_TO_TICKS(120000)) ||
        deserializeJson(doc, cmd.data))
      return false;
    const char *digits = doc["number"];
    if (!digits || strlen(digits) != 6 || strspn(digits, "0123456789") != 6)
      return false;
    snprintf(body, sizeof body, "{\"number\":\"%s\"}", digits);
    if (request("/v1/device/number", {millis(), 12000}, cfg.homes, body) !=
            Ok ||
        deserializeJson(doc, buf) || doc["correct"] != true)
      return false;
    if (checkDevice(cfg.homes, {millis(), 12000}, false) != Ok ||
        !storeConfig())
      return false;
    travelSsid[0] = travelPassword[0] = 0;
    hub.count = 0;
    hub.number = -1;
    return true;
  }
};
inline void task(void *) {
  WiFi.persistent(false);
  sntp_set_time_sync_notification_cb([](timeval *) { synced = true; });
  unsigned backoff = 0;
  void *memory = ps_malloc(sizeof(Client));
  if (!memory)
    abort();
  Client *client = new (memory) Client();
  if (!client->buf || !client->hub.doc.capacity())
    abort();
  Command cmd{};
  for (;;) {
    if (xQueueReceive(commands, &cmd, *saved.token ? 0 : portMAX_DELAY)) {
      if (!strcmp(cmd.data, "storage")) {
        Serial.printf("Desk storage %s\n", vault::status());
        continue;
      }
      if (!strcmp(cmd.data, "vault")) {
        bool ok = vault::mounted && vault::selfTest();
        if (ok && vault::ready() && !*saved.token &&
            !vault::storage.isKey("sealed")) {
          // Exercise the real key derivation and full-sized record on a fresh
          // board.
          Config fixture{};
          strcpy(fixture.id, "test");
          ok = vault::save(fixture) && vault::load(client->cfg) &&
               !memcmp(&client->cfg, &fixture, sizeof client->cfg);
          ok = vault::storage.remove("sealed") && ok;
          client->cfg = {};
        }
        Serial.printf("Desk vault test=%d ready=%d unused=%u paired=%d\n", ok,
                      vault::ready(),
                      esp_efuse_count_unused_key_blocks(),
                      bool(*saved.token));
        continue;
      }
      if (!*saved.token && !strcmp(cmd.data, "test")) {
        Serial.println(client->selfTest() ? "Desk HTTP/SSE ok"
                                          : "Desk HTTP/SSE failed");
        continue;
      }
      bool diagnostic = strstr(cmd.data, "\"probe\":") ||
                        strstr(cmd.data, "\"wrongSecret\":") ||
                        strstr(cmd.data, "\"home\":") ||
                        strstr(cmd.data, "\"hotspot\":");
      bool ok = client->setup(cmd);
      backoff = 0;
      memset(&cmd, 0, sizeof cmd);
      Serial.println(ok ? (diagnostic ? "Desk setup ok" : "Desk setup paired")
                        : "Desk setup failed");
      if (!ok) {
        WiFi.disconnect(true);
        continue;
      }
    }
    client->cfg = saved;
    bool travel = *client->travelSsid;
    Result result = Unavailable;
    uint32_t started = millis();
    if (client->connectWifi(travel ? client->travelSsid : saved.ssid,
                            travel ? client->travelPassword : saved.password))
      result = client->connectHub();
    if (result == Removed) {
      vault::erase();
      saved = {};
      client->cfg = {};
      Snapshot removed{
          "0000000000000000|Headroom|Pair again|-1|Device removed|0"};
      xQueueOverwrite(snapshots, &removed);
      Serial.println("Desk Hub removed");
      WiFi.disconnect(true);
      continue;
    }
    if (result == Denied)
      Serial.println("Desk Hub read-only access required");
    if (result == Ended && client->seen && millis() - started >= 60000)
      backoff = 0;
    backoff = retry(backoff);
    for (unsigned i = 0; i < 10 * backoff && !uxQueueMessagesWaiting(commands);
         i++)
      delay(100);
  }
}
inline void begin() {
  commands = xQueueCreate(2, sizeof(Command));
  snapshots = xQueueCreate(1, sizeof(Snapshot));
  configured = vault::begin(saved) && valid(saved) && hex(saved.token, 64);
  if (!configured)
    saved = {};
  if (!commands || !snapshots ||
      xTaskCreatePinnedToCore(task, "Hub", 20480, nullptr, 1, nullptr, 0) !=
          pdPASS)
    abort();
}
} // namespace lan
