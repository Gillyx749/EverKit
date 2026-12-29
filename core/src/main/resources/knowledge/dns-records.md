---
id: dns-records
pack: Networking
title: DNS record types
about: What A, MX, TXT and the other records are for.
also: A record, AAAA, CNAME, MX, TXT, nameserver, domain
revision: 1
applies: Registry updated 7 December 2026
see: ports
source: {"title": "Domain Name System (DNS) Parameters", "by": "IANA", "url": "https://www.iana.org/assignments/dns-parameters/dns-parameters.xhtml", "seen": "2026-12-28"}
source: {"title": "Fix Wi-Fi connection issues in Windows", "by": "Microsoft Support", "url": "https://support.microsoft.com/kb/2779064", "seen": "2026-12-28"}
---
| Type | Number | What it holds |
|---|---|---|
| A | 1 | An IPv4 address |
| AAAA | 28 | An IPv6 address |
| CNAME | 5 | Another name this one is an alias for |
| MX | 15 | Where mail for the domain goes |
| TXT | 16 | Free text, often used to prove you own a domain |
| NS | 2 | The name servers in charge of the domain |
| SOA | 6 | The start of the domain's records |
| PTR | 12 | A name for an address, the reverse of A |
| SRV | 33 | Which server offers a service |
| CAA | 257 | Who may issue certificates for the domain |
| DS | 43 | Links a signed domain to the one above it |
| DNSKEY | 48 | A key for checking signed records |
| HTTPS | 65 | Connection details for a website |

Answers are remembered for a while by devices and servers on the way, so a change does not show everywhere at once. On Windows, `ipconfig /flushdns` clears what your own computer remembers.
