---
id: file-systems
pack: Storage and backup
title: NTFS, exFAT and FAT32 compared
about: Which to pick for a drive, and their limits.
also: format, filesystem, USB stick, 4 GB limit, SD card, UDF
revision: 1
applies: Limits as documented by Microsoft for Windows, page dated March 2023
see: storage-units, backup-321, checksums
source: {"title": "File System Functionality Comparison", "by": "Microsoft Learn", "url": "https://learn.microsoft.com/en-us/windows/win32/fileio/filesystem-functionality-comparison", "seen": "2026-12-28"}
---
| | NTFS | exFAT | FAT32 |
|---|---|---|---|
| Largest file | 2^64 − 1 bytes | 2^64 − 1 bytes | 4 GiB |
| Keeps a journal | Yes, for file records | No | No |
| File permissions | Yes | No | No |
| Longest file name | 255 characters | 255 characters | 255 characters |

**If a copy stops on one large file,** check whether the drive is FAT32. It cannot hold a file of 4 GiB or more, however much space is free.

**Journal** means the file system records changes to its own file records before making them, so it can put them right after a power cut. It does not protect what is inside your files, and it is not a backup.

## Limits to know about
- These are the limits in Microsoft's documentation. A real file or volume may be limited sooner by the device or the operating system.
- The largest NTFS volume depends on its cluster size: 16 TB with 4 KB clusters and 256 TB with 64 KB clusters.
- Changing the file system by formatting erases the drive. Copy everything off and check the copy first.
