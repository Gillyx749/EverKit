---
id: usb-c-pins
pack: Connectors
title: USB-C socket pins
about: What each pin does, on both sides.
also: USB Type-C, pinout, CC, VBUS, 5.1k, power delivery
revision: 1
see: ethernet-wiring
source: {"title": "AN5225: USB Type-C and Power Delivery, revision 7", "by": "STMicroelectronics", "url": "https://www.st.com/resource/en/application_note/an5225-usb-typec-and-power-delivery-technology-stmicroelectronics.pdf", "seen": "2026-12-28"}
---
Two rows of 12. The plug fits either way up because row B is row A turned round.

| Pin | Row A | Row B |
|---|---|---|
| 1 | GND | GND |
| 2 | TX1+ | TX2+ |
| 3 | TX1− | TX2− |
| 4 | VBUS | VBUS |
| 5 | CC1 | CC2 |
| 6 | D+ | D+ |
| 7 | D− | D− |
| 8 | SBU1 | SBU2 |
| 9 | VBUS | VBUS |
| 10 | RX2− | RX1− |
| 11 | RX2+ | RX1+ |
| 12 | GND | GND |

- **VBUS:** power. 5 V until both ends agree on more.
- **CC:** tells each end which way up the plug is and how much current there is.
- **D+ and D−:** USB 2.0.
- **TX and RX:** the fast pairs. Many cables leave them out.

## Making something that takes power
It needs a 5.1 kΩ resistor from CC1 to ground and another from CC2 to ground. With one shared resistor, or none, some chargers and cables give nothing.

**The charger says how much it has with a resistor from CC to 5 V:** 56 kΩ for the ordinary USB amount, 22 kΩ for 1.5 A and 10 kΩ for 3 A.

A charger that has agreed to a higher voltage can put far more than 5 V on VBUS, so measure before you connect anything.
