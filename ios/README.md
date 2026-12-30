# ELM IPTV for iPhone and iPad

- `src/commonMain`: the app itself (Kotlin, Compose Multiplatform), on top of the shared `core` module.
- `src/iosMain`: files and the bridge to Swift. `App/`: the Swift shell with VLCKit, and the UI test.
- `src/jvmTest`: tests that run on any computer. `./gradlew :ios:jvmTest -Dshots=DIR` also draws the screens.

The [iOS workflow](../.github/workflows/ios.yml) builds an unsigned `.ipa` and tries the app in the simulator.
On a Mac, run the workflow's steps by hand, then open `App/ELM.xcodeproj`.

It has what the TV version has, as far as iOS allows: M3U and Xtream Codes playlists, live channels, favorites and own
lists, guide, archive, films and series, subtitles from OpenSubtitles.com, IP cameras, up to four channels side by
side, profiles and PIN, reminders, recording of the channel on screen, other players, and the shared backups.

Not there, because iOS stops apps in the background or does not let them: planned and series recordings, refreshing
while the app is closed, matching the screen's refresh rate, and installing its own updates (the app only says that a
new version is out).
