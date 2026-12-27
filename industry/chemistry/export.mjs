// Запускать рядом с собранным индексом tfc-plans. Используем тот же разбор, что и MCP.
import fs from "node:fs";
import path from "node:path";
import { createRequire } from "node:module";
import { pathToFileURL } from "node:url";
import { createHash } from "node:crypto";
const [plans, pack, released, out] = process.argv
  .slice(2)
  .map((p) => path.resolve(p));
const { unzipSync, strFromU8 } = createRequire(
  path.join(plans, "package.json"),
)("fflate");
const {
  itemName,
  items,
  recipes,
  tags,
  recipeRecord,
  datapackRecipe,
  flattenTag,
  directMembers,
  isActive,
  mods,
} = await import(pathToFileURL(path.join(plans, "scripts/mcp/data.mjs")));
const snapshot = JSON.parse(
  fs.readFileSync(path.join(pack, ".tfc-manifest.json")),
);
const hash = (file) =>
  createHash("sha256").update(fs.readFileSync(file)).digest("hex");
if (snapshot.id !== "20261117-180033-6dff")
  throw Error(
    "Для другой версии нужно обновить данные стенда, квесты и правила Destroy",
  );
const cache = recipes();
const dir = import.meta.dirname;
const build = path.resolve(dir, "../../destroy-extras-mod/build");
fs.mkdirSync(out, { recursive: true });
const save = (file, rows) =>
  fs.writeFileSync(
    path.join(out, file),
    rows
      .map((row) =>
        row
          .map((s) => String(s ?? "").replace(/[\r\n\t]/g, " "))
          .join("\t")
          .trimEnd(),
      )
      .join("\n") + "\n",
  );
const layers = [["layer", "file", "sha256", "recipes", "tags"]];
const delta = [["layer", "recipe", "source", "change", "before", "after"]];
const additions = new Map(),
  overrides = new Map(),
  candidateTags = [];
const variants = [
  [
    "layer",
    "id",
    "type",
    "inputs",
    "outputs",
    "state",
    "source",
    "rules",
    "gate",
    "alternatives",
    "data",
  ],
];
const variantRecords = [];

const index = new Map([...mods().values()].map((m) => [m.jar, m.sha1]));
const installed = new Map();
function inspect(file, layer) {
  const files = unzipSync(fs.readFileSync(file), {
    filter: (e) => /^data\/[^/]+\/(recipe|tags)\/.+\.json$/.test(e.name),
  });
  let count = 0,
    ntags = 0;
  for (const [name, data] of Object.entries(files)) {
    const text = strFromU8(data);
    const t = /^data\/([^/]+)\/tags\/(item|fluid)\/(.+)\.json$/.exec(name);
    if (t) {
      ntags++;
      if (layer === "candidate" || layer === "released") {
        const v = JSON.parse(text);
        candidateTags.push([
          layer,
          t[2],
          "#" + t[1] + ":" + t[3],
          v.replace ? "replace" : "add",
          v.values.map((x) => x.id ?? x).join(","),
        ]);
      }
      if (layer === "zip") {
        const id = t[1] + ":" + t[3],
          k = t[2],
          key = k + "|" + id;
        const tag = tags().byKey.get(key) ?? { k, i: id, s: [], ops: [] };
        const v = JSON.parse(text);
        tag.s.push({
          s: path.basename(file),
          r: v.replace,
          v: v.values.map((x) => x.id ?? x),
          x: v.remove ?? [],
        });
        tags().byKey.set(key, tag);
      }
      continue;
    }
    const raw = datapackRecipe(name, text);
    if (!raw) continue;
    count++;
    const id = raw.i,
      s = path.basename(file);
    if (layer === "snapshot") installed.set(id, raw);
    if (layer === "zip") {
      if (!overrides.has(id)) overrides.set(id, []);
      overrides.get(id).push(s);
      if (!cache.byId.has(id))
        additions.set(
          id,
          recipeRecord({ ...raw, s }, "kubejs-data", cache.rules),
        );
    }
    if (layer === "candidate" || layer === "released") {
      let before = installed.get(id)?.j;
      if (JSON.stringify(before) !== JSON.stringify(raw.j)) {
        const status = cache.byId.get(id)?.origin;
        if (!status || status === "mod")
          variantRecords.push([
            layer,
            recipeRecord({ ...raw, s }, "mod", cache.rules),
          ]);
        delta.push([
          layer,
          id,
          s,
          status && status !== "mod" ? "overlay" : before ? "changed" : "new",
          JSON.stringify(before),
          JSON.stringify(raw.j),
        ]);
      }
    }
  }
  layers.push([layer, path.basename(file), hash(file), count, ntags]);
}
const mod =
  /^(afc-|ftb-quests-|destroy-|ee-extras-|ie-extras-|incinerator-|create-1\.|electroenergetics-|petrolpark-|TerraFirmaCraft-|TFC-IE-|tfcorewashing-|ImmersiveEngineering-|emi-|jei-|createdieselgenerators-|firmalife-|kubejs-neoforge-)/i;
