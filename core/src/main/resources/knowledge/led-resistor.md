---
id: led-resistor
pack: Electronics
title: Choosing a resistor for an LED
about: Pick a safe resistor for one or more LEDs.
also: LED, current limiting, forward voltage
revision: 1
applies: Small indicator LEDs. High-power LEDs need a constant-current driver
see: ohms-law, resistor-colours
formula: {"id": "led-r", "title": "Series resistor", "expression": "(Vs-Vf)/I", "result": "Resistor", "unit": "Ω", "variables": [{"symbol": "Vs", "name": "Supply voltage", "unit": "V"}, {"symbol": "Vf", "name": "LED forward voltage", "unit": "V", "min": 0}, {"symbol": "I", "name": "LED current", "unit": "A", "min": 0}], "example": {"Vs": 5, "Vf": 2, "I": 0.02}, "expected": 150}
formula: {"id": "led-p", "title": "Power in the resistor", "expression": "(Vs-Vf)*I", "result": "Power", "unit": "W", "variables": [{"symbol": "Vs", "name": "Supply voltage", "unit": "V"}, {"symbol": "Vf", "name": "LED forward voltage", "unit": "V", "min": 0}, {"symbol": "I", "name": "LED current", "unit": "A", "min": 0}], "example": {"Vs": 5, "Vf": 2, "I": 0.02}, "expected": 0.06}
source: {"title": "LED Series Resistor Calculator", "by": "Farnell", "url": "https://uk.farnell.com/led-series-resistor-calculator", "seen": "2026-12-28"}
source: {"title": "Application Note 1005: Operational Considerations for LED Lamps and Display Devices", "by": "Avago Technologies", "url": "https://docs.broadcom.com/doc/AV02-0871EN", "seen": "2026-12-28"}
---
An LED needs something to limit its current. A resistor in series does that: it takes up the voltage the LED does not use.

`R = (Vs − Vf) ÷ I`

1. Find the LED's forward voltage (Vf) and its working current in its datasheet. Vf varies with colour and type.
2. Work out R, then choose the next higher standard value. A little dimmer is safer than too bright.
3. Check the power in the resistor and choose one rated well above it.

**Example:** 5 V supply, 2 V LED, 20 mA gives 150 Ω, and the resistor turns 0.06 W into heat.

## Watch out for
- If a transistor switches the LED, take its voltage drop off the supply as well.
- If Vs is lower than Vf, the LED will not light properly and the answer comes out negative.
- Give each LED in parallel its own resistor. Small differences between LEDs otherwise make one take most of the current.
