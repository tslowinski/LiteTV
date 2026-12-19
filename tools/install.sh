#!/usr/bin/env bash
# EN: Install LiteTV Launcher and LiteTV Pilot on the TV and grant what they need.
# PL: Instaluje LiteTV Launcher i LiteTV Pilot na telewizorze i nadaje im potrzebne uprawnienia.
# Usage / Użycie: TV=192.0.2.10:5555 tools/install.sh   (after building both apps / po zbudowaniu obu aplikacji)
set -eu
: "${TV:?set TV=<ip>:5555}"
ADB="${ADB:-adb}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
L=io.github.tslowinski.litetv
P=io.github.tslowinski.litetv.pilot
A() { "$ADB" -s "$TV" "$@"; }
"$ADB" connect "$TV" >/dev/null
A install -r "$ROOT/apps/launcher/build/litetv-launcher.apk"
A install -r "$ROOT/apps/pilot/build/litetv-pilot.apk"
# EN: TCL blocks apps from starting in the background unless allowed.
# PL: TCL blokuje uruchamianie aplikacji w tle bez tej zgody.
A shell appops set $P APP_AUTO_START allow
A shell appops set $P GET_USAGE_STATS allow
# EN: Weather location lookup is not used; Wi-Fi names need location access on Android.
# PL: Lokalizacja nie służy do pogody; Android wymaga jej do pokazania nazw sieci Wi-Fi.
A shell pm grant $L android.permission.ACCESS_FINE_LOCATION || true
# EN: Turn on the remote-button service (keeps other enabled services).
# PL: Włącza usługę przycisków pilota (zachowuje inne włączone usługi).
cur=$(A shell settings get secure enabled_accessibility_services | tr -d '\r')
svc=$P/$P.SleepKeyService
case "$cur" in *"$svc"*) ;; null|"") A shell settings put secure enabled_accessibility_services "$svc" ;;
  *) A shell settings put secure enabled_accessibility_services "$cur:$svc" ;; esac
A shell settings put secure accessibility_enabled 1
# EN: The LiteTV screensaver (photos, clock and weather) becomes the active and the default one.
# PL: Wygaszacz LiteTV (zdjęcia, zegar i pogoda) staje się aktywnym i domyślnym.
A shell settings put secure screensaver_components $L/.PhotoDream
A shell settings put secure screensaver_default_component $L/.PhotoDream
# EN: Optional camera preview (patched Protect TV, see patches/protect-tv).
# PL: Opcjonalny podgląd kamer (Protect TV z łatką, zob. patches/protect-tv).
if A shell pm path io.github.jezdd.protecttv >/dev/null 2>&1; then
  for op in SYSTEM_ALERT_WINDOW APP_AUTO_START APP_ASSOC_START; do A shell appops set io.github.jezdd.protecttv $op allow; done
fi
echo "Done. On the TV press Home and choose LiteTV Launcher as the default home screen."
echo "Gotowe. Na telewizorze naciśnij Home i wybierz LiteTV Launcher jako domyślny ekran główny."
