# Build

**English** · [Polski](build.pl.md)

Both apps are plain Android framework code written in Kotlin (no Gradle, no AndroidX), built by `build-windows.sh` with Git Bash on Windows. The same scripts also run on Linux and macOS.

Requirements: JDK 17 or newer (`java`, `javac`, `jar`, `keytool` on PATH), Python 3, the Kotlin compiler (`LITETV_KOTLIN`) and an SDK folder (`LITETV_SDK`) containing:

- `x-bt/android-14/`: build-tools 34 (`aapt2.exe`, `zipalign.exe`, `lib/d8.jar` with R8, `lib/apksigner.jar`),
- `x-pf/android-34/android.jar`: platform 34.

`LITETV_KOTLIN` is the unpacked [kotlin-compiler-2.1.0.zip](https://github.com/JetBrains/kotlin/releases/tag/v2.1.0) (the folder with `lib/kotlin-compiler.jar`). SHA-256 of the zip: `b6698d5728ad8f9edcdd01617d638073191d8a03139cc538a391b4e3759ad297`.

```bash
export LITETV_SDK=/c/path/to/sdk
export LITETV_KOTLIN=/c/path/to/kotlinc
bash apps/launcher/build-windows.sh   # -> apps/launcher/build/litetv-launcher.apk
bash apps/pilot/build-windows.sh      # -> apps/pilot/build/litetv-pilot.apk
```

Steps: `aapt2` (resources), `javac` (only the generated `R.java`), `kotlinc` (the app), R8 (one `classes.dex`; it keeps only the parts of the Kotlin standard library the app uses, so the APK grows by a few kilobytes), `zipalign` and `apksigner`. Names are not obfuscated, so logcat stack traces stay readable.

Each script prints `BUILD_OK <bytes>` on success. A `debug.keystore` is created next to each script on the first build (ignored by Git); keep it, because Android only installs updates signed with the same key.

GitHub Actions ([build.yml](../.github/workflows/build.yml)) downloads the same Kotlin compiler, checks its SHA-256 and runs the same scripts on every pull request and on `main`. It signs with a throwaway key, so its APKs are not published.

The camera preview needs Protect TV built with the patch: see [patches/protect-tv](../patches/protect-tv/README.md).
