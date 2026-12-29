---
id: raid-levels
pack: Storage and backup
title: RAID levels: space and failures
about: How much space each gives and what it survives.
also: RAID 0, RAID 1, RAID 5, RAID 6, RAID 10, mirror, parity, NAS, array
revision: 1
applies: Described from Linux software RAID. Hardware controllers can differ
see: backup-321, storage-units
formula: {"id": "raid5", "title": "Usable space, RAID 5", "expression": "(n-1)*size", "result": "Usable space", "unit": "TB", "variables": [{"symbol": "n", "name": "Number of drives", "unit": "", "min": 2, "whole": true}, {"symbol": "size", "name": "Smallest drive", "unit": "TB", "min": 0}], "example": {"n": 4, "size": 8}, "expected": 24}
formula: {"id": "raid6", "title": "Usable space, RAID 6", "expression": "(n-2)*size", "result": "Usable space", "unit": "TB", "variables": [{"symbol": "n", "name": "Number of drives", "unit": "", "min": 3, "whole": true}, {"symbol": "size", "name": "Smallest drive", "unit": "TB", "min": 0}], "example": {"n": 6, "size": 8}, "expected": 32}
source: {"title": "RAID Levels and Linear Support, RHEL 7 Storage Administration Guide", "by": "Red Hat", "url": "https://docs.redhat.com/en/documentation/Red_Hat_Enterprise_Linux/7/html/storage_administration_guide/s1-raid-levels", "seen": "2026-12-28"}
---
RAID joins several drives so they act as one. Some levels keep working after a drive fails. **RAID is not a backup:** deleting or overwriting a file changes it on every drive at once.

| Level | Usable space | Drives that can fail |
|---|---|---|
| Linear | All drives added together | None |
| 0, striping | Smallest drive × number of drives | None |
| 1, mirroring | Smallest drive | All but one |
| 4, one parity drive | Smallest drive × (number − 1) | One |
| 5, spread parity | Smallest drive × (number − 1) | One |
| 6, double parity | Smallest drive × (number − 2) | Any two |

## What each costs you
- **Linear and 0:** losing any one drive loses the whole array.
- **1:** you pay for every copy.
- **5:** reading is much faster than writing.
- **6:** the extra parity makes writing and the processor work harder.

RAID 10 combines mirroring with striping. How much it holds and which failures it survives depend on how it was set up, so check your own controller or system.

If the drives are different sizes, levels 0 to 6 use only as much of each as the smallest one has.
