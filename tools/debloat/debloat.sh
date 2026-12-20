#!/usr/bin/env bash
# EN: Disable the packages listed in a file for user 0 (reversible with restore.sh).
#     Saves the TV's package state first, skips packages this TV does not have, and checks afterwards
#     that every package really is disabled. Exits with an error if any is not.
# PL: Wyłącza pakiety z pliku dla użytkownika 0 (do cofnięcia przez restore.sh).
#     Najpierw zapisuje stan pakietów telewizora, pomija pakiety, których ten telewizor nie ma, a na końcu
#     sprawdza, czy każdy pakiet naprawdę jest wyłączony. Kończy się błędem, jeśli któryś nie jest.
# Usage / Użycie: TV=192.0.2.10:5555 tools/debloat/debloat.sh [tools/debloat/tcl-58v6b.txt]
#                 DRY_RUN=1 TV=192.0.2.10:5555 tools/debloat/debloat.sh   # EN: show only / PL: tylko pokaż
set -eu
if [ -n "${BASH_VERSION:-}" ]; then set -o pipefail; fi
: "${TV:?set TV=<ip>:5555 (find it with: python tools/find-tv.py)}"
ADB="${ADB:-adb}"
HERE="$(cd "$(dirname "$0")" && pwd)"
LIST="${1:-$HERE/tcl-58v6b.txt}"
[ -f "$LIST" ] || { echo "FAILED: no list file $LIST / brak pliku listy"; exit 1; }

# EN: </dev/null matters: adb shell reads stdin, so inside a "while read" loop it would swallow the rest of the list.
# PL: </dev/null jest ważne: adb shell czyta stdin, więc w pętli "while read" połknąłby resztę listy.
A() { "$ADB" -s "$TV" "$@" </dev/null; }
pkgs_on_tv() { A shell pm list packages "$@" | tr -d '\r' | sed -n 's/^package://p' | sort; }

"$ADB" connect "$TV" </dev/null >/dev/null || true
[ "$(A shell echo ok 2>/dev/null | tr -d '\r')" = ok ] || {
  echo "FAILED: no ADB session with $TV. Turn on network debugging and accept the prompt on the TV."
  echo "Brak połączenia ADB z $TV. Włącz debugowanie sieciowe i zaakceptuj pytanie na telewizorze."
  exit 1
}

# EN: One package per line; "#" starts a comment, also after a package name.
# PL: Jeden pakiet w linii; "#" zaczyna komentarz, także po nazwie pakietu.
wanted=$(sed 's/#.*//' "$LIST" | awk 'NF { print $1 }')
[ -n "$wanted" ] || { echo "FAILED: $LIST lists no packages / lista jest pusta"; exit 1; }
installed=$(pkgs_on_tv)
[ -n "$installed" ] || { echo "FAILED: the TV returned no package list; nothing changed / brak listy pakietów, bez zmian"; exit 1; }
disabled_before=$(pkgs_on_tv -d)

todo=""
for pkg in $wanted; do
  if ! printf '%s\n' "$installed" | grep -qxF "$pkg"; then
    echo "skip (not on this TV / brak na tym TV): $pkg"
  elif printf '%s\n' "$disabled_before" | grep -qxF "$pkg"; then
    echo "skip (already disabled / już wyłączony): $pkg"
  else
    echo "disable / wyłącz: $pkg"
    todo="$todo $pkg"
  fi
done
[ -n "$todo" ] || { echo "Nothing to do. / Nic do zrobienia."; exit 0; }
[ "${DRY_RUN:-0}" = 1 ] && { echo "DRY_RUN: nothing changed / nic nie zmieniono"; exit 0; }

# EN: Backup of the state before the change (ignored by Git). restore.sh also re-enables what this run disabled.
# PL: Kopia stanu sprzed zmiany (ignorowana przez Git). restore.sh włącza też to, co wyłączyło to uruchomienie.
backup="$HERE/backup/$(date +%Y%m%d-%H%M%S)"
mkdir -p "$backup"
printf '%s\n' "$disabled_before" > "$backup/disabled-before.txt"
pkgs_on_tv -e > "$backup/enabled-before.txt"
[ -s "$backup/enabled-before.txt" ] || { echo "FAILED: backup is empty; nothing changed / kopia pusta, bez zmian"; exit 1; }
printf '%s\n' $todo > "$backup/disabled-by-this-run.txt"

# EN: One adb call per package: chained pm commands can stop silently after the first one.
# PL: Jedno wywołanie adb na pakiet: połączone polecenia pm potrafią po cichu przerwać się po pierwszym.
for pkg in $todo; do
  printf '%s: ' "$pkg"
  A shell pm disable-user --user 0 "$pkg" 2>&1 | tr -d '\r' | tail -1 || true
done

# EN: Check the state, not the command output. / PL: Sprawdzamy stan, a nie wyjście polecenia.
disabled_after=$(pkgs_on_tv -d)
failed=""
for pkg in $todo; do
  printf '%s\n' "$disabled_after" | grep -qxF "$pkg" || failed="$failed $pkg"
done

# EN: TCL keeps changes only after they are written to disk; wait before any reboot.
# PL: TCL zachowuje zmiany dopiero po zapisie na dysk; odczekaj przed restartem.
sleep "${SYNC_WAIT:-30}"; A shell sync

echo "Backup / kopia: $backup"
if [ -n "$failed" ]; then
  for pkg in $failed; do echo "FAILED: still enabled / nadal włączony: $pkg"; done
  echo "Undo / cofnięcie: TV=$TV $HERE/restore.sh $LIST"
  exit 1
fi
echo "DEBLOAT_OK $(printf '%s\n' $todo | wc -l | tr -d ' ') packages disabled / pakietów wyłączonych"
