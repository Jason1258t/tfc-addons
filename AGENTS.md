# tfc-addons — pack addons (NeoForge mods)

Addons for the TerraFirmaCraft RealWorld pack of «TFC Studio» (Minecraft 1.21.1, NeoForge). One folder per addon
(`<name>-mod/`: Gradle project, `addon.json` site card, `icons/`, `release.sh`).

**Where this repo lives.** It is checked out as the `tools/` git submodule of the site repo
[tfc-plans](https://github.com/Jason1258t/tfc-plans) and is normally worked on from there. It can also be checked out
separately: release scripts use the `tfc render` command through `render-icons.sh`. MCP `tfc-pack` reads
`tools/`, the site build reads `tools/*/addon.json`. Agent rules,
workflow and skills (`addon-dev`, `addon-release`) — in that repo: `AGENTS.md`, `docs/addons.md`,
`docs/state/addons.md`, `.claude/skills/`.

- **Workflow (from a tfc-plans worktree):** `tools/` is a submodule on a detached commit. Before editing:
  `git -C tools switch -c feat/<short> origin/main`; commit there (message `Аддон <mod>: что сделано`), push it and
  merge into `main` of this repo (`git -C tools push origin HEAD:main` when it is a fast-forward), then commit the new
  `tools` pointer in the tfc-plans branch. The tfc-plans `ship` tool refuses a `tools` pointer that is not on
  `origin/main` here.
- Versions come from the pack (jars in the snapshot cache, `npm run pack:fetch` in tfc-plans), not "latest". Game facts
  about target mods — from their jars via MCP (`class_info`, `decompile`, `code_refs`, `mixins`), not from memory.
- Edited resources → MCP `resources_check addon=<path to the mod folder>` and look at `model_render` (pass
  `addon=<path>` when working in a git worktree). Translation keys from code need `./gradlew compileJava` first.
- Every key must exist in `ru_ru` (players see Russian).
- Site card — `addon.json`, site page — guide `addon-<mod>` (MCP `guide_get`/`guide_put`); release steps — skill
  `addon-release`, final check — MCP `addon_check`.
- Icons for the site use `tfc render <addon folder> <ids…> --out <folder>`. `render-icons.sh` uses an explicit
  `TFC_CLI` (absolute path to `cli/tfc.mjs`) first, then detects its Git superproject and runs that composition's
  source CLI through Node without extra settings. For a separate addon checkout it falls back to `tfc` from PATH;
  set `TFC_SCRIPTS_DIR` to the absolute path of the installed `tfc-scripts` checkout (the `scripts/` submodule of
  tfc-plans, with dependencies installed by `npm ci` in the composition root). The addon checkout has no required
  parent directory; release scripts pass absolute resource and output paths.
- Jars are not in git (`*/*.jar`): every version is on the pack server, the current one is found by `sha256` from
  `addon.json`.
- Nothing can be checked in game: report what the dev server verified. Don't append a routine «в игре не проверялось»
  note unless the in-game status is actually load-bearing for the answer.

- **CI (GitHub Actions, `.github/workflows/ci.yml`):** на `push`/`pull_request` в `main` собирает `./gradlew build` для
  каждого аддона (матрица по папкам с `build.gradle`) с кэшем Gradle (`~/.gradle/caches`, `gradle/wrapper`), чтобы время
  job было разумным. Сборка требует jar-ов целевых модов пака: отдельный job `fetch-pack` запускает `npm run pack:fetch`
  (скрипт из `tfc-plans`) и требует секреты `TFC_PACK_URL` / `TFC_PACK_TOKEN`; без них сборка аддонов пропускается, а не
  падает на отсутствии jar-ов. Перед сборкой `./libs.sh` копирует нужные jar-ы из кэша модов в `libs/` аддона
  (`MODS=~/.cache/tfc-plans/pack/mods ./libs.sh && ./gradlew build --console=plain` локально). Ошибка компиляции в любом
  аддоне валит job.