for (const f of snapshot.files) {
  if (f.path.startsWith("mods/") && mod.test(path.basename(f.path))) {
    const file = path.join(pack, f.path),
      sha1 = index.get(path.basename(file));
    if (
      hash(file) !== f.sha256 ||
      (sha1 &&
        sha1 !== createHash("sha1").update(fs.readFileSync(file)).digest("hex"))
    )
      throw Error("Рассинхронизация индекса " + f.path);
    inspect(file, "snapshot");
  }
}
for (const f of snapshot.files.filter((f) =>
  /^kubejs\/data\/.+\.zip$/.test(f.path),
)) {
  const file = path.join(pack, f.path);
  if (hash(file) !== f.sha256) throw Error(f.path);
  inspect(file, "zip");
}
for (const f of fs
  .readdirSync(released)
  .filter((f) => f.endsWith(".jar"))
  .sort())
  inspect(path.join(released, f), "released");
for (const folder of ["bridge", "libs"])
  for (const f of fs.readdirSync(path.join(build, folder)).sort()) {
    if (f.endsWith(".jar"))
      inspect(
        path.join(build, folder, f),
        f.includes("-devtest") ? "devtest" : "candidate",
      );
  }
save("inventory.tsv", layers);
save("changes.tsv", delta);
save("addon-tags.tsv", [
  ["layer", "kind", "tag", "operation", "members"],
  ...candidateTags,
]);
const all = [...cache.list, ...additions.values()];
const focus =
  /^(destroy(_extras|_bridge)?|ee_extras):|powder\/lime|coal_coke|dust_coke|powder\/coke|bauxite|alumin(um|a)|electroly|petroleum|crude_oil|gasoline|diesel|sulfuric|nitric_acid|transformer_oil|rubber|insulation|polymer|resin|skimmed_milk|olive_oil|canola_oil|plant_oil|cryolite|kaolin|sperrylite|borax|zeolite|quicklime|creosote|lubricant|ethanol|stainless_steel|biodiesel|tfc_plans:metal_dusts/;
const interesting = (r) =>
  [r.i, r.t, ...r.effInputs, ...r.effOutputs].some((i) => focus.test(i)) ||
  /7IHNT|Z960z|cbH7w|AOCIq|Nh1AT|yyMKq|tcegd|mQcIl|o7S7t/.test(r.s);
const dyn = fs
  .readFileSync(path.join(dir, "dynamic.tsv"), "utf8")
  .trimEnd()
  .split("\n")
  .slice(1);
const inputsOf = (r) =>
  r
    .split("\t")
    .slice(3, 6)
    .flatMap((x) => x.split(","))
    .filter(Boolean);
const logistics = fs
  .readFileSync(path.join(dir, "transport.tsv"), "utf8")
  .trimEnd()
  .split("\n")
  .slice(1)
  .flatMap((row) =>
    row
      .split("\t")
      .slice(2, 5)
      .flatMap((x) => x.split(",")),
  );
const dynRefs = new Set([...dyn.flatMap(inputsOf), ...logistics]);
const refs = new Set([...dynRefs].filter((v) => v.startsWith("#"))),
  tagRows = [["kind", "tag", "members"]],
  links = new Map();
