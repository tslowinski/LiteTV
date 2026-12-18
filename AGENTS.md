# Working in LiteTV / Praca w LiteTV

## English

- Start with [README](README.md); find files in the [repository tree](docs/repository-tree.md). Layout follows the multi-package workspace profile: apps in `apps/`, upstream patches in `patches/`, scripts in `tools/`, documentation in `docs/`.
- Use English lowercase kebab-case for new paths; Java packages keep their required form.
- Keep English first and Polish second in descriptions and new explanatory comments (`EN:` / `PL:`). Update `*.md` and `*.pl.md` pairs in the same change.
- Never commit secrets, tokens, keystores, IP addresses of real devices, camera names or other personal data. Examples use `192.0.2.x`.
- Verify by building both apps (`BUILD_OK`) and checking the affected menu on a TV. Do not send keys to a TV while someone is watching it.
- When adding, moving or removing tracked paths, update the repository tree in the same change.

## Polski

- Zacznij od [README](README.pl.md); pliki znajdziesz w [drzewie repozytorium](docs/repository-tree.md). Układ odpowiada profilowi „multi-package workspace”: aplikacje w `apps/`, łatki do cudzych projektów w `patches/`, skrypty w `tools/`, dokumentacja w `docs/`.
- Nowe ścieżki nazywaj po angielsku, małymi literami, w kebab-case; pakiety Java zachowują wymaganą formę.
- W opisach i nowych komentarzach objaśniających angielski jest pierwszy, polski drugi (`EN:` / `PL:`). Pary `*.md` i `*.pl.md` aktualizuj w tej samej zmianie.
- Nigdy nie commituj sekretów, tokenów, kluczy podpisu, adresów IP prawdziwych urządzeń, nazw kamer ani innych danych osobowych. Przykłady używają `192.0.2.x`.
- Weryfikuj, budując obie aplikacje (`BUILD_OK`) i sprawdzając zmienione menu na telewizorze. Nie wysyłaj klawiszy na telewizor, gdy ktoś na nim ogląda.
- Przy dodawaniu, przenoszeniu lub usuwaniu śledzonych ścieżek zaktualizuj drzewo repozytorium w tej samej zmianie.
