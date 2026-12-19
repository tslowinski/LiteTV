# Build

**English** · [Polski](build.pl.md)

Both apps are plain Android framework code (no Gradle, no AndroidX), built by `build-windows.sh` with Git Bash on Windows.

Requirements: JDK 17 or newer (`javac`, `keytool` on PATH), Python 3, and an SDK folder (`LITETV_SDK`) containing:

- `x-bt/android-14/`: build-tools 34 (`aapt2.exe`, `zipalign.exe`, `lib/d8.jar`, `lib/apksigner.jar`),
- `x-pf/android-34/android.jar`: platform 34.

```bash
export LITETV_SDK=/c/path/to/sdk
bash apps/launcher/build-windows.sh   # -> apps/launcher/build/litetv-launcher.apk
bash apps/pilot/build-windows.sh      # -> apps/pilot/build/litetv-pilot.apk
```

Each script prints `BUILD_OK <bytes>` on success. A `debug.keystore` is created next to each script on the first build (ignored by Git); keep it, because Android only installs updates signed with the same key.

GitHub Actions ([build.yml](../.github/workflows/build.yml)) runs the same scripts on every pull request and on `main`. It signs with a throwaway key, so its APKs are not published.

The camera preview needs Protect TV built with the patch: see [patches/protect-tv](../patches/protect-tv/README.md).