for (const [k, t] of tags().byKey) {
  if (!["item", "fluid"].includes(t.k)) continue;
  const values = flattenTag(tags(), t.k, directMembers(t));
  if (
    !values.some((v) => focus.test(v) || dynRefs.has(v)) &&
    !focus.test(t.i) &&
    !refs.has("#" + t.i)
  )
    continue;
  links.set("#" + t.i, values);
}
const rows = [
  [
    "recipe",
    "type",
    "inputs",
    "outputs",
    "state",
    "source",
    "rules",
    "gate",
    "alternatives",
    "data",
  ],
];
function row(r) {
  const rule = [...r.kjsChanged, ...r.kjsRemoved, ...r.kjsMaybe]
    .map((i) => cache.rules[i])
    .map((q) => q.file + ":" + q.line);
  const statuses = [
    r.removed
      ? "disabled"
      : !isActive(r)
        ? "removed"
        : r.kjsMaybe.length
          ? "uncertain"
          : r.kjsChanged.length
            ? "changed"
            : "indexed",
  ];
  if (additions.has(r.i)) statuses.push("zip-only");
  const extra = overrides.get(r.i)?.filter((s) => !r.s.endsWith(s)) ?? [];
  if (extra.length) statuses.push("overlap");
  const components = new Set(),
    speciesTags = new Set();
  function visit(j) {
    if (!j || typeof j !== "object") return;
    for (const [k, v] of Object.entries(j)) {
      if (k === "molecule_tag") speciesTags.add(v);
      if (["cation", "anion", "molecule", "Molecule"].includes(k))
        components.add(v);

      visit(v);
    }
  }
  visit(r.j);
  const fmt = (a) => a.map((v) => (components.has(v) ? "@" + v : v)).join(",");
  // Дополняем MCP только для конкретных форматов. Сырой JSON остаётся в последнем столбце.
  let inputs = [...r.effInputs].map((v) => (speciesTags.has(v) ? "#@" + v : v));
  const outputs = [...r.effOutputs];
  if (
    [
      "immersiveengineering:fermenter",
      "immersiveengineering:squeezer",
    ].includes(r.t) &&
    r.j.fluid?.id
  ) {
    inputs = inputs.filter((v) => v !== r.j.fluid.id);
    if (!outputs.includes(r.j.fluid.id)) outputs.push(r.j.fluid.id);
  }
  if (r.t === "immersiveengineering:coke_oven" && r.j.creosote > 0)
    outputs.push("immersiveengineering:creosote");
  if (
    r.i.startsWith("destroy_extras:metallurgy/bayer_precipitation") &&
    r.j.ingredients?.[0]?.type === "neoforge:single"
  )
    inputs = inputs.filter((v) => !components.has(v));
  if (r.i === "petrolpark:shared/centrifugation/milk")
    inputs = inputs.filter((v) => v !== "petrolpark:shared/skimmed_milk");
  for (const f of r.j.ingredients instanceof Array ? r.j.ingredients : []) {
    if (f?.type === "neoforge:components")
      for (const fluid of f.fluids ?? [])
        if (!inputs.includes(fluid)) inputs.push(fluid);
  }
  if (
    ["destroy_extras:metallurgy", "destroy_extras:electrolysis"].includes(r.t)
  ) {
    for (const [items, dest] of [
      [r.j.ingredients, inputs],
      [r.j.results, outputs],
    ]) {
      for (const f of items) {
        const key = f.components?.["destroy:mixture"]?.TranslationKey;
        if (key && f.type !== "neoforge:single")
          dest.push("~" + key.split(".").pop());
      }
    }
    // Два подходящих варианта католита для одного ингредиента с проверкой состава.
    if (r.i === "destroy_extras:metallurgy/bayer_digest")
      inputs.push("~sodium_hydroxide", "~recovered_sodium_hydroxide");
  }
  if (typeof r.j.catalyst === "string" && !inputs.includes(r.j.catalyst))
    inputs.push(r.j.catalyst);
  for (const v of [...inputs, ...r.effOutputs])
    if (typeof v === "string" && v.startsWith("#")) refs.add(v);
  return [
    r.i,
    r.t,
    fmt(inputs),
    fmt(outputs),
    statuses.join(","),
    r.s,
    [...new Set(rule)].join(","),
    JSON.stringify(r.j["neoforge:conditions"] ?? []),
    extra.join(","),
    JSON.stringify(r.j),
  ];
}
for (const r of all
  .filter(
    (r) =>
      process.env.FULL_PACK === "1" ||
      interesting(r) ||
      r.effInputs.some((v) => links.has(v) || dynRefs.has(v)) ||
      r.effOutputs.some((v) => links.has(v) || dynRefs.has(v)),
  )
  .sort((a, b) => a.i.localeCompare(b.i, "en")))
  rows.push(row(r));
for (const [layer, r] of variantRecords) variants.push([layer, ...row(r)]);
save("variants.tsv", variants);
for (const key of [...refs].sort()) {
  for (const k of ["item", "fluid"]) {
    const tag = tags().byKey.get(k + "|" + key.slice(1));
    if (tag)
      tagRows.push([
        k,
        key,
        flattenTag(tags(), k, directMembers(tag)).sort().join(","),
      ]);
  }
}
save("recipes.tsv", rows);
const speciesRows = fs
  .readFileSync(path.join(dir, "species-tags.tsv"), "utf8")
  .trimEnd()
  .split("\n")
  .slice(1)
  .map((s) => s.split("\t"));
tagRows.push(...speciesRows);
save("tags.tsv", tagRows);
const names = [["id", "name"]];
const registry = items()
  .list.map((it) => it.i)
  .filter((v) => /^destroy(_extras)?:/.test(v));
save("items.tsv", [
  ["id", "name"],
  ...registry.sort().map((v) => [v, itemName(v)]),
]);

for (const v of [
  ...new Set([
    ...dynRefs,
    ...rows.flatMap((r) => r.slice(2, 4).flatMap((x) => x.split(","))),
  ]),
].sort()) {
  if (v && itemName(v)) names.push([v, itemName(v)]);
}
save("names.tsv", names);
console.log(
  snapshot.id,
  cache.list.length,
  rows.length - 1,
  tagRows.length - 1,
  delta.length - 1,
);
