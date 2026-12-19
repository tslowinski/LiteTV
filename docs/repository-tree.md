# Repository tree / Drzewo repozytorium

[English README](../README.md) · [Polskie README](../README.pl.md)

## English

The tree lists every path tracked in Git, with short bilingual comments for key paths. Update it in the same change when you add, move or remove tracked paths (`git ls-files` is the source).

## Polski

Drzewo obejmuje wszystkie ścieżki śledzone w Git, z krótkimi dwujęzycznymi komentarzami przy najważniejszych. Aktualizuj je w tej samej zmianie, gdy dodajesz, przenosisz lub usuwasz śledzone ścieżki (źródłem jest `git ls-files`).

```text
LiteTV/
├── .github/                                             # GitHub settings / ustawienia GitHuba
│   └── workflows/
│       └── build.yml                                    # Builds both apps / buduje obie aplikacje
├── .gitattributes                                        # Line endings / końce linii
├── .gitignore                                            # Build output and keys stay out / wyniki budowania i klucze poza Gitem
├── AGENTS.md                                             # Contributor instructions / zasady pracy w repozytorium
├── apps/                                                 # Android apps / aplikacje Android
│   ├── launcher/                                         # Home screen / ekran główny
│   │   ├── AndroidManifest.xml
│   │   ├── assets/
│   │   │   ├── fonts/
│   │   │   │   ├── Roboto-OFL.txt
│   │   │   │   └── Roboto.ttf
│   │   │   └── wallpapers/                               # Day and night photos / zdjęcia dzienne i nocne
│   │   │       ├── day/
│   │   │       │   ├── 01.jpg
│   │   │       │   ├── 02.jpg
│   │   │       │   ├── 03.jpg
│   │   │       │   ├── 04.jpg
│   │   │       │   ├── 05.jpg
│   │   │       │   ├── 06.jpg
│   │   │       │   ├── 07.jpg
│   │   │       │   ├── 08.jpg
│   │   │       │   ├── 09.jpg
│   │   │       │   ├── 10.jpg
│   │   │       │   ├── 11.jpg
│   │   │       │   ├── 12.jpg
│   │   │       │   ├── 13.jpg
│   │   │       │   ├── 14.jpg
│   │   │       │   ├── 15.jpg
│   │   │       │   ├── 16.jpg
│   │   │       │   └── 17.jpg
│   │   │       ├── night/
│   │   │       │   ├── 01.jpg
│   │   │       │   ├── 02.jpg
│   │   │       │   ├── 03.jpg
│   │   │       │   ├── 04.jpg
│   │   │       │   ├── 05.jpg
│   │   │       │   ├── 06.jpg
│   │   │       │   ├── 07.jpg
│   │   │       │   ├── 08.jpg
│   │   │       │   ├── 09.jpg
│   │   │       │   ├── 10.jpg
│   │   │       │   └── 11.jpg
│   │   │       ├── credits.tsv                       # Captions of bundled photos / podpisy zdjęć w aplikacji
│   │   │       └── online.tsv                        # Photos downloaded on the TV / zdjęcia pobierane na TV
│   │   ├── build-windows.sh                              # Build script / skrypt budowania
│   │   ├── FONT-ICON-CREDITS.md                          # Font and icon licences / licencje czcionek i ikon
│   │   ├── res/
│   │   │   ├── drawable/
│   │   │   │   ├── ic_home.xml
│   │   │   │   ├── ic_input.xml
│   │   │   │   ├── ic_live_tv.xml
│   │   │   │   ├── ic_notifications.xml
│   │   │   │   ├── ic_settings.xml
│   │   │   │   ├── ic_settings_input_hdmi.xml
│   │   │   │   ├── ic_wifi.xml
│   │   │   │   ├── w_clear_night.xml
│   │   │   │   ├── w_cloud.xml
│   │   │   │   ├── w_foggy.xml
│   │   │   │   ├── w_partly_cloudy_day.xml
│   │   │   │   ├── w_partly_cloudy_night.xml
│   │   │   │   ├── w_rainy.xml
│   │   │   │   ├── w_sunny.xml
│   │   │   │   ├── w_thunderstorm.xml
│   │   │   │   └── w_weather_snowy.xml
│   │   │   └── values/
│   │   │       ├── config.xml                            # Dock, hidden apps, weather city / dok, ukryte aplikacje, miasto pogody
│   │   │       └── styles.xml
│   │   ├── src/
│   │   │   └── io/
│   │   │       └── github/
│   │   │           └── tslowinski/
│   │   │               └── litetv/
│   │   │                   ├── MainActivity.java
│   │   │                   ├── PhotoDream.java                 # Screensaver / wygaszacz ekranu
│   │   │                   ├── Wallpapers.java                 # Photo list and download / lista i pobieranie zdjęć
│   │   │                   └── WeatherView.java
│   │   └── WALLPAPER-CREDITS.md                          # Photo licences / licencje zdjęć
│   └── pilot/                                            # Remote helper (accessibility service) / pomocnik pilota (usługa ułatwień dostępu)
│       ├── AndroidManifest.xml
│       ├── build-windows.sh                              # Build script / skrypt budowania
│       ├── res/
│       │   ├── drawable/
│       │   │   └── item_bg.xml
│       │   ├── values/
│       │   │   ├── strings.xml
│       │   │   └── styles.xml
│       │   └── xml/
│       │       └── service.xml
│       └── src/
│           └── io/
│               └── github/
│                   └── tslowinski/
│                       └── litetv/
│                           └── pilot/
│                               ├── NotificationsActivity.java
│                               ├── NotifyProvider.java
│                               ├── NotifyServer.java     # LAN notification receiver / odbiornik powiadomień w LAN
│                               ├── NotifyStore.java
│                               ├── PanelActivity.java
│                               ├── RainWatch.java        # Rain and snow alert / alert deszczu i śniegu
│                               ├── RecentApps.java
│                               ├── SidePanel.java        # Shared side menu overlay / wspólne menu boczne
│                               ├── SleepKeyService.java  # Remote keys, menus, sleep, app closing / przyciski, menu, uśpienie, zamykanie
│                               ├── SleepState.java
│                               ├── StopActivity.java
│                               └── TasksActivity.java
├── CHANGELOG.md                                         # Changes / dziennik zmian
├── CHANGELOG.pl.md
├── docs/                                                 # Project documentation / dokumentacja projektu
│   ├── build.md                                          # Build / budowanie
│   ├── build.pl.md
│   ├── images/                                          # README screenshots / zrzuty ekranu do README
│   │   ├── home.jpg
│   │   └── screensaver.jpg
│   ├── notifications.md                                  # Notification API / API powiadomień
│   ├── notifications.pl.md
│   ├── provenance.md                                     # Origin and licences / pochodzenie i licencje
│   ├── provenance.pl.md
│   └── repository-tree.md                                # Complete Git tree / pełne drzewo Git
├── LICENSE                                               # MIT licence / licencja MIT
├── patches/                                              # Patches for upstream projects / łatki do cudzych projektów
│   └── protect-tv/
│       ├── litetv-camera-preview.patch                   # Camera preview for Protect TV / podgląd kamer dla Protect TV
│       ├── README.md
│       └── README.pl.md
├── README.md                                             # English entry point / dokumentacja startowa po angielsku
├── README.pl.md                                          # Polish entry point / dokumentacja startowa po polsku
└── tools/                                                # ADB scripts / skrypty ADB
    ├── debloat/
    │   ├── debloat.sh                                    # Back up, disable, verify / kopia, wyłączenie, sprawdzenie
    │   ├── restore.sh                                    # Re-enable and verify / włączenie i sprawdzenie
    │   └── tcl-58v6b.txt                                 # Packages to disable / pakiety do wyłączenia
    ├── find-tv.py                                        # Find the TV on the network / szuka telewizora w sieci
    └── install.sh                                        # Install and grant permissions / instalacja i uprawnienia
```
