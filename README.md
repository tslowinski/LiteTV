# LiteTV Launcher

**English** · [Polski](README.pl.md)

A light home screen and remote-control helper for slow Android TV sets. Built and tested on a TCL 58V6B (Android TV 11, 2 GB RAM, 32-bit Realtek SoC); most of it works on other Android TV 11+ sets.

**Status:** used daily on one TV. No releases yet: build the APKs from source. Default branch: `main`. Changes: [changelog](CHANGELOG.md).

[![Build](https://github.com/tslowinski/LiteTV/actions/workflows/build.yml/badge.svg)](https://github.com/tslowinski/LiteTV/actions/workflows/build.yml)

| Home screen with a rain alert | Screensaver |
|---|---|
| ![Home screen: clock, weather, app tiles and a rain alert in the corner](docs/images/home.jpg) | ![Screensaver: landmark photo, 7-day forecast, clock and today hour by hour](docs/images/screensaver.jpg) |

The rain alert is simulated. Photos: Oliwa Abbots' Palace by Diego Delso (CC BY-SA 3.0) and Wrocław University by Jar.ciurus (CC BY-SA 3.0 pl), see [wallpaper credits](apps/launcher/WALLPAPER-CREDITS.md).

## What it does

- **LiteTV Launcher** (`apps/launcher`): clock and weather (Open-Meteo), a dock and app grid, day and night wallpapers of Polish landmarks, input (HDMI) and Wi-Fi menus, notification bell, hold-OK tile menu (move, close app). Frees its wallpaper memory while an app is open.
- **Screensaver** (`PhotoDream` in the launcher): landmark photos with a caption (place and author), a clock, current weather, today hour by hour, a rain or snow alert for the next 6 hours and the next 7 days; dimmed from 23:00 to 6:00. Much lighter than the Google screensaver.
- **About 200 landmark photos**: 28 ship with the app; the rest (listed in `assets/wallpapers/online.tsv`) are downloaded once from Wikimedia Commons, slowly, on an unmetered network, and then work offline.
- **LiteTV Pilot** (`apps/pilot`, accessibility service): side menus drawn over the picture, so films keep playing.
  - Blue: sleep timer (sets the TV's own timer; warnings 3 and 1 minute before it turns off).
  - Yellow: live camera preview in a corner window (needs the patched Protect TV app, see below).
  - Red or hold Home: recent apps, with real force stop of one or all.
  - Green: notification history.
  - Closes the app you leave for the home screen (force stop), so memory stays free.
  - Receives notifications from home devices on the local network and shows a 3-second ticker (see [notifications](docs/notifications.md)).
  - Rain or snow within 6 hours: the same ticker and an entry under the bell, once per spell, from 7:00 to 23:00.
- **Debloat lists and scripts** (`tools/debloat`): reversible `pm disable-user` lists for TCL; the scripts back up the state first and check the result on the TV.
- **Camera preview patch** (`patches/protect-tv`): adds the preview window and a control interface to [Protect TV](https://github.com/jezdd/Protect-TV) (UniFi Protect viewer).

## Quick start

1. On the TV: enable developer options and network (ADB) debugging. Find its IP address with `python tools/find-tv.py` (or read it in the TV's network settings).
2. Build both apps: see [build](docs/build.md).
3. Install and grant permissions: `TV=<tv-ip>:5555 tools/install.sh`
4. On the TV press Home and choose **LiteTV Launcher** as the default.
5. Optional: review `tools/debloat/tcl-58v6b.txt`, preview with `DRY_RUN=1 TV=<tv-ip>:5555 tools/debloat/debloat.sh`, then run it without `DRY_RUN`. It saves the package state in `tools/debloat/backup/` first and reports any package that stayed enabled; `tools/debloat/restore.sh` undoes it.

## Repository layout

| Path | Owner and purpose |
|---|---|
| `apps/launcher` | Home screen app (`io.github.tslowinski.litetv`), settings in `res/values/config.xml` |
| `apps/pilot` | Remote helper (`io.github.tslowinski.litetv.pilot`) |
| `patches/protect-tv` | Patch for upstream Protect TV, with provenance |
| `tools` | Install, debloat and TV discovery scripts (ADB) |
| `docs` | Build, notifications, provenance, [repository tree](docs/repository-tree.md) |

## Verification

No automated tests yet. GitHub Actions builds both apps on every pull request and on `main`. A change is verified by building both apps (`apps/*/build-windows.sh` must print `BUILD_OK`), installing them and checking the affected menu on the TV with screenshots (`adb shell screencap`).

## Security

- ADB network debugging gives full control of the TV to anyone on the network: use it only on a trusted home network and turn it off when you are done.
- The notification receiver accepts only private-network addresses and requires a random token created on the TV (`adb shell content query --uri content://io.github.tslowinski.litetv.pilot.notify/token`).
- Keep your UniFi Protect API key in the Protect TV settings only; never commit it.

## Credits and licence

MIT, see [LICENSE](LICENSE). The launcher started from [tv-home](https://github.com/mihirgupta0900/tv-home) by Mihir Gupta (MIT). Details in [provenance](docs/provenance.md); wallpaper, font and icon licences in `apps/launcher/*-CREDITS.md`. Not affiliated with TCL or Ubiquiti.
