# Budowanie

[English](build.md) · **Polski**

Obie aplikacje to zwykły kod frameworka Androida (bez Gradle i AndroidX), budowany skryptem `build-windows.sh` w Git Bash na Windows.

Wymagania: JDK 17 lub nowszy (`javac`, `keytool` w PATH), Python 3 i folder SDK (`LITETV_SDK`) zawierający:

- `x-bt/android-14/`: build-tools 34 (`aapt2.exe`, `zipalign.exe`, `lib/d8.jar`, `lib/apksigner.jar`),
- `x-pf/android-34/android.jar`: platformę 34.

```bash
export LITETV_SDK=/c/sciezka/do/sdk
bash apps/launcher/build-windows.sh   # -> apps/launcher/build/litetv-launcher.apk
bash apps/pilot/build-windows.sh      # -> apps/pilot/build/litetv-pilot.apk
```

Po sukcesie każdy skrypt wypisuje `BUILD_OK <bajty>`. Przy pierwszym budowaniu obok skryptu powstaje `debug.keystore` (ignorowany przez Git); zachowaj go, bo Android instaluje aktualizacje tylko podpisane tym samym kluczem.

GitHub Actions ([build.yml](../.github/workflows/build.yml)) uruchamia te same skrypty przy każdym pull requeście i na `main`. Podpisuje jednorazowym kluczem, więc jego pliki APK nie są publikowane.

Podgląd kamer wymaga Protect TV zbudowanego z łatką: zob. [patches/protect-tv](../patches/protect-tv/README.pl.md).
