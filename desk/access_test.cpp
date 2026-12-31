#include "access.h"
#include <cassert>
#include <string>

int main() {
  using namespace accessPolicy;
  FragmentedFixture stream{"0123456789"};
  uint8_t bytes[1024]{};
  assert(stream.read(bytes, sizeof bytes) == 7);
  assert(!memcmp(bytes, "0123456", 7));
  assert(stream.read(bytes, 2) == 2 && !memcmp(bytes, "78", 2));
  assert(stream.read(bytes, sizeof bytes) == 1 && bytes[0] == '9');
  assert(stream.read(bytes, sizeof bytes) == 0);
  struct Radio {
    int mode = 2;
    int getSleep() { return mode; }
    void setSleep(int value) { mode = value; }
  } radio;
  {
    Handshake awake(radio);
    assert(radio.mode == 0);
    awake.finish();
    assert(radio.mode == 2);
    radio.mode = 1;
  }
  assert(radio.mode == 1);
  {
    Handshake failed(radio);
    assert(radio.mode == 0);
  }
  assert(radio.mode == 1);
  assert(std::string(connectionHeader(true, "/v1/device")) == "keep-alive");
  assert(std::string(connectionHeader(true, "/v1/events")) == "close");
  assert(std::string(connectionHeader(false, "/v1/device")) == "close");
  Identity id;
  id.field("head", 4);
  id.field("ROOM-hUb", 8);
  id.value("ab", 2);
  id.value("c", 1);
  assert(id.result("abc", 401) == Removed);
  assert(id.result("abc", 403) == Unavailable);
  assert(id.result("abc", 200) == Ok);
  assert(id.result("ABC", 401) == Unavailable);
  assert(Identity{}.result("abc", 401) == Unavailable);
  assert(Identity{}.result("abc", 200) == Unavailable);
  id.field("Headroom-Hub", 12);
  id.value("abc", 3);
  assert(id.result("abc", 401) == Unavailable);
  Outside outside{};
  assert(device(
      R"({"paired":true,"readOnly":true,"outside":{"host":"desk.example.org","clientId":"fake-id","clientSecret":"fake-secret"}})",
      outside));
  assert(valid(outside));
  char wire[2048];
  assert(headers(wire, sizeof wire, "192.168.1.5", 8750, "fixture", nullptr));
  assert(!strstr(wire, "CF-Access") && strstr(wire, "Bearer fixture"));
  assert(!headers(wire, sizeof wire, "other.example.org", 443, "fixture",
                  &outside));
  assert(headers(wire, sizeof wire, outside.host, 443, "fixture", &outside));
  assert(strstr(wire, "CF-Access-Client-Id: fake-id") &&
         strstr(wire, "CF-Access-Client-Secret: fake-secret"));
  assert(!strstr(wire, "Cookie"));
  assert(!headers(wire, 8, outside.host, 443, "fixture", &outside));
  assert(!hostName("127.0.0.1") && !hostName("hub.local") &&
         !hostName("host.example.org/path"));
  assert(!hostName("a..com") && !hostName("evil.org\r\nX:1"));
  assert(!device(
      R"({"paired":true,"readOnly":true,"outside":{"host":"desk.example.org","clientId":"fake","clientSecret":"a\r\nb"}})",
      outside));
  assert(!device(R"({"paired":true,"readOnly":false})", outside));
  assert(!device(R"({"paired":true})", outside));
  assert(device(R"({"paired":true,"readOnly":true})", outside) &&
         !outside.host[0]);
  assert(device(R"({"paired":true,"readOnly":true,"outside":null})", outside) &&
         !outside.host[0]);
  unsigned delay = 0;
  for (unsigned n : {1u, 2u, 4u, 8u, 16u, 32u, 60u, 60u}) {
    delay = retry(delay);
    assert(delay == n);
  }
  assert(remaining(100, 1599) == 1 && remaining(100, 1600) == 0);
  assert(remaining(0xfffffff0u, 4) == 1480);
}
