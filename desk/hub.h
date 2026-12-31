#pragma once
#include "feed.h"
#include <ArduinoJson.h>
#include <cmath>

#ifdef ESP32
#include <esp_heap_caps.h>
struct External {
  void *allocate(size_t n) { return heap_caps_malloc(n, MALLOC_CAP_SPIRAM); }
  void deallocate(void *p) { free(p); }
  void *reallocate(void *p, size_t n) {
    return heap_caps_realloc(p, n, MALLOC_CAP_SPIRAM);
  }
};
using HubJson = BasicJsonDocument<External>;
#else
using HubJson = DynamicJsonDocument;
#endif

struct HubState {
  struct Item {
    Reading r{};
    int64_t fetched = 0, deadline = 0;
    uint32_t attempt = 0;
  };
  Item items[Feed::limit]{}, staging[Feed::limit]{};
  int count = 0;
  int64_t number = -1;
  char body[4608];
  HubJson doc{256 * 1024};
  static uint32_t hash(const char *s) {
    uint32_t h = 2166136261u;
    while (*s)
      h = (h ^ uint8_t(*s++)) * 16777619u;
    return h;
  }
  static void label(char *out, const char *s) {
    int n = 0;
    for (; *s && n < 20; s++)
      if (*s >= 32 && *s <= 126 && *s != '|' && *s != ';')
        out[n++] = *s;
    out[n] = 0;
    if (!n)
      strcpy(out, "Unknown");
  }
  // ArduinoJson parses the event buffer in place. Copy only display fields.
  bool update(char *json) {
    if (deserializeJson(doc, json) || !doc["number"].is<int64_t>() ||
        !doc["accounts"].is<JsonArray>())
      return false;
    auto seq = doc["number"].as<int64_t>();
    if (seq <= number)
      return false;
    int n = 0;
    for (JsonObject a : doc["accounts"].as<JsonArray>()) {
      const char *id = a["id"];
      const char *name = a["providerName"] | "";
      if (!id || !*id || !*name)
        return false;
      auto quota = a["quota"];
      auto windows = quota["windows"].as<JsonArray>();
      bool stale = !a["error"].isNull() || (a["wasInterrupted"] | false);
      uint32_t attempt = 0;
      for (JsonObject x : a["attempts"].as<JsonArray>())
        if (x["state"] == "used")
          attempt = hash(x["key"] | "");
      for (size_t j = 0;
           j < std::max(size_t(1), windows.size()) && n < Feed::limit; j++) {
        auto w = windows[j];
        if (windows.size() &&
            (!w["id"].is<const char *>() || !w["usedPercent"].is<double>()))
          return false;
        Item &item = staging[n++];
        item = {};
        auto &r = item.r;
        snprintf(r.key, sizeof r.key, "%08x%08x", unsigned(hash(id)),
                 unsigned(hash(w["id"] | "")));
        label(r.name, name);
        label(r.label, w["label"] | (w["kind"] | "No quota"));
        r.pct = !windows.size() ? -1
                : (w["isUnlimited"] | false)
                    ? -2
                    : int(std::lround(std::clamp(
                          100. - w["usedPercent"].as<double>(), 0., 100.)));
        item.fetched = quota["fetchedAt"].as<int64_t>();
        item.deadline = w["resetsAt"].as<int64_t>();
        item.attempt = attempt;
        snprintf(r.footer, sizeof r.footer, "%s%s",
                 (a["isRefreshing"] | false) ? "~" : "",
                 stale ? (a["error"] == "signIn" ? "Sign in again" : "Stale")
                       : "");
        for (int k = 0; k < count; k++) {
          auto &old = items[k];
          if (strcmp(old.r.key, r.key))
            continue;
          bool rolled = old.fetched < old.deadline &&
                        old.deadline <= item.fetched &&
                        (!item.deadline || item.deadline > old.deadline);
          // A used attempt can precede its delayed quota refresh. Keep the
          // last confirmed marker until a fresh reading consumes the change.
          if (stale || item.fetched <= old.fetched) {
            item.attempt = old.attempt;
            continue;
          }
          r.celebrate = old.r.pct >= 0 && old.r.pct < r.pct &&
                        (rolled || (attempt && attempt != old.attempt));
        }
      }
    }
    std::copy_n(staging, n, items);
    number = seq;
    count = n;
    return true;
  }
  const char *render(int64_t now) {
    if (!count)
      return "0000000000000000|Headroom|No accounts|-1|Hub connected|0";
    size_t used = 0;
    for (int i = 0; i < count; i++) {
      auto &item = items[i];
      auto &r = item.r;
      char footer[25];
      strcpy(footer, r.footer);
      char *s = footer + (footer[0] == '~');
      if (!*s) {
        int m = int(std::clamp<int64_t>((item.deadline - now + 59999) / 60000,
                                        0, 5256000));
        if (!item.deadline)
          strcpy(s, "No reset time");
        else if (!now)
          strcpy(s, "Syncing clock");
        else if (!m)
          strcpy(s, "Checking reset");
        else if (m >= 1440)
          snprintf(s, 24, "Resets in %dd %dh", m / 1440, m / 60 % 24);
        else if (m >= 60)
          snprintf(s, 24, "Resets in %dh %dm", m / 60, m % 60);
        else
          snprintf(s, 24, "Resets in %dm", m);
      }
      used += snprintf(body + used, sizeof(body) - used, "%s%s|%s|%s|%d|%s|%d",
                       i ? ";" : "", r.key, r.name, r.label, r.pct, footer,
                       r.celebrate);
      r.celebrate = false;
    }
    return body;
  }
};
