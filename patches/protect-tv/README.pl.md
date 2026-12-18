# Łatka do Protect TV

[English](README.md) · **Polski**

`litetv-camera-preview.patch` zmienia [jezdd/Protect-TV](https://github.com/jezdd/Protect-TV) (licencja Apache 2.0), wersję `02f8012` (1.3.1). To utwór zależny na tej licencji; obowiązują oryginalne pliki `LICENSE` i `NOTICE`.

Zmiany:

- `PipService`: okienko podglądu kamery nad innymi aplikacjami (tylko dekoder sprzętowy, zdjęcia co sekundę, gdy dekoder jest zajęty), małe lub duże, w prawym górnym lub prawym dolnym rogu.
- `PipControlProvider`: lista kamer, włączanie, wyłączanie i układ okienka dla żółtego menu LiteTV Pilot. Wywołać go może tylko pakiet `io.github.tslowinski.litetv.pilot`; zwraca nazwy i identyfikatory kamer, nigdy klucza API ani adresów strumieni.
- Manifest: uprawnienia nakładki i usługi pierwszoplanowej, dostawca i usługa.
- Kafelki siatki wybierają strumień niskiej jakości, a odtwarzacz przełącza się na inny dekoder (pomaga telewizorom z 2 GB RAM).

Nałożenie i budowanie:

```bash
git clone https://github.com/jezdd/Protect-TV && cd Protect-TV
git checkout 02f8012
git apply ../LiteTV/patches/protect-tv/litetv-camera-preview.patch
gradle assembleRelease    # Gradle 8.7; potem podpisz APK własnym kluczem
```

`tools/install.sh` nadaje uprawnienia nakładki i uruchamiania w tle, jeśli Protect TV jest zainstalowany.
