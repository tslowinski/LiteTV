# Dziennik zmian

[English](CHANGELOG.md) · **Polski**

Ważniejsze zmiany, od najnowszych. Nie ma jeszcze wydań, więc wpisy są pogrupowane według dat.

## 2026-12-20

### Zmienione

- Obie aplikacje przepisane z Javy na Kotlin, z tym samym działaniem, tekstami i zapisanymi ustawieniami. Budowanie używa przypiętej wersji kompilatora Kotlina i R8; zob. [budowanie](docs/build.pl.md).

## 2026-12-19

### Dodane

- `tools/find-tv.py` szuka telewizorów z Android TV w sieci lokalnej (porty ADB i Cast) i wypisuje wartość `TV=`.
- `tools/debloat/debloat.sh` przed zmianami zapisuje stan pakietów telewizora w `tools/debloat/backup/`, pomija pakiety, których telewizor nie ma, obsługuje `DRY_RUN=1` i na końcu sprawdza, czy każdy pakiet naprawdę jest wyłączony. Wcześniej o sukcesie świadczyło wyjście polecenia, więc pakiet, którego system nie pozwolił wyłączyć, przechodził niezauważony.
- Alert deszczu i śniegu na najbliższe 6 godzin: na wygaszaczu, pod dzwonkiem i na pasku powiadomień ([#2](https://github.com/tslowinski/LiteTV/pull/2)).
- Wygaszacz: dziś godzina po godzinie, prognoza na 7 dni, podpisy zdjęć i przyciemnianie od 23:00 do 6:00 ([#1](https://github.com/tslowinski/LiteTV/pull/1)).
- Około 190 kolejnych zdjęć zabytków, pobieranych raz z Wikimedia Commons ([#1](https://github.com/tslowinski/LiteTV/pull/1)).
- Budowanie obu aplikacji w GitHub Actions, ten dziennik zmian i zrzuty ekranu w README.

### Naprawione

- `tools/debloat/debloat.sh` i `restore.sh` mogły zatrzymać się po pierwszym pakiecie z listy: `adb shell` w pętli `while read` może czytać resztę listy ze standardowego wejścia, a skrypt i tak kończył się bez błędu. Każde wywołanie `adb` dostaje teraz `</dev/null`.
- `tools/debloat/restore.sh` włącza też pakiety wyłączone przez wcześniejsze uruchomienia, nawet jeśli później usunięto je z listy, i zgłasza te, które zostały wyłączone.
- Po aktualizacji aplikacji poprzednia aplikacja mogła zostać widoczna na ekranie głównym.

### Zmienione

- `tools/install.sh` ustawia wygaszacz LiteTV; lista odchudzania TCL wyłącza też wygaszacz Google i Asystenta ([#1](https://github.com/tslowinski/LiteTV/pull/1)).

## 2026-12-18

### Dodane

- LiteTV Launcher, LiteTV Pilot, łatka podglądu kamer do Protect TV oraz skrypty instalacji i odchudzania.
- Lekki wygaszacz ze zdjęciami zabytków, zegarem i aktualną pogodą.
