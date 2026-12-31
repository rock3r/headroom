#include "../../scene.h"
#include "lan.h"
#include "panel.h"
#include <Wire.h>
extern const uint16_t faces[] asm("_binary_faces_bin_start");
Panel panel;
Scene scene;
lan::Snapshot snapshot;
bool live = false;
uint32_t received = 0;
Timings stats;
SwitchProbe probe;
volatile int steps = 0;
void IRAM_ATTR rotate() {
  static uint32_t previous = 0;
  auto now = micros();
  if (now - previous > 2500)
    steps += digitalRead(5) ? 1 : -1;
  previous = now;
}

Touch touch;
uint32_t contacts = 0, gestures[7]{};
bool waking = false;
volatile bool irq = false;
void IRAM_ATTR touched() { irq = true; }
bool registers(uint8_t addr, uint8_t *data, int n) {
  Wire.beginTransmission(0x15);
  Wire.write(addr);
  if (Wire.endTransmission(false) != 0 ||
      Wire.requestFrom(uint8_t(0x15), uint8_t(n)) != n)
    return false;
  for (int i = 0; i < n; i++)
    data[i] = Wire.read();
  return true;
}
void identify() {
  Serial.printf("touch contacts=%u left=%u right=%u up=%u down=%u taps=%u\n",
                contacts, gestures[Next], gestures[Prev], gestures[Up],
                gestures[Down], gestures[Tap]);
  uint8_t id[3] = {};
  bool ok = registers(0xa7, id, 3);
  Serial.printf("touch ack=%d id=%02x project=%02x fw=%02x\n", ok, id[0], id[1],
                id[2]);
}
Gesture readTouch(uint32_t now) {
  static uint32_t last = 0, seen = 0;
  if (!irq && now - last < (touch.tracking ? 12 : 32))
    return None;
  last = now;
  irq = false;
  uint8_t data[5];
  Gesture g = None;
  if (registers(2, data, 5)) {
    int x = ((data[1] & 15) << 8) | data[2],
        y = ((data[3] & 15) << 8) | data[4];
    if ((data[0] & 15) == 1 && x < 466 && y < 466) {
      if (!touch.tracking)
        contacts++;
      seen = now;
      touch.sample(true, x, y, now);
    } else if (!(data[0] & 15))
      g = touch.sample(false, 0, 0, now);
  } else if (now - seen > 100)
    g = touch.sample(false, 0, 0, now);
  if (g != None)
    gestures[g]++;
  if (g != None)
    Serial.printf("touch gesture=%d dx=%d dy=%d\n", int(g), touch.dx, touch.dy);
  return g;
}

enum Mode { Interactive, Providers, Windows };
Mode mode = Interactive;
Rest rest = Active;
uint32_t lastInput = 0;
int64_t batch = 0;
int missed = 0;

void setup() {
  Serial.setRxBufferSize(8192);
  Serial.begin(115200);
  pinMode(0, INPUT_PULLUP);
  pinMode(5, INPUT_PULLUP);
  pinMode(6, INPUT_PULLUP);
  if (!psramFound()) {
    Serial.println("Desk: no PSRAM");
    return;
  }
  panel.begin();
  pinMode(2, OUTPUT);
  digitalWrite(2, LOW);
  delay(15);
  digitalWrite(2, HIGH);
  delay(100);
  Wire.begin(1, 3, 400000);
  Wire.setTimeOut(5);
  pinMode(4, INPUT_PULLUP);
  attachInterrupt(4, touched, FALLING);
  identify();
  auto frame = (uint16_t *)ps_malloc(466 * 466 * 2);

  if (!frame)
    abort();
  scene.init(frame, faces);
  lan::begin();
  if (lan::configured) {
    live = true;
    scene.accept("0000000000000000|Headroom|Hub|-1|Connecting|0", millis());
  }
  attachInterrupt(6, rotate, FALLING);
  lastInput = millis();
}

