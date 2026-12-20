# LiteTV Launcher

[English](README.md) · **Polski**

Lekki ekran główny i pomocnik pilota dla wolnych telewizorów z Android TV. Zbudowany i sprawdzony na TCL 58V6B (Android TV 11, 2 GB RAM, 32-bitowy układ Realtek); większość działa też na innych telewizorach z Android TV 11+.

**Stan:** używany na co dzień na jednym telewizorze. Brak wydań: pliki APK buduje się ze źródeł. Gałąź domyślna: `main`. Zmiany: [dziennik zmian](CHANGELOG.pl.md).

[![Build](https://github.com/tslowinski/LiteTV/actions/workflows/build.yml/badge.svg)](https://github.com/tslowinski/LiteTV/actions/workflows/build.yml)

| Ekran główny z alertem deszczu | Wygaszacz |
|---|---|
| ![Ekran główny: zegar, pogoda, kafelki aplikacji i alert deszczu w rogu](docs/images/home.jpg) | ![Wygaszacz: zdjęcie zabytku, prognoza na 7 dni, zegar i dziś godzina po godzinie](docs/images/screensaver.jpg) |

Alert deszczu jest symulowany. Zdjęcia: Pałac Opatów w Oliwie, Diego Delso (CC BY-SA 3.0) i Uniwersytet Wrocławski, Jar.ciurus (CC BY-SA 3.0 pl), zob. [autorzy tapet](apps/launcher/WALLPAPER-CREDITS.md).

## Co robi

- **LiteTV Launcher** (`apps/launcher`): zegar i pogoda (Open-Meteo), dok i siatka aplikacji, dzienne i nocne tapety z polskimi zabytkami, menu źródeł (HDMI) i Wi-Fi, dzwonek powiadomień, menu kafelka pod przytrzymaniem OK (przenieś, zamknij aplikację). Zwalnia pamięć tapety, gdy otwarta jest aplikacja.
- **Wygaszacz ekranu** (`PhotoDream` w launcherze): zdjęcia zabytków z podpisem (miejsce i autor), zegar, aktualna pogoda, dziś godzina po godzinie, alert deszczu lub śniegu na 6 godzin i kolejne 7 dni; przyciemniony od 23:00 do 6:00. Dużo lżejszy niż wygaszacz Google.
- **Około 200 zdjęć zabytków**: 28 jest w aplikacji; resztę (lista w `assets/wallpapers/online.tsv`) launcher pobiera raz z Wikimedia Commons, powoli, w sieci bez limitu, a potem działają bez internetu.
- **LiteTV Pilot** (`apps/pilot`, usługa ułatwień dostępu): menu boczne rysowane nad obrazem, więc film gra dalej.
  - Niebieski: wyłącznik czasowy (ustawia wyłącznik samego telewizora; ostrzeżenia na 3 i 1 minutę przed wyłączeniem).
  - Żółty: podgląd kamery na żywo w okienku w rogu (wymaga Protect TV z łatką, zob. niżej).
  - Czerwony lub przytrzymanie Home: ostatnie aplikacje z prawdziwym wymuszeniem zatrzymania jednej lub wszystkich.
  - Zielony: historia powiadomień.
  - Zamyka aplikację, z której wracasz do ekranu głównego (wymuszenie zatrzymania), żeby pamięć była wolna.
  - Odbiera powiadomienia z urządzeń domowych w sieci lokalnej i pokazuje 3-sekundowy pasek (zob. [powiadomienia](docs/notifications.pl.md)).
  - Deszcz lub śnieg w ciągu 6 godzin: ten sam pasek i wpis pod dzwonkiem, raz na okres opadów, od 7:00 do 23:00.
- **Listy i skrypty odchudzania** (`tools/debloat`): listy `pm disable-user` dla TCL, do cofnięcia; skrypty najpierw zapisują stan, a na końcu sprawdzają wynik na telewizorze.
- **Łatka podglądu kamer** (`patches/protect-tv`): dodaje okienko podglądu i interfejs sterowania do [Protect TV](https://github.com/jezdd/Protect-TV) (przeglądarka UniFi Protect).

## Szybki start

1. Na telewizorze: włącz opcje programisty i debugowanie przez sieć (ADB). Adres IP telewizora znajdziesz przez `python tools/find-tv.py` (albo w ustawieniach sieci telewizora).
2. Zbuduj obie aplikacje: zob. [budowanie](docs/build.pl.md).
3. Zainstaluj i nadaj uprawnienia: `TV=<ip-telewizora>:5555 tools/install.sh`
4. Na telewizorze naciśnij Home i wybierz **LiteTV Launcher** jako domyślny.
5. Opcjonalnie: przejrzyj `tools/debloat/tcl-58v6b.txt`, zrób podgląd `DRY_RUN=1 TV=<ip-telewizora>:5555 tools/debloat/debloat.sh`, potem uruchom bez `DRY_RUN`. Skrypt najpierw zapisuje stan pakietów w `tools/debloat/backup/` i zgłasza każdy pakiet, który został włączony; `tools/debloat/restore.sh` cofa zmiany.

## Układ repozytorium

| Ścieżka | Właściciel i cel |
|---|---|
| `apps/launcher` | Aplikacja ekranu głównego (`io.github.tslowinski.litetv`), ustawienia w `res/values/config.xml` |
| `apps/pilot` | Pomocnik pilota (`io.github.tslowinski.litetv.pilot`) |
| `patches/protect-tv` | Łatka do oryginalnego Protect TV, z opisem pochodzenia |
| `tools` | Skrypty instalacji, odchudzania i wyszukiwania telewizora (ADB) |
| `docs` | Budowanie, powiadomienia, pochodzenie, [drzewo repozytorium](docs/repository-tree.md) |

## Weryfikacja

Brak testów automatycznych. GitHub Actions buduje obie aplikacje przy każdym pull requeście i na `main`. Zmianę sprawdza się, budując obie aplikacje (`apps/*/build-windows.sh` musi wypisać `BUILD_OK`), instalując je i sprawdzając zmienione menu na telewizorze na zrzutach ekranu (`adb shell screencap`).

## Bezpieczeństwo

- Debugowanie ADB przez sieć daje pełną kontrolę nad telewizorem każdemu w tej sieci: używaj go tylko w zaufanej sieci domowej i wyłącz po zakończeniu prac.
- Odbiornik powiadomień przyjmuje tylko adresy z sieci prywatnej i wymaga losowego tokenu utworzonego na telewizorze (`adb shell content query --uri content://io.github.tslowinski.litetv.pilot.notify/token`).
- Klucz API UniFi Protect trzymaj tylko w ustawieniach Protect TV; nigdy go nie commituj.

## Autorzy i licencja

MIT, zob. [LICENSE](LICENSE). Launcher powstał na bazie [tv-home](https://github.com/mihirgupta0900/tv-home) autorstwa Mihira Gupty (MIT). Szczegóły w [pochodzeniu](docs/provenance.pl.md); licencje tapet, czcionek i ikon w `apps/launcher/*-CREDITS.md`. Projekt niezwiązany z TCL ani Ubiquiti.
