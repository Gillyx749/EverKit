---
id: subnet-sizes
pack: Networking
title: Subnet masks and how many devices fit
about: From /8 to /32, with the number of devices.
also: CIDR, netmask, 255.255.255.0, /24, subnet, prefix
revision: 1
applies: IPv4
see: private-addresses
formula: {"id": "addresses", "title": "Addresses in a prefix", "expression": "2^(32-p)", "result": "Addresses", "unit": "", "variables": [{"symbol": "p", "name": "Prefix length", "unit": "", "min": 0, "max": 32, "whole": true}], "example": {"p": 26}, "expected": 64}
source: {"title": "RFC 4632: Classless Inter-domain Routing", "by": "IETF", "url": "https://rfc-editor.org/rfc/rfc4632", "seen": "2026-12-28"}
source: {"title": "Understanding CIDR Subnet Mask Notation", "by": "Netgate", "url": "https://docs.netgate.com/pfsense/en/latest/network/cidr.html", "seen": "2026-12-28"}
---
The number after the slash says how many bits at the front of the address are fixed. The rest are free for devices.

| Prefix | Mask | Addresses | For devices |
|---|---|---|---|
| /8 | 255.0.0.0 | 16,777,216 | 16,777,214 |
| /16 | 255.255.0.0 | 65,536 | 65,534 |
| /20 | 255.255.240.0 | 4,096 | 4,094 |
| /22 | 255.255.252.0 | 1,024 | 1,022 |
| /23 | 255.255.254.0 | 512 | 510 |
| /24 | 255.255.255.0 | 256 | 254 |
| /25 | 255.255.255.128 | 128 | 126 |
| /26 | 255.255.255.192 | 64 | 62 |
| /27 | 255.255.255.224 | 32 | 30 |
| /28 | 255.255.255.240 | 16 | 14 |
| /29 | 255.255.255.248 | 8 | 6 |
| /30 | 255.255.255.252 | 4 | 2 |
| /31 | 255.255.255.254 | 2 | 2, links between two devices only |
| /32 | 255.255.255.255 | 1 | 1 |

Two addresses are normally lost: the first names the network and the last reaches everyone on it. The router also needs one of the rest.

**Example:** 192.168.1.0/24 covers 192.168.1.0 to 192.168.1.255, so devices can use .1 to .254.
