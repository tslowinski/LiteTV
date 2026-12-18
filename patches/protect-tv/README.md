# Protect TV patch

**English** · [Polski](README.pl.md)

`litetv-camera-preview.patch` modifies [jezdd/Protect-TV](https://github.com/jezdd/Protect-TV) (Apache License 2.0), revision `02f8012` (1.3.1). It is a derivative work under that licence; the upstream `LICENSE` and `NOTICE` apply.

Changes:

- `PipService`: camera preview window over other apps (hardware decoder only, snapshots when the decoder is busy), small or large, top-right or bottom-right.
- `PipControlProvider`: camera list, start, stop and layout for LiteTV Pilot's yellow menu. Only the package `io.github.tslowinski.litetv.pilot` may call it; it returns camera names and ids, never the API key or stream addresses.
- Manifest: overlay and foreground-service permissions, provider and service.
- Grid tiles prefer the low stream and the video player falls back to another decoder (helps 2 GB TVs).

Apply and build:

```bash
git clone https://github.com/jezdd/Protect-TV && cd Protect-TV
git checkout 02f8012
git apply ../LiteTV/patches/protect-tv/litetv-camera-preview.patch
gradle assembleRelease    # Gradle 8.7; then sign the APK with your own key
```

`tools/install.sh` grants the overlay and background-start permissions when Protect TV is installed.
