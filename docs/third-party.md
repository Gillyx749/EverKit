# Other people's code in EverKit

Versions are fixed in `gradle/libs.versions.toml`. These use the Apache License 2.0, apart from the ones that say otherwise.

- AndroidX: Activity, Lifecycle, Compose, Material 3, Material icons, CameraX (The Android Open Source Project)
- Material Icons, as pictures in `res/drawable/i_*.xml`, from @material-design-icons/svg (Google, Apache 2.0)
- Kotlin, kotlinx.coroutines, kotlinx.serialization (JetBrains)
- snakeyaml-engine, for YAML (SnakeYAML Engine authors)
- tomlj, for TOML (tomlj authors)
- ZXing core, for reading and drawing codes (ZXing authors)
- ANTLR 4 runtime, which tomlj needs (The ANTLR Project, BSD 3-Clause)
- Checker Framework qualifiers, which tomlj needs (MIT)

From FileForge, for files and media. **Some of these use the GPL 3.0**, so EverKit as a whole is shared under the GPL 3.0. See `LICENSE`.

- FFmpeg with x264 and x265, and youtubedl-android 0.18.1, which also carries Python (GPL 3.0; Python has the PSF License)
- yt-dlp (Unlicense) and QuickJS (MIT)
- PDFBox-Android 2.0.27.0 (Apache 2.0), with Bouncy Castle (MIT)
- Tesseract4Android 4.9.0, Tesseract and its language files (Apache 2.0), Leptonica (BSD 2-Clause)
- AndroidX Room, Navigation, DataStore and WorkManager (Apache 2.0)

From GillCentre and Burner:

- llama.cpp (MIT), from llama-cpp-python 0.3.38. Its licence text is in the app
- Block list for ads and trackers, by its own licence, which is in the app (`blocklist-license.txt`)

In EverKit Web:

- marked (MIT), DOMPurify (Apache 2.0 or MPL 2.0), yauzl, yazl, pend and buffer-crc32 (MIT)
- Its Docker image is built on the official Node.js image, which has Node.js (MIT and others) and Alpine Linux in it

Used only for tests and not in the app: JUnit 4 (Eclipse Public License 1.0), Robolectric (MIT), AndroidX Test (Apache 2.0).

## Where the source of the ready-made parts is

- FFmpeg, Python and the downloader's wrapper: [youtubedl-android](https://github.com/JunkFood02/youtubedl-android) 0.18.1, taken from Maven Central. Its FFmpeg and Python are builds of the [Termux packages](https://github.com/termux/termux-packages).
- `libffextra.zip.so`: small support libraries FFmpeg needs (OpenSSL, Expat, the C++ runtime and two Android helpers).
- `libllama-server.so`: built by `gillcentre/engine/build.sh`, which names the exact source.
- yt-dlp: [yt-dlp/yt-dlp](https://github.com/yt-dlp/yt-dlp). Tesseract4Android: [adaptech-cz/Tesseract4Android](https://github.com/adaptech-cz/Tesseract4Android) 4.9.0.
