# Changelog

## 1.2.1

- **Linux:** without VLC installed the app no longer hangs on start; it says that VLC is missing.

## 1.2.0

- **iPhone and iPad:** a first version, with nearly everything the TV app has. It is not in the App Store: the
  unsigned `.ipa` on the Releases page has to be signed with your own Apple account (for example with Sideloadly).
  iOS stops apps in the background, so planned and series recordings are not there, only recording what is on.
- **Windows and Linux** now have what the TV app has: recording every episode of a series, "continue watching",
  the next episode by itself, starting a programme over, going on from the archive after a longer pause, typing
  channel numbers, the look of subtitles, hiding, locking and sorting film and series categories, account
  details, a connection test, opening a stream in another player, continuing the last channel on start and
  refreshing the playlist by itself.
- **Backups** carry the profiles and the locked film and series categories between all versions.
- **Fixes on Windows and Linux:** "Play from the start" really starts at the beginning, and refreshing the
  playlist refreshes films and series too.
- **Safer phone page (Android):** sending a backup from a phone has to be confirmed on the TV, the page closes by
  itself after 10 minutes, and backups are only downloaded encrypted.
- **Fixes** from a review of the whole code: more careful handling of damaged lists, guides, backups and updates.

## 1.1.5

- **Default subtitle language:** choose it once in Settings; films and episodes open with subtitles in that
  language when they have them. Live channels are not affected.
- **Subtitles from the internet on Windows and Linux:** search OpenSubtitles.com from the subtitle menu of a
  film or episode, shift them in time, and find them again the next time you open that film.
- **External player (Android):** films and episodes can always open in a player you choose, with a separate
  switch for live channels. If that player is no longer installed, ELM plays the film itself. ELM cannot know
  where you stopped in the other player.
- **Windows and Linux player:** the audio, subtitle and options menus no longer open behind the picture, and
  track names show Turkish and other non-English letters correctly.

## 1.1.4

- **Subtitles from the internet (Android):** while a film or episode plays, the CC button or Menu → Subtitles
  searches OpenSubtitles.com, first in the app's language; other languages and another name can be chosen.
  Subtitles can be shifted in time while watching and are kept for that film. A few downloads a day work
  without an account; signing in with your own free account allows more. Only the title, year or TMDB number,
  episode and language are sent, and only when you search.
- **Film player:** up and down on the remote reach the subtitle and settings buttons again. The gear opens the
  full menu (audio, subtitles, speed, picture, external player), also on remotes without a menu key.

## 1.1.3

- **Recordings:** planned recordings start on time in the background on Android 13 and later, and again after
  a restart on Android 15; if Android refuses, a notification offers to start them. A full storage or
  Android's daily background limit ends a recording cleanly instead of leaving it "running".
- **Privacy:** logins in short stream addresses (`http://host/user/password/123`) are hidden in error logs too.

## 1.1.2

- **Cameras:** when a camera refuses the user name or password, the player says so (RTSP 401) instead of
  "No connection", and stops asking again; a wrong stream name (404) is named too, also in multiview.
- **Look:** the navy brand glow is now behind every menu screen (home, guide, films, series, search,
  playlists, profiles, recordings, backup, welcome), darker and with a fainter emblem.

## 1.1.1

- **Add cameras by address:** a new kind of list, "IP camera", takes a name and an `rtsp://` address per
  camera; no IPTV account is needed and nothing is downloaded. The addresses stay on the device (and in
  backups), logins are hidden on screen, and the picture comes straight from the camera. Also on Windows
  and Linux.
- **Settings:** a navy background with a soft blue glow and the emblem.

## 1.1.0

- **IP cameras:** `rtsp://` links in an M3U list play like channels (picture and sound over TCP), also in
  multi-view; passwords in such addresses are hidden in logs.
- **Phones and tablets:** on-screen buttons in the live player; a tappable channel list with ‹ › for
  categories; picture-in-picture when Home is pressed (Android 8+); brightness and volume by sliding along
  the left and right screen edges; the welcome screen is one scrolling column on upright phones.
- **Windows and Linux:** notice when a newer version is out; player options (picture, speed, audio delay,
  sleep timer); hiding channels and categories; channel and category order; programme search; guide time
  shift; "Are you still there?"; a local error log; backups (optionally with a password, TV backups can be
  restored too); own channel lists; watch later; matching a channel to the guide by hand; programme
  reminders; recording; profiles, a kids profile and a parental PIN; multi-view with up to four channels.
- Links point to the renamed GitHub account (TA3HX).

## 1.0.1

- The page a phone opens to send or download backups (Settings -> Accounts and system -> Backup) has a
  new design and clearer text; the password field hides what you type.
- The website (elm.monster) has new text and colours.

## 1.0 — first public release

ELM IPTV is an IPTV player for Fire TV and Android TV, built for the remote control, that also runs on
Android phones and tablets, Windows and Linux. It plays your own Xtream Codes or M3U playlists; it
provides no content.

## Before 1.0 (summary)

- **0.9.29 – 0.9.36:** phones and tablets in the same app; Windows and Linux versions; updates from the
  project's own server; the picture comes back on its own when it freezes while the sound plays; a hard
  limit on buffered data so long viewing cannot fill the memory; the error log says why a stream
  dropped; reconnecting stops, with an explanation, when the provider keeps closing the stream (another
  device on the same account); "Support ELM IPTV" in About with a QR code.
- **0.9.24 – 0.9.28:** live preview on the home screen with stream details; seamless switch between the
  preview and full screen; sound profile and decoder details; more film and series sorting; subtitle
  language labels; the channel list wraps from the last channel to the first; masked addresses and
  passwords in logs; hardened home-network page.
- **0.9.16 – 0.9.23:** headers and screens stay usable at every text size; text size changes must be
  confirmed; "Are you still there?" question before playback stops; TV guide edge keys; in-app updates;
  logos cached and quicker; memory and error logs for long-run diagnosis; finishing "Change order" no
  longer opens the channel.
- **0.9.10 – 0.9.15:** backup transfer from a phone on the home network (optional password); account
  details; settings in sections; film and series sorting; Turkish-aware search; daily background
  update; PIN attempt limit; automatic reconnect; audio delay; guide matching by hand; archive entry;
  clock in the header.
- **0.9.0 – 0.9.9:** profiles and kids profile; series recording; external player; multi-view; continue
  watching and watchlist; adjustable interface size; remote-friendly text fields; own channel order.
- **0.5 – 0.8:** parental lock and hidden channels; FFmpeg audio decoders (AC3, E-AC3, DTS); recordings;
  recently watched; adult category lock; programme search; frame-rate matching; start over.
- **0.1 – 0.4:** live TV with Xtream Codes and M3U; TV guide (XMLTV); reminders; catch-up; films and
  series; next episode.
