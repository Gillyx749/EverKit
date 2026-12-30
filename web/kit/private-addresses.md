---
id: private-addresses
pack: Networking
title: IP addresses with special meanings
about: Private, local and reserved ranges, and what they mean.
also: private IP, 192.168, 10.0.0.0, localhost, 169.254, link local, loopback, CGNAT
revision: 1
applies: IPv4. Registry updated 8 December 2026
see: subnet-sizes, ports, wifi-windows
source: {"title": "IANA IPv4 Special-Purpose Address Registry", "by": "IANA", "url": "https://www.iana.org/assignments/iana-ipv4-special-registry/iana-ipv4-special-registry.xhtml", "seen": "2026-12-28"}
---
Some IPv4 addresses are set aside and are never used by a public website.

| Range | Meaning |
|---|---|
| 10.0.0.0/8 | Private network |
| 172.16.0.0/12 | Private network, 172.16 to 172.31 |
| 192.168.0.0/16 | Private network |
| 100.64.0.0/10 | Shared space inside an internet provider |
| 127.0.0.0/8 | This device itself |
| 169.254.0.0/16 | Link local |
| 192.0.2.0/24, 198.51.100.0/24, 203.0.113.0/24 | Examples in documents |
| 255.255.255.255 | Everyone on this network |

## What this tells you
- **169.254.x.x on your device** usually means it asked for an address and nobody answered. Look at the router or the cable, not the website.
- **100.64 to 100.127 as your router's outside address** usually means your provider shares one public address between customers, so opening a port on your router will not make it reachable from outside.
- **Two private networks with the same range** cannot be joined cleanly by a VPN. Change one of them.
