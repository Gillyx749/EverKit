<p align="center"><img src="docs/images/icon.png" width="128" alt="EverKit icon"></p>
<h1 align="center">EverKit</h1>
<p align="center">Your projects, notes, tools and know-how in one Android app that works offline.</p>

EverKit keeps track of what you are making, fixing and looking after. Everything you add is saved as ordinary files in one folder on your phone, so you can copy it, back it up and move it to a new phone. There is no account and no advertising, and it only goes online when you start something that needs to.

**This is a beta.** Get the app from [Releases](https://github.com/Gillyx749/EverKit/releases), and read [BETA-TESTING.md](BETA-TESTING.md) first. It needs Android 10 or later on a 64-bit ARM phone.

**There is also [EverKit Web](web/README.md)**, for your own server. It shows the same projects in a browser, and the phone app can send and sync projects with it. It is optional: the phone app works fully without it.

| Home | Add something new | Tools | Pick a tool for a file |
|---|---|---|---|
| <img src="docs/images/home.png" width="200" alt="Home page with projects and to-dos"> | <img src="docs/images/add.png" width="200" alt="Choices such as note, photo and measurement"> | <img src="docs/images/tools.png" width="200" alt="Tools in categories"> | <img src="docs/images/file.png" width="200" alt="PDF tools that suit a file"> |

| Knowledge | Budget | Graphs | Sleep |
|---|---|---|---|
| <img src="docs/images/knowledge.png" width="200" alt="Built-in articles by subject"> | <img src="docs/images/budget.png" width="200" alt="Budget with sample data"> | <img src="docs/images/graph.png" width="200" alt="Graph of a parabola"> | <img src="docs/images/sleep.png" width="200" alt="Sleep sounds and alarm"> |

*The screenshots use made-up sample data.*

![EverKit Web, on a computer and on a narrow screen](docs/images/web.png)

*EverKit Web, also with sample data.*

## EverKit Web in Docker

The image is `ghcr.io/gillyx749/everkit-web:1.1.1`, and the YAML for Portainer or Docker Compose is [web/stack.yml](web/stack.yml). [web/README.md](web/README.md) has the steps.

## What it does

- **Projects and information:** projects with costs and a log, notes, to-dos with reminders, equipment, home inventory, a journal and habits. Link things together and search everything at once.
- **Quick capture:** one button adds a note, photo, measurement, recording or scanned code, then asks where it belongs.
- **File tools:** merge, split and convert PDFs, pictures, sound and video, read text from pictures, encrypt files and download videos.
- **Everyday and workshop tools:** calculators, unit converter, timers, codes, graphs, electronics, networking and text tools.
- **Knowledge:** short articles with their sources, some with calculators, and step-by-step fault finding. You can add your own.
- **Budget:** bills, pay, buckets and what is safe to spend.
- **Phone extras:** sensors, level, ruler, sleep sounds, media player, Bluetooth remote, private browser and an AI chat that runs on the phone once you add a model file.
- **Your own server, if you want one:** send a project from the phone, sync changes both ways, archive finished projects and store sealed backups there. Nothing syncs until you connect it.
- **Looking after your data:** backup and restore, earlier versions of notes, a bin for deleted things, and private notes locked with a passphrase.

## What is in the code

- `core/` vault format, safe saves and the list of working features. Plain Kotlin with no Android code, so it can be tested on any computer.
- `app/` the Android app: folder access, search index and screens. Kotlin and Jetpack Compose.
- `forge/` file, PDF, picture, sound and video tools.
- `budget/` budgeting.
- `gillcentre/` sensors, sleep sounds, media, private browser and offline AI.
- `web/` EverKit Web: the server, its pages, the Dockerfile and the YAML.
- `docs/` [how the vault folder is laid out](docs/vault-format.md) and [other people's code](docs/third-party.md).

## Build
Needs JDK 17 or later and the Android SDK (platform 36, build tools 36.0.0). Set `ANDROID_HOME`, then:

    ./gradlew :core:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug

The APK is written to `app/build/outputs/apk/debug/`. Set `EVERKIT_TEST_KEYSTORE` to the shared test key, or the APK will not install over earlier test builds.
That key is for test builds only. A final release needs its own private key.

## Licence
GPL 3.0, because the app includes GPL parts. See [LICENSE](LICENSE) and [docs/third-party.md](docs/third-party.md).