void loop() {
  if (!scene.frame) {
    delay(500);
    return;
  }
  auto start = esp_timer_get_time();
  uint32_t now = millis();
  static bool pressed = false;
  static uint32_t lastPress = 0;
  bool button = digitalRead(0) == LOW;
  noInterrupts();
  int step = steps;
  steps = 0;
  interrupts();
  Gesture g = readTouch(now);
  if (rest != Active && touch.tracking)
    waking = true;
  if (waking) {
    g = None;
    if (!touch.tracking)
      waking = false;
  }
  if (step)
    g = step > 0 ? Next : Prev;
  if (button && !pressed && now - lastPress > 200) {
    g = Tap;
    lastPress = now;
  }
  pressed = button;
  int cmd = -1;
  for (int n = 0; n < 512 && Serial.available(); n++) {
    cmd = lan::input(Serial.read());
    if (cmd >= 0)
      break;
  }
  if (xQueueReceive(lan::snapshots, &snapshot, 0) &&
      scene.accept(snapshot.data, now)) {
    live = true;
    received = now;
    mode = Interactive;

    Serial.printf("Desk snapshot rows=%d selected=%d reset=%d\n",
                  scene.feed.size, scene.feed.index, scene.party);
  }
  if (live && !scene.offline && now - received > 50000) {
    scene.offline = true;
    scene.lastIndex = -99;
  }
  if (g == Hold) {
    g = None;
    if (!live)
      cmd = 'r';
  }
  if (live && (cmd == 'b' || cmd == 'r'))
    cmd = -1;
  if (cmd == 't')
    identify();
  if (cmd == 's')
    lastInput = now - 60000;
  if (cmd == 'z')
    lastInput = now - 600000;
  if (cmd == 'w' || cmd == 'r' || cmd == 'b' || g != None || touch.tracking)
    lastInput = now;
  Rest desired = idleMode(now - lastInput);
  if (desired != rest) {
    rest = desired;
    mode = Interactive;
    stats = {};
    panel.brightness(rest == Active ? 100 : rest == Dream ? 38 : 0);
    if (rest == Active) {
      scene.restore();
      g = None;
    } else {
      memset(scene.frame, 0, 466 * 466 * 2);
      scene.dirty.all();
    }
    Serial.printf("idle=%d\n", int(rest));
  }
  if (cmd == 'b') {
    mode = Providers;
    new (&scene.feed) Feed();
    scene.party = false;
    scene.restore();
    stats = {};
    missed = 0;
  }
  if (cmd == 'r') {
    scene.demoReset(now);
    mode = Interactive;
    stats = {};
  }
  Gesture requested = probeGesture(cmd);
  if (requested != None && g == None && rest == Active && live &&
      !scene.offline && !touch.tracking && !probe.active) {
    g = requested;
    lastInput = now;
  } else {
    requested = None;
  }
  if (g != None) {
    mode = Interactive;
    stats = {};
    int prior = scene.feed.index;
    scene.start(g, now);
    probe.active = false;
    if (requested != None && scene.feed.index != prior)
      probe.begin(g, start);
    else if (requested != None)
      Serial.println("Desk switch unchanged");
  }
  if (rest == Dream)
    scene.dream.draw(scene.frame, scene.dirty, now - lastInput - 60000);
  if (rest == Active) {
    if (mode != Interactive && cmd != 'b' && stats.count % 20 == 0)
      scene.start(
          mode == Providers ? (scene.feed.index == 0 ? Next : Prev) : Up, now);
    scene.paint(now);
  }
  auto rendered = esp_timer_get_time();
  uint32_t area = 0;
  scene.dirty.send([&](int x, int y, int w, int h) {
    panel.rect(scene.frame, x, y, w, h);
    area += w * h;
  });
  panel.finish();
  auto done = esp_timer_get_time();
  if (probe.finishFrame(start, done)) {
    char line[288];
    int n = snprintf(line, sizeof line, "Desk switch %d %d %d %d %lld",
                     int(probe.gesture), int(WiFi.status() == WL_CONNECTED),
                     scene.feed.size, scene.feed.index, (long long)probe.elapsed);
    for (unsigned i = 0; i < probe.work.count; ++i)
      n += snprintf(line + n, sizeof line - n, " %u", probe.work.samples[i]);
    Serial.println(line);
  }
  if (cmd != 'b' && rest != Blank) {
    if (!stats.count) {
      batch = start;
      missed = 0;
    }
    stats.pixels += area;
    stats.add(done - start, rendered - start);
    missed += done - start > 16666;
    if (stats.count == 100) {
      Serial.printf(
          "Desk %s fps=%.2f render=%.2f flush=%.2f p95=%.2f "
          "missed16=%d missed33=%u area=%.1f%% peak=%.2f peakCpu=%.2f\n",
          rest == Dream       ? "dream"
          : mode == Providers ? "providers"
          : mode == Windows   ? "windows"
                              : "interactive",
          1e8 / (done - batch), stats.render / 1e5,
          (stats.total - stats.render) / 1e5, stats.p95() / 1000., missed,
          stats.missed, stats.pixels / (466. * 466.), stats.peak / 1e3,
          stats.peakCpu / 1e3);
      stats = {};
      if (mode == Providers)
        mode = Windows;
      else if (mode == Windows)
        mode = Interactive;
    }
  }
  int period = rest == Blank ? 30000 : rest == Dream ? 40000 : 16667;
  int spare = period - int(esp_timer_get_time() - start);
  if (spare > 1000)
    delay(spare / 1000);
  while (esp_timer_get_time() - start < period)
    delayMicroseconds(30);
}
