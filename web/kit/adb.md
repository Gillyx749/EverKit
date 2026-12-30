---
id: adb
pack: Commands
title: ADB: work with an Android phone from a computer
about: Install apps, copy files and read logs from a PC.
also: Android, USB debugging, install APK, logcat, sideload
revision: 1
applies: Not run by EverKit: written from the official documentation
see: checksums
source: {"title": "Android Debug Bridge (adb)", "by": "Android Developers", "url": "https://developer.android.com/tools/adb.md", "seen": "2026-12-28"}
source: {"title": "adb(1) manual page", "by": "Arch Linux", "url": "https://man.archlinux.org/man/adb.1", "seen": "2026-12-28"}
---
Turn on USB debugging in the phone's developer options, connect it, and accept the prompt on the phone.

```
adb devices
```

It should say `device` beside the phone. `unauthorized` means the prompt on the phone has not been accepted.

| Command | What it does |
|---|---|
| adb devices -l | List what is connected, with details |
| adb -s SERIAL … | Choose one phone when several are connected |
| adb install app.apk | Install an app |
| adb install -r app.apk | Update an app and keep its data |
| adb push file /sdcard/ | Copy to the phone |
| adb pull /sdcard/file . | Copy from the phone |
| adb logcat | Show the phone's running log |
| adb shell | Open a command line on the phone |
| adb kill-server | Stop adb, to start afresh |

> **Uninstalling removes an app's data.** `adb uninstall -k` keeps the data and cache folders. If an update is refused because the signature differs, do not uninstall until you have exported what is in the app.

Turn USB debugging off again when you have finished. A computer you have authorised can do a great deal to the phone.
