# Budowanie

[English](build.md) · **Polski**

Obie aplikacje to zwykły kod frameworka Androida napisany w Kotlinie (bez Gradle i AndroidX), budowany skryptem `build-windows.sh` w Git Bash na Windows. Te same skrypty działają też na Linuksie i macOS.

Wymagania: JDK 17 lub nowszy (`java`, `javac`, `jar`, `keytool` w PATH), Python 3, kompilator Kotlina (`LITETV_KOTLIN`) i folder SDK (`LITETV_SDK`) zawierający:

- `x-bt/android-14/`: build-tools 34 (`aapt2.exe`, `zipalign.exe`, `lib/d8.jar` z R8, `lib/apksigner.jar`),
- `x-pf/android-34/android.jar`: platformę 34.

`LITETV_KOTLIN` to rozpakowany [kotlin-compiler-2.1.0.zip](https://github.com/JetBrains/kotlin/releases/tag/v2.1.0) (folder z `lib/kotlin-compiler.jar`). SHA-256 archiwum: `b6698d5728ad8f9edcdd01617d638073191d8a03139cc538a391b4e3759ad297`.

```bash
export LITETV_SDK=/c/sciezka/do/sdk
export LITETV_KOTLIN=/c/sciezka/do/kotlinc
bash apps/launcher/build-windows.sh   # -> apps/launcher/build/litetv-launcher.apk
bash apps/pilot/build-windows.sh      # -> apps/pilot/build/litetv-pilot.apk
```

Kroki: `aapt2` (zasoby), `javac` (tylko wygenerowany `R.java`), `kotlinc` (aplikacja), R8 (jeden `classes.dex`; zostawia tylko te części biblioteki standardowej Kotlina, których aplikacja używa, więc APK rośnie o kilka kilobajtów), `zipalign` i `apksigner`. Nazwy nie są zaciemniane, więc ślady stosu w logcat pozostają czytelne.

Po sukcesie każdy skrypt wypisuje `BUILD_OK <bajty>`. Przy pierwszym budowaniu obok skryptu powstaje `debug.keystore` (ignorowany przez Git); zachowaj go, bo Android instaluje aktualizacje tylko podpisane tym samym kluczem.

GitHub Actions ([build.yml](../.github/workflows/build.yml)) pobiera ten sam kompilator Kotlina, sprawdza jego SHA-256 i uruchamia te same skrypty przy każdym pull requeście i na `main`. Podpisuje jednorazowym kluczem, więc jego pliki APK nie są publikowane.

Podgląd kamer wymaga Protect TV zbudowanego z łatką: zob. [patches/protect-tv](../patches/protect-tv/README.pl.md).
