---
id: raspberry-pi-gpio
pack: Connectors
title: Raspberry Pi 40-pin header
about: What each of the 40 pins does.
also: GPIO, pinout, I2C, SPI, UART, 3.3 V
revision: 1
see: ohms-law
source: {"title": "Raspberry Pi hardware", "by": "Raspberry Pi Ltd", "url": "https://www.raspberrypi.com/documentation/hardware/", "seen": "2026-12-28"}
---
Odd pins are in one row and even pins in the other. Pin 1 is marked on the board. Check it before you connect power, because keyboard models have the header the other way round.

| Pin | Name | | Pin | Name |
|---|---|---|---|---|
| 1 | 3.3 V | | 2 | 5 V |
| 3 | GPIO 2, SDA | | 4 | 5 V |
| 5 | GPIO 3, SCL | | 6 | GND |
| 7 | GPIO 4 | | 8 | GPIO 14, TXD |
| 9 | GND | | 10 | GPIO 15, RXD |
| 11 | GPIO 17 | | 12 | GPIO 18 |
| 13 | GPIO 27 | | 14 | GND |
| 15 | GPIO 22 | | 16 | GPIO 23 |
| 17 | 3.3 V | | 18 | GPIO 24 |
| 19 | GPIO 10, MOSI | | 20 | GND |
| 21 | GPIO 9, MISO | | 22 | GPIO 25 |
| 23 | GPIO 11, SCLK | | 24 | GPIO 8, CE0 |
| 25 | GND | | 26 | GPIO 7, CE1 |
| 27 | GPIO 0, ID | | 28 | GPIO 1, ID |
| 29 | GPIO 5 | | 30 | GND |
| 31 | GPIO 6 | | 32 | GPIO 12 |
| 33 | GPIO 13 | | 34 | GND |
| 35 | GPIO 19 | | 36 | GPIO 16 |
| 37 | GPIO 26 | | 38 | GPIO 20 |
| 39 | GND | | 40 | GPIO 21 |

- **Pins are 3.3 V.** 5 V on one can destroy the board.
- At most 16 mA from one pin, and 50 mA from all of them together.
- Give each LED a resistor. Never connect a motor straight to a pin.
- Leave pins 27 and 28 alone. They are for add-on boards to say what they are.
