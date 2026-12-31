# tfc-addons — pack addons (NeoForge mods)

Addons for the TerraFirmaCraft RealWorld pack of «TFC Studio» (Minecraft 1.21.1, NeoForge). One folder per addon
(`<name>-mod/`: Gradle project, `addon.json` site card, `icons/`, `release.sh`).

**Where this repo lives.** It is a standalone GitHub repository and does not require the site repo
[tfc-plans](https://github.com/Jason1258t/tfc-plans) as a superproject or `tools/` checkout. Site and tooling consume
the **catalog release** (`catalog-YYYY.MM.DD`: `addons-catalog.tar.gz` with `addon.json` + `icons/`, `catalog.json`
with verified jar links/sha256, `SHA256SUMS`), not mod sources. Agent rules, workflow and skills (`addon-dev`,
`addon-release`) live in tfc-plans: `AGENTS.md`, `docs/addons.md`, `docs/state/addons.md`, `.claude/skills/`.

- **One isolated Git worktree per repo per session**; the canonical checkout stays in place. Without a worktree,
  read and answer only. Reuse an existing handoff worktree when continuing that task. For new work on Mac create a
  named worktree under `~/vscodeProjects/.worktrees/tfc-addons/` from this canonical repo using `git worktree add`;
  branch from `origin/main` (`feat/<short>`) or the explicitly agreed integration/release base. Check `git worktree list`
  and overlapping paths first. Never edit or switch the shared checkout, create a per-task clone or a new organizational
  project. An initial canonical clone on a machine without one (or an isolated CI/remote environment) is fine.
- **Workflow:** commit in your worktree (message `Аддон <mod>: что сделано`, or `Каталог: …` for catalog/repo changes)
  and merge into `main` here via the agreed ship procedure. One task may span explicitly named canonical repositories,
  with separate worktrees/PRs and joint acceptance. Reuse the existing Frontier/Industry organizational project views
  of this monorepo; they are not new clones. Start with `dev-session` / `addon-dev` in tfc-plans.
- **Cleanup after every task:** remove your obsolete reproducible builds, caches and temporary copies after checking
  they are unused and recoverable. Preserve source, dirty changes and unique acceptance evidence; check live processes
  and handoff references, then `git worktree remove` the finished clean tree only after verifying its retained Git refs
  and artifacts. No force or bulk deletion; check free space. Keep existing active handoff paths and communicate this rule
  to workers and subagents. For stand results, prefer remote metadata and bounded logs/screenshots; use compact/no local
  bulk hydration by default. Download a full archive/world only for an explicit acceptance or recovery need.
- Versions come from the pack (jars in the snapshot cache, `npm run pack:fetch` in tfc-plans or any copy of the
  pack cache), not "latest". Game facts about target mods — from their jars via MCP (`class_info`, `decompile`,
  `code_refs`, `mixins`), not from memory.
- Edited resources → MCP `resources_check addon=<path to the mod folder>` and look at `model_render`. Translation
  keys from code need `./gradlew compileJava` first. Every key must exist in `ru_ru` (players see Russian).
- Site card — `addon.json`, site page — guide `addon-<mod>` (MCP `guide_get`/`guide_put`); release steps — skill
  `addon-release`, final check — MCP `addon_check`.
- Icons for the site use `tfc render <addon folder> <ids…> --out <folder>`. `render-icons.sh` uses an explicit
  `TFC_CLI` (absolute path to `tfc.mjs`) first, then `tfc` from PATH; the installed command takes the generator from
  `TFC_SCRIPTS_DIR` — the absolute path of a `tfc-scripts` checkout with dependencies installed. The addon checkout
  has no required parent directory; release scripts pass absolute resource and output paths.
- Jars are not in git (`*/*.jar`): every version is on the pack server, the current one is found by `sha256` from
  `addon.json`. Build jars come from the snapshot cache (`MODS=~/.cache/tfc-plans/pack/mods ./libs.sh`).
- Catalog for the site/tooling: `node scripts/catalog-release.mjs --tag catalog-YYYY.MM.DD --out dist`, then
  `gh release create <tag> dist/addons-catalog.tar.gz dist/SHA256SUMS`. After changing `addon.json` or `icons/`,
  publish a new catalog and update the pinned release in tfc-plans (if any).
- Nothing can be checked in game: report what the dev server verified. Don't append a routine «в игре не проверялось»
  note unless the in-game status is actually load-bearing for the answer.

- **CI (GitHub Actions, `.github/workflows/ci.yml`):** на `push`/`pull_request` в `main` (и вручную) собирает
  `./gradlew build` для каждого аддона из матрицы с кэшем Gradle (`~/.gradle/caches`, `gradle/wrapper`). Job
  `fetch-pack` клонирует `Jason1258t/tfc-plans` с подмодулями, ставит зависимости (`npm ci`), запускает
  `npm run pack:fetch` с секретами `TFC_PACK_URL` / `TFC_PACK_TOKEN` и сохраняет jar-ы снимка в кэш под ключом
  снимка; job-ы сборки забирают его. Перед сборкой `./libs.sh` копирует нужные jar-ы из кэша модов в `libs/`
  аддона. Ошибка компиляции в любом аддоне валит job.
