# Piano Master

[简体中文](README.md) · **English** · [Website](https://piano-master-app.github.io/piano-master/en/)

A piano learning app for Android, designed for tablets in landscape and usable on phones. It’s free and open source, with no accounts, no ads and no server. It only uses the network to sync with a paired Mac on your home network.

The app is in English and Chinese. Most of the documentation is in Chinese.

![Daily plan](docs/images/home.png)
![Practising with staff notation and falling notes](docs/images/practice.png)

**Download**: [latest APK](https://github.com/piano-master-app/piano-master/releases/latest) (Android 10 or later) · [course packs](https://github.com/piano-master-app/piano-master-courses/blob/main/README.en.md) · [Mac app](https://github.com/piano-master-app/piano-master-mac/blob/main/README.en.md)

This is an early version. Most features work, but no piano teacher has checked the lessons or hand positions yet, and it’s only been tested with a few digital pianos.

## Features

### For beginners

1. **First launch**: asks about your level and your instrument, connects the piano and has you press a key to confirm, sets a daily goal, then goes straight to the first lesson. Every step can be skipped.
2. **First lesson**: play around on the keys, then learn posture, hand shape and finger numbers, and finish by playing a tune on three black keys.
3. **Every day**: the home screen shows a plan for the day (warm-up, reviews that are due, a new lesson, the piece you are learning, note reading) that fits the time you set. Finished items are ticked off.
4. **Learning a piece**: it is split into sections, and each one goes through listening, right hand, left hand, hands together slowly, and playing along at 60%. Then you join the sections and speed up. Repeated sections are not taught twice.
5. **When it goes wrong**: you get one specific suggestion with a button to act on it, such as slowing down, going back to untimed practice, practising only the bars with the most mistakes, or checking that the piano is connected.
6. **Progress**: practice history, streaks and a daily reminder, which is skipped once you have met your goal.

If you already play, you can choose a later starting point, mark lessons as known, or skip the sections and practise a piece freely.

### Everything else

- **Beginner course**: 8 units, 23 lessons. Finished lessons come back for review after 1, 3, 7, 16 and 35 days.
- **Course packs**: lessons (text plus scores) in a single `.pmcourse` file that you can import, export, share, or build from your own library. Packs sync with a paired Mac, and the ones you are studying appear in the daily plan. [Ready-made packs](https://github.com/piano-master-app/piano-master-courses/blob/main/README.en.md) include Beyer and Czerny Op. 599. Format: [docs/course-format.md](docs/course-format.md) (Chinese)
- **Score import**: MuseScore 1–4 (mscz, mscx), MusicXML (mxl, musicxml) and MIDI (mid), several files at once
- **Score export**: standard mxl that MuseScore opens directly; also the format shared with the Mac app. See [docs/score-format.md](docs/score-format.md) (Chinese)
- **Scores from photos**: take or pick a photo and mark the area; the paired Mac recognises it and the score comes back to your library. If the Mac is offline, the photo waits until it is back.
- **Sync with a Mac**: found automatically on the local network and paired by comparing a 6-digit code; everything after that is encrypted. Scores, practice time, progress, today's plan and learning settings are merged. See [docs/sync-protocol.md](docs/sync-protocol.md) (Chinese)
- **USB MIDI**: digital pianos and MIDI keyboards are detected when plugged in. Latency can be calibrated, and the accompaniment can be played through the piano.
- **Three practice modes**: listen; wait (the music moves on when you play the right note); and play along (scored on timing)
- **Two views**: staff notation and falling notes, separately or together. Note names can be shown as letters or solfège.
- **Focused practice**: hands separately, any tempo, looping a passage, automatic speed-up, and per-bar statistics with one tap to repeat the weak spots
- **Key hints**: always on, only when you are stuck, or off
- **Hand demo**: 3D hands show how to play, from three angles. On by default when listening and in slow practice. See [docs/hand-motion.md](docs/hand-motion.md) (Chinese)
- **Suggested fingering** for scores that have none, on key notes only or on all of them
- **Light and dark themes**, following the system or fixed; the score changes too
- **English and Chinese**, following the system or chosen in Settings, including the lessons and built-in pieces
- **Also**: note-reading drills, chord recognition, scales and Hanon

## Project layout

| Path | Contents |
|---|---|
| `score/` | Pure Kotlin, no Android dependency: score parsing, playback timeline, judging, fingering, section learning, daily plan, built-in pieces and lessons |
| `sync/` | Pure Kotlin: pairing with the Mac, encrypted transport, data merging. The Mac app has a Swift implementation, and both are checked against the data in `docs/sync-vectors` |
| `app/` | UI, MIDI, sound, storage, daily reminder, and the connection to the Mac (`data/MacLink.kt`) |
| `app/src/main/assets/engraver/` | The web page that displays scores, engraved by Verovio |
| `docs/score-format.md`, `docs/course-format.md`, `docs/sync-protocol.md` | Score format, course pack format and sync protocol shared with the Mac app. Change them in both repositories |
| `tools/omr/` | Experiments and findings on score recognition, for reference by the Mac app |
| `site/` | The website, one page each in Chinese and English. Published by GitHub Actions on push to main |
| `app/src/debug/` | Debug builds only: a virtual MIDI keyboard, and a way to set the Mac's address by hand (the emulator can't receive local broadcasts) |

Every format is first read into the same `Score`. `Timeline` then expands repeats, joins ties and converts to milliseconds. `PracticeSession` only does the judging and knows nothing about threads, sound or UI, so it can be unit-tested directly. A new import source only needs to produce a `Score` or MusicXML.

### Text and languages

Text in the code is written in Chinese and wrapped in `t("…")`, which looks up the translation. The English text is in two JSON files: `score/src/main/resources/lang/content.en.json` (lessons, pieces and practice logic, shared with the Mac app) and `app/src/main/resources/lang/app.en.json` (the interface). `LangTest` checks that nothing is missing. To add a language, see [CONTRIBUTING.md](CONTRIBUTING.md).

### UI colours

All colours live in `ui/Theme.kt`; don't hard-code them in screens. `Palette` follows the light or dark theme. `Fixed` never changes and is only for piano keys, falling notes and illustrations. Blue is the right hand, orange the left, green correct and red wrong, everywhere in the app, which is why it doesn't take colours from the wallpaper. Anything tappable is at least 48 dp. `engraver.css` is identical to `practice.css` in the Mac app; change them together.

## Build and test

You need JDK 21 (bundled with Android Studio) and Android SDK 36.

```bash
./gradlew :app:assembleDebug          # debug build; its app ID ends in .debug, so it installs next to the release build
./gradlew :app:assembleRelease        # release build
./gradlew :score:test :sync:test :app:testDebugUnitTest    # unit tests

# check importing with your own scores (read-only)
./gradlew :score:test -PscoreDir="<folder with scores>"
```

Tests against the real Mac app are started by `scripts/synctest.sh` in the [Mac repository](https://github.com/piano-master-app/piano-master-mac).

Release signing: create `keystore.properties` in the project root with `storeFile`, `storePassword`, `keyAlias` and `keyPassword`. Debug and release builds both use it. Without the file, both fall back to the debug key, which is only suitable for your own devices.

Without a MIDI keyboard, debug builds can use a virtual one:

```bash
adb shell am broadcast -n app.pianomaster.debug/app.pianomaster.debug.VirtualKeyboardControl --es do enable
adb shell am broadcast -n app.pianomaster.debug/app.pianomaster.debug.VirtualKeyboardControl --es play "0:60+48,600:62"
```

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md) (Chinese). Issues in English are welcome. What helps most: piano teachers' opinions on the lessons and hand motion, and reports from different pianos and tablets.

## License

Copyright (C) 2026 xVanTuring. Released under [GPL-3.0](LICENSE) or later, with no warranty.

Third-party works and their licenses are listed in [NOTICE.txt](app/src/main/assets/licenses/NOTICE.txt) and in the app under Settings → Open-source licenses: Verovio (LGPL-3.0), Salamander Grand Piano (CC BY 3.0), Bravura (OFL 1.1), OpenPiano (MIT), the hand model (CC0), AndroidX and Kotlin (Apache-2.0).

Scores and course packs that you make or export with this app are yours and are not covered by this license.
