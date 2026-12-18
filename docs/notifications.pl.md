# Powiadomienia z urządzeń domowych

[English](notifications.md) · **Polski**

LiteTV Pilot nasłuchuje na porcie 8765 telewizora. Urządzenie w sieci lokalnej (mostek pralki, Home Assistant, skrypt) wysyła:

```bash
curl -X POST http://192.0.2.10:8765/notify \
  -H "X-Token: $TOKEN" -H "Content-Type: application/json" \
  -d '{"title":"Pralka","text":"Pranie zakończone"}'
```

Telewizor pokazuje pasek na 3 sekundy, dzwonek w launcherze dostaje pomarańczową kropkę i się kołysze, a wiadomość trafia do historii (zielony przycisk, maksymalnie 50).

LiteTV Pilot dodaje też własny wpis „Pogoda”, gdy w ciągu 6 godzin ma padać deszcz lub śnieg. Sprawdza Open-Meteo co 30 minut od 7:00 do 23:00, dla miejsca ustawionego w pogodzie launchera, i ostrzega raz na każdy okres opadów.

| Odpowiedź | Znaczenie |
|---|---|
| 204 | Zapisano |
| 400 | Błędny JSON lub za dużo nagłówków |
| 403 | Brak lub zły token albo nadawca spoza sieci prywatnej |
| 404 | Inna ścieżka lub metoda |
| 413 | Treść powyżej 4 KB |

Token odczytaj raz przez ADB i trzymaj go w bezpiecznym magazynie sekretów nadawcy:

```bash
adb shell content query --uri content://io.github.tslowinski.litetv.pilot.notify/token
```

Tekst jest czytany jako UTF-8, z awaryjnym odczytem Windows-1250 dla polskich znaków wysyłanych przez stare narzędzia Windows.
