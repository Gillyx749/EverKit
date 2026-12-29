# EverKit

**Beta testers: start with [BETA-TESTING.md](BETA-TESTING.md).** The app is on the Releases page.

A native Android app that keeps everything you make in one folder you own. Kotlin and Jetpack Compose.

- `core/` vault format, safe saves and the list of working features. Plain Kotlin with no Android code, so it can be tested on any computer.
- `app/` the Android app: folder access, search index and screens.
- `forge/` file, PDF, picture, sound and video tools.
- `budget/` budgeting.
- `gillcentre/` sensors, sleep sounds, media, private browser and offline AI.
- `docs/` vault format and the list of other people's code.

## Build
Needs JDK 17 or later and the Android SDK (platform 36, build tools 36.0.0). Set `ANDROID_HOME`, then:

    ./gradlew :core:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug

The APK is written to `app/build/outputs/apk/debug/`. Set `EVERKIT_TEST_KEYSTORE` to the shared test key, or the APK will not install over earlier test builds.
That key is for test builds only. A final release needs its own private key.

## Licence
GPL 3.0, because the app includes GPL parts. See [LICENSE](LICENSE) and [docs/third-party.md](docs/third-party.md).
