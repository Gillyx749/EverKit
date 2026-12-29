---
id: resistors-combined
pack: Electronics
title: Resistors in series and parallel
about: The total for resistors joined either way.
also: series, parallel, voltage divider, equivalent resistance
revision: 1
see: ohms-law, resistor-colours
formula: {"id": "series", "title": "Two in series", "expression": "R1+R2", "result": "Total", "unit": "Ω", "variables": [{"symbol": "R1", "name": "First resistor", "unit": "Ω", "min": 0}, {"symbol": "R2", "name": "Second resistor", "unit": "Ω", "min": 0}], "example": {"R1": 1000, "R2": 2200}, "expected": 3200}
formula: {"id": "parallel", "title": "Two in parallel", "expression": "R1*R2/(R1+R2)", "result": "Total", "unit": "Ω", "variables": [{"symbol": "R1", "name": "First resistor", "unit": "Ω", "min": 0}, {"symbol": "R2", "name": "Second resistor", "unit": "Ω", "min": 0}], "example": {"R1": 4700, "R2": 10000}, "expected": 3197.278911564626}
formula: {"id": "divider", "title": "Voltage divider", "expression": "Vin*R2/(R1+R2)", "result": "Voltage across R2", "unit": "V", "variables": [{"symbol": "Vin", "name": "Supply voltage", "unit": "V"}, {"symbol": "R1", "name": "Top resistor", "unit": "Ω", "min": 0}, {"symbol": "R2", "name": "Bottom resistor", "unit": "Ω", "min": 0}], "example": {"Vin": 5, "R1": 1000, "R2": 2000}, "expected": 3.3333333333333335}
source: {"title": "University Physics Volume 2, chapter 10 key equations", "by": "OpenStax", "url": "https://openstax.org/books/university-physics-volume-2/pages/10-key-equations", "seen": "2026-12-28"}
---
**In series**, one after another, resistances add up and the same current flows through each: `R = R1 + R2 + …`

**In parallel**, side by side, the total is always less than the smallest one: `1/R = 1/R1 + 1/R2 + …`

## Voltage divider
Two resistors in series across a supply share its voltage in proportion to their resistance. Measured across R2, that is `Vin × R2 ÷ (R1 + R2)`.

This is true only while almost nothing is drawn from the middle. Anything you connect there is in parallel with R2 and pulls the voltage down, so a divider is good for a signal and poor as a power supply.
