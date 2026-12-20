# Changelog

**English** · [Polski](CHANGELOG.pl.md)

Notable changes, newest first. There are no releases yet, so entries are grouped by date.

## 2026-12-20

### Changed

- Both apps are rewritten from Java to Kotlin with the same behaviour, texts and saved settings. The build uses a pinned Kotlin compiler and R8; see [build](docs/build.md).

## 2026-12-19

### Added

- `tools/find-tv.py` finds Android TVs on the local network (ADB and Cast ports) and prints the `TV=` value.
- `tools/debloat/debloat.sh` saves the TV's package state in `tools/debloat/backup/` before changing anything, skips packages the TV does not have, supports `DRY_RUN=1`, and checks afterwards that every package really is disabled. Before, success was taken from the command output, so a package the system refused to disable went unnoticed.
- Rain and snow alert for the next 6 hours: on the screensaver, under the bell and in the ticker ([#2](https://github.com/tslowinski/LiteTV/pull/2)).
- Screensaver: today hour by hour, a 7-day forecast, photo captions and dimming from 23:00 to 6:00 ([#1](https://github.com/tslowinski/LiteTV/pull/1)).
- About 190 more landmark photos, downloaded once from Wikimedia Commons ([#1](https://github.com/tslowinski/LiteTV/pull/1)).
- GitHub Actions build of both apps, this changelog and screenshots in the README.

### Fixed

- `tools/debloat/debloat.sh` and `restore.sh` could stop after the first package of the list: `adb shell` inside a `while read` loop can read the rest of the list from standard input, and the script still ended without an error. Each `adb` call now gets `</dev/null`.
- `tools/debloat/restore.sh` also re-enables packages that earlier runs disabled, even if they were later removed from the list, and reports any that stayed disabled.
- After an app update, the previous app could stay visible on top of the home screen.

### Changed

- `tools/install.sh` sets the LiteTV screensaver; the TCL debloat list also disables the Google screensaver and Assistant ([#1](https://github.com/tslowinski/LiteTV/pull/1)).

## 2026-12-18

### Added

- LiteTV Launcher, LiteTV Pilot, the Protect TV camera preview patch, and the install and debloat scripts.
- Light screensaver with landmark photos, a clock and the current weather.
