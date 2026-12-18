#!/usr/bin/env bash
# EN: Disable the packages listed in a file for user 0 (reversible with restore.sh).
# PL: Wyłącza pakiety z pliku dla użytkownika 0 (do cofnięcia przez restore.sh).
# Usage / Użycie: TV=192.0.2.10:5555 tools/debloat/debloat.sh [tools/debloat/tcl-58v6b.txt]
set -eu
: "${TV:?set TV=<ip>:5555}"
ADB="${ADB:-adb}"
LIST="${1:-$(dirname "$0")/tcl-58v6b.txt}"
"$ADB" connect "$TV" >/dev/null
grep -v '^\s*#' "$LIST" | grep -v '^\s*$' | while read -r pkg; do
  printf '%s: ' "$pkg"
  "$ADB" -s "$TV" shell pm disable-user --user 0 "$pkg" 2>&1 | tail -1
done
# EN: TCL keeps changes only after they are written to disk; wait before any reboot.
# PL: TCL zachowuje zmiany dopiero po zapisie na dysk; odczekaj przed restartem.
sleep 30; "$ADB" -s "$TV" shell sync
