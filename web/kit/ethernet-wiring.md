---
id: ethernet-wiring
pack: Connectors
title: Ethernet plug wiring
about: Wire order for T568A and T568B plugs.
also: RJ45, 8P8C, T568A, T568B, network cable, crimp, Cat5e, Cat6
revision: 1
see: usb-c-pins
source: {"title": "T568A and T568B wiring", "by": "Schneider Electric", "url": "https://www.se.com/au/en/faqs/FA158594", "seen": "2026-12-28"}
source: {"title": "RJ45 connector wiring", "by": "Canford", "url": "https://www.canford.co.uk/TechZone/Article/RJ45ConnectorWiring", "seen": "2026-12-28"}
source: {"title": "Deciphering RJ45 color codes", "by": "Belden", "url": "https://belden.com/blog/deciphering-rj45-color-codes", "seen": "2026-12-28"}
---
Hold the plug with the clip facing away from you and the cable end pointing down. Pin 1 is on the left.

| Pin | T568A | T568B |
|---|---|---|
| 1 | White and green | White and orange |
| 2 | Green | Orange |
| 3 | White and orange | White and green |
| 4 | Blue | Blue |
| 5 | White and blue | White and blue |
| 6 | Orange | Green |
| 7 | White and brown | White and brown |
| 8 | Brown | Brown |

Only the green and orange pairs swap places.

- Use the same one at both ends. Either works, so match what is already in the building.
- 10 and 100 Mbit/s use only pins 1, 2, 3 and 6. Gigabit uses all eight, so one bad wire can drop a link to 100 Mbit/s.
- Keep each pair twisted right up to the plug.

Fixed cabling inside walls may have to be done by a registered cabler where you live.
