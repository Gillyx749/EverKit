---
id: storage-units
pack: Storage and backup
title: Why a 1 TB drive shows as 931 GB
about: Why drives look smaller than the box says.
also: GiB, gigabyte, terabyte, binary prefixes, drive size, TiB
revision: 1
see: file-systems
formula: {"id": "gb-gib", "title": "Decimal GB to binary GiB", "expression": "GB*1000^3/1024^3", "result": "Shown size", "unit": "GiB", "variables": [{"symbol": "GB", "name": "Size on the box", "unit": "GB", "min": 0}], "example": {"GB": 1000}, "expected": 931.3225746154785}
source: {"title": "Prefixes for binary multiples", "by": "NIST", "url": "https://www.physics.nist.gov/cgi-bin/cuu/Info/Units/binary.html", "seen": "2026-12-28"}
---
Drive makers count in powers of 1000. Windows counts in powers of 1024 but still writes GB, so the same drive looks smaller. No space is missing.

| Decimal | Bytes | Binary | Bytes |
|---|---|---|---|
| 1 kB | 1,000 | 1 KiB | 1,024 |
| 1 MB | 1,000,000 | 1 MiB | 1,048,576 |
| 1 GB | 1,000,000,000 | 1 GiB | 1,073,741,824 |
| 1 TB | 10^12 | 1 TiB | 2^40 |

The names with an i (KiB, MiB, GiB, TiB) always mean powers of 1024. They were approved as an international standard in December 1998.

To compare a drive with a file size, check which kind of unit each program is using first. The gap grows with size: about 5% at MB, 7% at GB and 10% at TB.
