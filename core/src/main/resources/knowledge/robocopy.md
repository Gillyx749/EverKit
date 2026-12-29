---
id: robocopy
pack: Commands
title: Robocopy: copy folders on Windows
about: Copy and mirror folders, with a safe preview first.
also: copy, mirror, Windows, backup, command prompt, sync
revision: 1
applies: Windows. Not run by EverKit: written from Microsoft documentation dated March 2025
see: backup-321, checksums
source: {"title": "robocopy", "by": "Microsoft Learn", "url": "https://learn.microsoft.com/en-us/windows-server/administration/windows-commands/robocopy", "seen": "2026-12-28"}
---
Preview first. `/L` lists what would happen and changes nothing.

```
robocopy "D:\Photos" "E:\Photos" /E /L
```

Then copy, with two quick retries instead of the very patient default:

```
robocopy "D:\Photos" "E:\Photos" /E /R:2 /W:5
```

| Option | What it does |
|---|---|
| /E | Include subfolders, even empty ones |
| /S | Include subfolders, but not empty ones |
| /L | List only |
| /XO | Skip files that are older than the copy |
| /XD name | Leave out folders |
| /XF name | Leave out files |
| /R:n /W:n | Retries, and seconds between them. The default is 1,000,000 retries, 30 seconds apart |
| /MT:n | Copy several files at once, 8 unless you say otherwise |
| /Z | Can carry on after a break in the network |
| /LOG:file | Write a log, replacing an old one |

> **/MIR and /PURGE delete.** They remove anything in the destination that is not in the source. If the source is the wrong folder or an empty one, the copy is emptied. Always run it with /L first.

## Did it work?
The exit code tells you. From 0 to 7 nothing failed. **8 or more means at least one file was not copied.** In the Command Prompt, `echo %ERRORLEVEL%` straight afterwards shows it.
