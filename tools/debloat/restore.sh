#!/usr/bin/env bash
# EN: Re-enable every package listed in a file, plus everything that earlier debloat.sh runs disabled
#     (even if it was later removed from the list). Checks afterwards that each package is enabled.
# PL: Ponownie włącza wszystkie pakiety z pliku oraz wszystko, co wyłączyły wcześniejsze uruchomienia
#     debloat.sh (nawet jeśli później usunięto to z listy). Na końcu sprawdza, czy każdy pakiet jest włączony.
# Usage / Użycie: TV=192.0.2.10:5555 tools/debloat/restore.sh [tools/debloat/tcl-58v6b.txt]
set -eu
if [ -n "${BASH_VERSION:-}" ]; then set -o pipefail; fi
: "${TV:?set TV=<ip>:5555 (find it with: python tools/find-tv.py)}"
ADB="${ADB:-adb}"
HERE="$(cd "$(dirname "$0")" && pwd)"
LIST="${1:-$HERE/tcl-58v6b.txt}"
[ -f "$LIST" ] || { echo "FAILED: no list file $LIST / brak pliku listy"; exit 1; }

# EN: </dev/null stops adb shell from reading stdin. / PL: </dev/null nie pozwala adb shell czytać stdin.
A() { "$ADB" -s "$TV" "$@" </dev/null; }
pkgs_on_tv() { A shell pm list packages "$@" | tr -d '\r' | sed -n 's/^package://p' | sort; }

"$ADB" connect "$TV" </dev/null >/dev/null || true
[ "$(A shell echo ok 2>/dev/null | tr -d '\r')" = ok ] || {
  echo "FAILED: no ADB session with $TV / brak połączenia ADB z $TV"
  exit 1
}

wanted=$(
  { sed 's/#.*//' "$LIST"
    cat "$HERE"/backup/*/disabled-by-this-run.txt 2>/dev/null || true
  } | awk 'NF { print $1 }' | sort -u
)
installed=$(pkgs_on_tv)
[ -n "$installed" ] || { echo "FAILED: the TV returned no package list / brak listy pakietów"; exit 1; }
disabled=$(pkgs_on_tv -d)

todo=""
for pkg in $wanted; do
  if ! printf '%s\n' "$installed" | grep -qxF "$pkg"; then
    echo "skip (not on this TV / brak na tym TV): $pkg"
  elif printf '%s\n' "$disabled" | grep -qxF "$pkg"; then
    todo="$todo $pkg"
  fi
done
[ -n "$todo" ] || { echo "Nothing is disabled. / Nic nie jest wyłączone."; exit 0; }

for pkg in $todo; do
  printf '%s: ' "$pkg"
  A shell pm enable --user 0 "$pkg" 2>&1 | tr -d '\r' | tail -1 || true
done

disabled_after=$(pkgs_on_tv -d)
failed=""
for pkg in $todo; do
  if printf '%s\n' "$disabled_after" | grep -qxF "$pkg"; then failed="$failed $pkg"; fi
done
sleep "${SYNC_WAIT:-30}"; A shell sync
if [ -n "$failed" ]; then
  for pkg in $failed; do echo "FAILED: still disabled / nadal wyłączony: $pkg"; done
  exit 1
fi
echo "RESTORE_OK $(printf '%s\n' $todo | wc -l | tr -d ' ') packages enabled / pakietów włączonych"
