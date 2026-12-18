#!/usr/bin/env bash
# EN: Re-enable every package listed in a file.
# PL: Ponownie włącza wszystkie pakiety z pliku.
# Usage / Użycie: TV=192.0.2.10:5555 tools/debloat/restore.sh [tools/debloat/tcl-58v6b.txt]
set -eu
: "${TV:?set TV=<ip>:5555}"
ADB="${ADB:-adb}"
LIST="${1:-$(dirname "$0")/tcl-58v6b.txt}"
"$ADB" connect "$TV" >/dev/null
grep -v '^\s*#' "$LIST" | grep -v '^\s*$' | while read -r pkg; do
  "$ADB" -s "$TV" shell pm enable --user 0 "$pkg" | tail -1
done
