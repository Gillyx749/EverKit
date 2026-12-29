---
id: checksums
pack: Commands
title: Check that a file copied correctly
about: Commands that prove a copy is identical.
also: SHA-256, hash, verify, sha256sum, corrupt
revision: 1
applies: Commands run and checked with GNU coreutils 9.4
see: backup-321, linux-files, robocopy
source: {"title": "sha256sum(1)", "by": "Linux man-pages, GNU coreutils", "url": "https://man7.org/linux/man-pages/man1/sha256sum.1.html", "seen": "2026-12-28"}
---
A checksum is a short fingerprint of a file. If one byte changes, the fingerprint changes.

## Linux
Record it before you copy:

```
sha256sum notes.txt > list.txt
```

Check it afterwards, in the folder with the copy:

```
sha256sum --check list.txt
```

It says `notes.txt: OK`, or `notes.txt: FAILED` with a warning at the end.

## What it does not prove
- A match shows that two files are the same, not that either is good. A damaged file copies perfectly.
- A checksum published beside a download catches damage on the way. It does not catch someone who could change both the file and the page.
