#!/usr/bin/env node
/**
 * Каталог аддонов для сайта/потребителей без исходников модов: addon.json + icons/ всех карточек,
 * catalog.json со ссылками и sha256 проверенных jar, addons-catalog.tar.gz и SHA256SUMS.
 *
 *   node scripts/catalog-release.mjs --tag catalog-2026.12.19 --out dist
 *
 * Jar не копируются в архив: каждая текущая версия уже лежит на сервере сборки (и на сайте), карточка хранит
 * sha256. Скрипт сверяет скачанный jar с sha256 карточки и пишет ссылки только для проверенных.
 */
import { execFileSync } from "node:child_process";
import { createHash } from "node:crypto";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = fileURLToPath(new URL("..", import.meta.url));
const SITE = (
  process.env.TFC_SITE_URL || "https://tfc-plans-fd2c.web.app"
).replace(/\/+$/, "");
const REPO = "https://github.com/Jason1258t/tfc-addons";
const sha256 = (b) => createHash("sha256").update(b).digest("hex");

function arg(name, fallback) {
  const i = process.argv.indexOf(name);
  return i >= 0 ? process.argv[i + 1] : fallback;
}

function packServer() {
  const envUrl = process.env.TFC_PACK_URL?.trim();
  const envToken = process.env.TFC_PACK_TOKEN?.trim();
  if (envUrl && envToken)
    return { url: envUrl.replace(/\/+$/, ""), token: envToken };
  try {
    const cfg = JSON.parse(
      fs.readFileSync(
        path.join(os.homedir(), ".config", "tfc", "config.json"),
        "utf8",
      ),
    );
    if (cfg.server && cfg.token)
      return { url: String(cfg.server).replace(/\/+$/, ""), token: cfg.token };
  } catch {
    /* настроек tfc нет — проверим только публичный сайт */
  }
  return null;
}

async function verifyJar(card, srv) {
  const out = {
    file: card.jar ?? null,
    sha256: card.sha256 ?? null,
    size: null,
    verified: false,
    url: null,
  };
  if (!card.sha256) return out;
  const siteUrl = `${SITE}/addons/${encodeURIComponent(card.jar ?? "")}`;
  const blobUrl = srv ? `${srv.url}/blobs/${card.sha256}` : null;
  const tries = [
    ...(blobUrl
      ? [{ url: blobUrl, headers: { Authorization: `Bearer ${srv.token}` } }]
      : []),
    { url: siteUrl, headers: {} },
  ];
  for (const t of tries) {
    try {
      const r = await fetch(t.url, {
        headers: t.headers,
        signal: AbortSignal.timeout(60_000),
      });
      if (!r.ok) continue;
      const bytes = Buffer.from(await r.arrayBuffer());
      if (sha256(bytes) !== card.sha256) continue;
      out.size = bytes.length;
      out.verified = true;
      out.url = siteUrl;
      break;
    } catch {
      /* пробуем следующий источник */
    }
  }
  return out;
}

const tag = arg("--tag");
const outDir = path.resolve(arg("--out", path.join(ROOT, "dist")));
if (!tag) {
  console.error("Укажите тег: --tag catalog-YYYY.MM.DD [--out dist]");
  process.exit(2);
}

const addons = [];
for (const d of fs.readdirSync(ROOT, { withFileTypes: true })) {
  const cardPath = path.join(ROOT, d.name, "addon.json");
  if (!d.isDirectory() || !fs.existsSync(cardPath)) continue;
  addons.push({
    dir: d.name,
    card: JSON.parse(fs.readFileSync(cardPath, "utf8")),
  });
}
if (!addons.length) throw new Error("Не найдено ни одной карточки addon.json");

fs.rmSync(outDir, { recursive: true, force: true });
const stage = fs.mkdtempSync(path.join(os.tmpdir(), "addons-catalog-"));
const srv = packServer();
const entries = [];
try {
  fs.mkdirSync(path.join(stage, "addons"), { recursive: true });
  for (const { dir, card } of addons) {
    const target = path.join(stage, "addons", dir);
    fs.mkdirSync(target, { recursive: true });
    fs.copyFileSync(
      path.join(ROOT, dir, "addon.json"),
      path.join(target, "addon.json"),
    );
    const icons = path.join(ROOT, dir, "icons");
    const hasIcons = fs.existsSync(icons);
    if (hasIcons)
      fs.cpSync(icons, path.join(target, "icons"), { recursive: true });
    const jar = await verifyJar(card, srv);
    entries.push({
      id: card.id,
      name: card.name,
      dir,
      version: card.version,
      order: card.order,
      card: `addons/${dir}/addon.json`,
      icons: hasIcons ? `addons/${dir}/icons` : null,
      jar,
    });
  }
  const catalog = {
    schema: 1,
    tag,
    repository: REPO,
    site: SITE,
    addons: entries,
  };
  fs.writeFileSync(
    path.join(stage, "catalog.json"),
    `${JSON.stringify(catalog, null, 2)}\n`,
  );

  fs.mkdirSync(outDir, { recursive: true });
  const archive = path.join(outDir, "addons-catalog.tar.gz");
  execFileSync(
    "tar",
    ["-czf", archive, "-C", stage, "catalog.json", "addons"],
    {
      env: { ...process.env, COPYFILE_DISABLE: "1" },
    },
  );
  const sum = sha256(fs.readFileSync(archive));
  fs.writeFileSync(
    path.join(outDir, "SHA256SUMS"),
    `${sum}  addons-catalog.tar.gz\n`,
  );
  const verified = entries.filter((e) => e.jar.verified).length;
  console.log(
    `Каталог ${tag}: карточек ${entries.length}, проверенных jar ${verified}, без jar ${entries.length - verified}`,
  );
  console.log(
    `Архив: ${archive} (${fs.statSync(archive).size} байт, sha256 ${sum})`,
  );
  for (const e of entries.filter((x) => !x.jar.verified))
    console.log(`  [не проверен jar] ${e.id}: ${e.jar.file}`);
} finally {
  fs.rmSync(stage, { recursive: true, force: true });
}
