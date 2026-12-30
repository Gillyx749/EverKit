---
id: ports
pack: Networking
title: Common network ports
about: Which number belongs to which service.
also: TCP, UDP, port 443, port 22, firewall, SSH, HTTPS
revision: 1
applies: Registry updated 24 December 2026
see: private-addresses, dns-records
source: {"title": "Service Name and Transport Protocol Port Number Registry", "by": "IANA", "url": "https://www.iana.org/assignments/service-names-port-numbers", "seen": "2026-12-28"}
---
| Port | Service | Used for |
|---|---|---|
| 20, 21 | ftp-data, ftp | File transfer, not encrypted |
| 22 | ssh | Remote login and secure file copy |
| 25 | smtp | Mail between servers |
| 53 | domain | DNS lookups |
| 67 | bootps | DHCP, handing out addresses |
| 69 | tftp | Simple file transfer, often for network gear |
| 80 | http | Web pages, not encrypted |
| 123 | ntp | Setting the clock |
| 143 | imap | Reading mail |
| 161 | snmp | Monitoring network gear |
| 443 | https | Encrypted web pages |
| 445 | microsoft-ds | Windows file sharing |
| 853 | domain-s | Encrypted DNS |
| 993 | imaps | Reading mail, encrypted |
| 3389 | ms-wbt-server | Windows Remote Desktop |

## Ranges
- **0 to 1023:** system ports.
- **1024 to 49151:** registered for particular programs.
- **49152 to 65535:** never assigned. Programs borrow these for a short time.

A port number is only a convention. Any program can listen on any port, so an open port 443 does not prove there is a web server behind it.
