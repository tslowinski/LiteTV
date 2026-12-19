# Dziennik zmian

[English](CHANGELOG.md) · **Polski**

Ważniejsze zmiany, od najnowszych. Nie ma jeszcze wydań, więc wpisy są pogrupowane według dat.

## 2026-12-19

### Dodane

- Alert deszczu i śniegu na najbliższe 6 godzin: na wygaszaczu, pod dzwonkiem i na pasku powiadomień ([#2](https://github.com/tslowinski/LiteTV/pull/2)).
- Wygaszacz: dziś godzina po godzinie, prognoza na 7 dni, podpisy zdjęć i przyciemnianie od 23:00 do 6:00 ([#1](https://github.com/tslowinski/LiteTV/pull/1)).
- Około 190 kolejnych zdjęć zabytków, pobieranych raz z Wikimedia Commons ([#1](https://github.com/tslowinski/LiteTV/pull/1)).
- Budowanie obu aplikacji w GitHub Actions, ten dziennik zmian i zrzuty ekranu w README.

### Naprawione

- Po aktualizacji aplikacji poprzednia aplikacja mogła zostać widoczna na ekranie głównym.

### Zmienione

- `tools/install.sh` ustawia wygaszacz LiteTV; lista odchudzania TCL wyłącza też wygaszacz Google i Asystenta ([#1](https://github.com/tslowinski/LiteTV/pull/1)).

## 2026-12-18

### Dodane

- LiteTV Launcher, LiteTV Pilot, łatka podglądu kamer do Protect TV oraz skrypty instalacji i odchudzania.
- Lekki wygaszacz ze zdjęciami zabytków, zegarem i aktualną pogodą.
