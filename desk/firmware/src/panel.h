#pragma once
#include "../../device.h"
#include <Arduino.h>
#include <driver/spi_master.h>

// VIEWE UEDX46460015-MD50ET, CO5300. 8-bit opcode + 24-bit address.
class Panel {
  spi_device_handle_t bus{};
  uint16_t *stripe[2]{};
  int active = 0;
  bool pending = false;
  spi_transaction_t transfer{};
  void write(uint8_t reg, const void *data = nullptr, int bytes = 0,
             bool quad = false) {
    auto &t = transfer;
    t = {};
    t.cmd = quad ? 0x32 : 0x02;
    t.addr = uint32_t(reg) << 8;
    t.flags = quad ? SPI_TRANS_MODE_QIO : 0;
    t.length = bytes * 8;
    t.tx_buffer = data;
    if (quad) {
      ESP_ERROR_CHECK(spi_device_polling_start(bus, &t, portMAX_DELAY));
      pending = true;
    } else
      ESP_ERROR_CHECK(spi_device_polling_transmit(bus, &t));
  }
  void set(uint8_t reg, uint8_t v) { write(reg, &v, 1); }
  void range(uint8_t reg, int start, int end) {
    uint8_t bytes[] = {uint8_t(start >> 8), uint8_t(start), uint8_t(end >> 8),
                       uint8_t(end)};
    write(reg, bytes, 4);
  }

public:
  void finish() {
    if (pending)
      ESP_ERROR_CHECK(spi_device_polling_end(bus, portMAX_DELAY));
    pending = false;
  }
  void brightness(uint8_t level) { set(0x51, level); }
  void begin() {
    pinMode(17, OUTPUT);
    digitalWrite(17, HIGH);
    pinMode(8, OUTPUT);
    digitalWrite(8, LOW);
    delay(30);
    digitalWrite(8, HIGH);
    delay(120);
    spi_bus_config_t pins{};
    pins.sclk_io_num = 10;
    pins.mosi_io_num = 13;
    pins.miso_io_num = 11;
    pins.quadwp_io_num = 14;
    pins.quadhd_io_num = 9;
    pins.data4_io_num = pins.data5_io_num = pins.data6_io_num =
        pins.data7_io_num = -1;
    pins.max_transfer_sz = 466 * 16 * 2;
    for (auto &buffer : stripe) {
      buffer = (uint16_t *)heap_caps_malloc(
          pins.max_transfer_sz, MALLOC_CAP_DMA | MALLOC_CAP_INTERNAL);
      if (!buffer)
        abort();
    }
    ESP_ERROR_CHECK(spi_bus_initialize(SPI2_HOST, &pins, SPI_DMA_CH_AUTO));
    spi_device_interface_config_t config{};
    config.command_bits = 8;
    config.address_bits = 24;
    config.spics_io_num = 12;
    config.clock_speed_hz = 40000000;
    config.queue_size = 1;
    config.flags = SPI_DEVICE_HALFDUPLEX;
    ESP_ERROR_CHECK(spi_bus_add_device(SPI2_HOST, &config, &bus));
    ESP_ERROR_CHECK(spi_device_acquire_bus(bus, portMAX_DELAY));
    write(0xfe);
    set(0xc4, 0x80);
    set(0x3a, 0x55);
    write(0x35);
    delay(10);
    set(0x53, 0x20);
    delay(10);
    set(0x51, 100);
    delay(10);
    set(0x63, 0xff);
    delay(10);
    range(0x2a, column(0), column(465));
    range(0x2b, 0, 465);
    write(0x11);
    delay(120);
    write(0x29);
  }
  void rect(const uint16_t *frame, int x, int y, int w, int h) {
    uint16_t *dst = stripe[active];
    for (int j = y; j < y + h; j++) {
      auto row = frame + 466 * j + x;
      for (int i = 0; i < w; i++)
        *dst++ = __builtin_bswap16(row[i]);
    }
    finish();
    range(0x2a, column(x), column(x + w - 1));
    range(0x2b, y, y + h - 1);
    write(0x2c, stripe[active], w * h * 2, true);
    active ^= 1;
  }
};
