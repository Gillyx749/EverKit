---
id: rc-time
pack: Electronics
title: How fast a capacitor charges
about: How long a resistor and capacitor take.
also: RC, time constant, capacitor, tau, delay
revision: 1
see: ohms-law
formula: {"id": "tau", "title": "Time constant", "expression": "R*C", "result": "Time constant", "unit": "s", "variables": [{"symbol": "R", "name": "Resistance", "unit": "Ω", "min": 0}, {"symbol": "C", "name": "Capacitance", "unit": "F", "min": 0}], "example": {"R": 10000, "C": 0.0001}, "expected": 1}
formula: {"id": "charge", "title": "Voltage while charging", "expression": "Vs*(1-exp(-t/(R*C)))", "result": "Voltage", "unit": "V", "variables": [{"symbol": "Vs", "name": "Supply voltage", "unit": "V"}, {"symbol": "t", "name": "Time", "unit": "s", "min": 0}, {"symbol": "R", "name": "Resistance", "unit": "Ω", "min": 0}, {"symbol": "C", "name": "Capacitance", "unit": "F", "min": 0}], "example": {"Vs": 5, "t": 1, "R": 10000, "C": 0.0001}, "expected": 3.1606027941427883}
source: {"title": "University Physics Volume 2, chapter 10 key equations", "by": "OpenStax", "url": "https://openstax.org/books/university-physics-volume-2/pages/10-key-equations", "seen": "2026-12-28"}
---
A capacitor charging through a resistor gets there quickly at first and then ever more slowly. The time constant sets the pace: `τ = R × C`.

| After | Charged to | Discharged to |
|---|---|---|
| 1 τ | 63.2% | 36.8% |
| 2 τ | 86.5% | 13.5% |
| 3 τ | 95.0% | 5.0% |
| 4 τ | 98.2% | 1.8% |
| 5 τ | 99.3% | 0.7% |

Five time constants is usually treated as finished.

**Example:** 10 kΩ and 100 µF give 1 second, so it takes about 5 seconds to charge fully.

Real capacitors, electrolytic ones above all, can be well away from their marked value, so do not use this for exact timing. A large or high-voltage capacitor can hold a dangerous charge after the power is off.
