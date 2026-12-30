# ELM IPTV for iPhone and iPad (in development)

- `src/commonMain`: the app itself (Kotlin, Compose Multiplatform), on top of the shared `core` module.
- `src/iosMain`: files and the bridge to Swift. `App/`: the Swift shell with VLCKit, and the UI test.
- `src/jvmTest`: tests that run on any computer. `./gradlew :ios:jvmTest -Dshots=DIR` also draws the screens.

The [iOS workflow](../.github/workflows/ios.yml) builds an unsigned `.ipa` and tries the app in the simulator.
On a Mac, run the workflow's steps by hand, then open `App/ELM.xcodeproj`.

First version: M3U and Xtream Codes playlists, live channels, categories, favorites, recently watched, search,
audio and subtitle choice, full screen. Not there yet: guide, films and series, archive, online subtitles,
IP cameras, backup, recordings.
