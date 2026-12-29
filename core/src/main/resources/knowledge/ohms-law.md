---
id: ohms-law
pack: Electronics
title: Voltage, current, resistance and power
about: Work out any one from the others.
also: Ohm's law, watts, amps, volts, power
revision: 1
see: resistors-combined, led-resistor
formula: {"id": "current", "title": "Current", "expression": "V/R", "result": "Current", "unit": "A", "variables": [{"symbol": "V", "name": "Voltage", "unit": "V"}, {"symbol": "R", "name": "Resistance", "unit": "Ω", "min": 0}], "example": {"V": 12, "R": 6}, "expected": 2}
formula: {"id": "voltage", "title": "Voltage", "expression": "I*R", "result": "Voltage", "unit": "V", "variables": [{"symbol": "I", "name": "Current", "unit": "A"}, {"symbol": "R", "name": "Resistance", "unit": "Ω", "min": 0}], "example": {"I": 0.5, "R": 10}, "expected": 5}
formula: {"id": "resistance", "title": "Resistance", "expression": "V/I", "result": "Resistance", "unit": "Ω", "variables": [{"symbol": "V", "name": "Voltage", "unit": "V"}, {"symbol": "I", "name": "Current", "unit": "A"}], "example": {"V": 5, "I": 0.02}, "expected": 250}
formula: {"id": "power", "title": "Power", "expression": "V*I", "result": "Power", "unit": "W", "variables": [{"symbol": "V", "name": "Voltage", "unit": "V"}, {"symbol": "I", "name": "Current", "unit": "A"}], "example": {"V": 12, "I": 2}, "expected": 24}
source: {"title": "University Physics Volume 2, chapter 9 key equations", "by": "OpenStax", "url": "https://openstax.org/books/university-physics-volume-2/pages/9-key-equations", "seen": "2026-12-28"}
---
Voltage pushes, current flows and resistance holds it back. Know any two and you can work out the rest.

- `V = I × R`
- `P = V × I`
- `P = I² × R`, which is the same as `V² ÷ R`

**Example:** 12 V across 6 Ω gives 2 A, and the resistor turns 24 W into heat.

## Before you trust the answer
- It holds for things whose resistance stays the same, such as resistors and wire at a steady temperature. LEDs, motors and lamps do not behave this way.
- These are for direct current. Alternating current works the same way only for plain resistive loads.
- Choose a resistor rated for well above the power you work out, because it has to get rid of the heat.

Mains voltage can kill. These formulas do not make mains work safe, and in many places it has to be done by a licensed electrician.
