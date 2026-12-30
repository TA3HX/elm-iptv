# ELM IPTV for iPhone and iPad (in development)

- `src/commonMain`: the app itself (Kotlin, Compose Multiplatform), on top of the shared `core` module.
- `src/iosMain`: files and the bridge to Swift. `App/`: the Swift shell with VLCKit, and the UI test.
- `src/jvmTest`: tests that run on any computer. `./gradlew :ios:jvmTest -Dshots=DIR` also draws the screens.

The [iOS workflow](../.github/workflows/ios.yml) builds an unsigned `.ipa` and tries the app in the simulator.
On a Mac, run the workflow's steps by hand, then open `App/ELM.xcodeproj`.

M3U and Xtream Codes playlists, live channels, categories, favorites, recently watched, search, TV guide, archive,
films and series with "continue watching" and "watch later", subtitles from OpenSubtitles.com, IP cameras,
recording of the channel on screen, and backups that the TV and computer versions read too.

Not there: profiles, PIN, own lists, planned recordings (iOS stops apps in the background) and matching guide
channels by hand.
