#include "hub.h"
#include <cassert>
#include <string>
int main() {
  HubState hub;
  Feed f;
  auto send = [&](std::string json) {
    return hub.update(json.data()) && f.apply(hub.render(1000));
  };
  auto reset = [&](int seq, int fetched, int used, bool applied) {
    std::string json = R"({"accounts":[{"id":"test","providerName":"Codex",)";
    if (applied)
      json += R"("attempts":[{"key":"reset","state":"used"}],)";
    json += R"("quota":{"windows":[{"id":"w","usedPercent":)" +
            std::to_string(used) + R"(}],"fetchedAt":)" +
            std::to_string(fetched) + R"(}}],"number":)" + std::to_string(seq) + "}";
    assert(send(json));
    return f.current().celebrate;
  };
  assert(!reset(1, 100, 92, false));
  assert(!reset(2, 100, 92, true));
  assert(!reset(3, 100, 92, true));
  assert(reset(4, 200, 1, true));
  assert(!reset(5, 300, 0, true));
  assert(!send("{}"));
  assert(send(
      R"({"number":42,"accounts":[{"id":"a","nickname":"private alias","email":"private@example.invalid","providerName":"Codex","isRefreshing":true,"quota":{"fetchedAt":900,"windows":[{"id":"w","label":"Weekly","usedPercent":81,"resetsAt":61000}]}}]})"));
  assert(!strcmp(f.current().name, "Codex"));
  assert(!strstr(hub.body, "private"));
  assert(f.current().pct == 19 && !strcmp(f.current().footer, "~Resets in 1m"));
  assert(!send(R"({"number":41,"accounts":[]})"));
  assert(!send(R"({"number":43,"accounts":[{}]})"));
  assert(send(
      R"({"number":43,"accounts":[{"id":"a","providerName":"Codex","quota":{"fetchedAt":62000,"windows":[{"id":"w","label":"Weekly","usedPercent":0,"resetsAt":123000}]}}]})"));
  assert(f.current().celebrate && f.current().pct == 100);
  assert(f.apply(hub.render(63000)) && !f.current().celebrate);
  assert(send(R"({"number":44,"accounts":[]})"));
  assert(f.current().pct == -1);

  std::string many = R"({"number":45,"accounts":[)";
  for (int i = 0; i < 49; i++) {
    if (i)
      many += ",";
    many +=
        R"({"id":")" + std::to_string(i) +
        R"(","providerName":"Codex","quota":{"fetchedAt":1730000000000,"windows":[{"id":"w","label":"Week","usedPercent":38.1,"resetsAt":1730000060000}]}})";
  }
  assert(send(many + "]}") && f.size == 48);
  assert(f.apply(hub.render(1730000000000)) &&
         !strcmp(f.current().footer, "Resets in 1m"));
  assert(send(
      R"({"number":46,"accounts":[{"id":"0","providerName":"Codex","quota":{"fetchedAt":1730000001000,"windows":[{"id":"w","label":"Week","usedPercent":0}]},"attempts":[{"key":"one","state":"used"}]}]})"));
  assert(f.current().celebrate);
  assert(send(
      R"({"number":47,"accounts":[{"id":"0","providerName":"Codex","error":"network"}]})"));
  assert(!f.current().celebrate && !strcmp(f.current().footer, "Stale"));
}
