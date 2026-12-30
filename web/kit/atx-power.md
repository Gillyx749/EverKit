---
id: atx-power
pack: Connectors
title: PC power supply plug (ATX, 24 pins)
about: What each wire in the main plug carries.
also: ATX, PSU, motherboard, pinout, PS_ON, power supply test
revision: 1
see: ohms-law
source: {"title": "ATX Version 3 power supply design guide, 336521, revision 2.1a", "by": "Intel", "url": "https://cdrdv2-public.intel.com/336521/336521_Rev2p1a.pdf", "seen": "2026-12-28"}
---
| Pin | Signal | Colour | Pin | Signal | Colour |
|---|---|---|---|---|---|
| 1 | +3.3 V | Orange | 13 | +3.3 V | Orange, brown |
| 2 | +3.3 V | Orange | 14 | −12 V | Blue |
| 3 | GND | Black | 15 | GND | Black |
| 4 | +5 V | Red | 16 | PS_ON# | Green |
| 5 | GND | Black | 17 | GND | Black |
| 6 | +5 V | Red | 18 | GND | Black |
| 7 | GND | Black | 19 | GND | Black |
| 8 | PWR_OK | Grey | 20 | Not used | |
| 9 | +5 V standby | Purple | 21 | +5 V | Red |
| 10 | +12 V | Yellow | 22 | +5 V | Red |
| 11 | +12 V | Yellow | 23 | +5 V | Red |
| 12 | +3.3 V | Orange | 24 | GND | Black |

- **PS_ON#** turns the supply on when it is joined to ground.
- **PWR_OK** goes high when the voltages are steady.
- **Standby** is there whenever the supply is plugged in and switched on at the wall.

Many supplies have all their wires in black, so go by the pin and not the colour. The cables that go into a modular supply are not a standard at that end: **a cable from another supply can destroy a drive or board even if it fits.**

Never open the supply itself. It holds a dangerous charge after it is unplugged.
