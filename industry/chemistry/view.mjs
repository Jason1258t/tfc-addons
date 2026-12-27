import fs from "node:fs";
import path from "node:path";
const [tables = "tables", target = "dist/chemistry.html"] =
  process.argv.slice(2);
const data = {};
for (const key of [
  "recipes",
  "variants",
  "tags",
  "addon-tags",
  "names",
  "items",
  "species",
  "uses",
  "quests",
  "runtime",
  "dynamic",
  "transport",
  "machines",
]) {
  const root = [
    "species",
    "quests",
    "runtime",
    "dynamic",
    "transport",
    "machines",
  ].includes(key)
    ? import.meta.dirname
    : tables;
  data[key] = fs
    .readFileSync(path.join(root, key + ".tsv"), "utf8")
    .trimEnd()
    .split("\n")
    .slice(1)
    .map((row) => row.split("\t"));
}
const template = fs.readFileSync(
  path.join(import.meta.dirname, "view.html"),
  "utf8",
);
fs.mkdirSync(path.dirname(target), { recursive: true });
fs.writeFileSync(
  target,
  template.replace("/*TABLES*/ null", () =>
    JSON.stringify(data).replaceAll("<", "\\u003c"),
  ),
);
