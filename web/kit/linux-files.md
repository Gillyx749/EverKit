---
id: linux-files
pack: Commands
title: Linux: find files and what is using space
about: Commands to search for files and free up space.
also: df, du, find, grep, disk full, large files
revision: 1
applies: GNU tools on Linux. Android and macOS versions have fewer options
see: checksums, storage-units
source: {"title": "df(1)", "by": "Linux man-pages, GNU coreutils", "url": "https://www.man7.org/linux/man-pages/man1/df.1.html", "seen": "2026-12-28"}
source: {"title": "du(1)", "by": "Linux man-pages, GNU coreutils", "url": "https://man7.org/linux/man-pages/man1/du.1.html", "seen": "2026-12-28"}
source: {"title": "find(1)", "by": "Linux man-pages, GNU findutils", "url": "https://man7.org/linux/man-pages/man1/find.1.html", "seen": "2026-12-28"}
source: {"title": "grep(1)", "by": "Linux man-pages, GNU grep", "url": "https://man7.org/linux/man-pages/man1/grep.1.html", "seen": "2026-12-28"}
---
| Question | Command |
|---|---|
| How full are my drives? | `df -hT` |
| How big is this folder? | `du -sh photos` |
| Which folder is biggest? | `du -h --max-depth=1 .` |
| Where are the large files? | `find . -type f -size +100M` |
| Which files contain a word? | `grep -rin "word" .` |

`df` counts the whole file system and `du` adds up files, so they rarely agree exactly.

## Reading the options
- `-h` shows sizes such as 2.9M instead of a count of blocks. Both use powers of 1024.
- `-T` adds the kind of file system.
- In `grep`, `-r` looks inside folders, `-i` ignores capitals and `-n` shows line numbers.

> **Look before you delete.** `find` can delete what it finds. Run it without that first and read the list. `rm -r` removes a folder and everything in it, with no recycle bin.
