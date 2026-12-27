import fs from "node:fs";
import path from "node:path";
const dir = import.meta.dirname;
const root = process.argv[2] || path.join(dir, "tables");
const read = (file, base = root) =>
  fs
    .readFileSync(path.join(base, file + ".tsv"), "utf8")
    .trimEnd()
    .split("\n")
    .slice(1)
    .map((s) => s.split("\t"));
const arr = (s) => (s ? s.split(",").filter(Boolean) : []);
const variant = read("variants"),
  recipes = read("recipes"),
  baseTags = read("tags");
const runtime = new Map(read("runtime", dir));
const mapData = (profile) => {
  const edges = new Map(),
    tags = new Map();
  const entry = (id) => {
    if (!edges.has(id)) edges.set(id, { from: new Set(), to: new Set() });
    return edges.get(id);
  };
  for (const [kind, id, values] of baseTags) {
    if (!tags.has(id)) tags.set(id, new Set());
    for (const v of arr(values)) tags.get(id).add(v);
  }
  for (const [layer, kind, id, mode, values] of read("addon-tags"))
    if (layer === profile) {
      if (!tags.has(id) || mode === "replace") tags.set(id, new Set());
      for (const v of arr(values)) tags.get(id).add(v);
    }
  function link(id, side, key, seen = new Set()) {
    if (seen.has(id)) return;
    seen.add(id);
    entry(id)[side].add(key);
    if (tags.has(id)) for (const v of tags.get(id)) link(v, side, key, seen);
  }
  function edge(key, input, output) {
    for (const v of input) link(v, "to", key);
    for (const v of output) link(v, "from", key);
  }
  const cat = new Map(recipes.map((r) => [r[0], r]));
  for (const [layer, ...r] of variant) if (layer === profile) cat.set(r[0], r);
  const machines = new Map(read("machines", dir));
  for (const [id, type, i, o, status] of cat.values()) {
    const enabled = profile === "candidate" ? runtime.get(id) : undefined;
    if (enabled === "false" || (!enabled && /removed|disabled/.test(status)))
      continue;
    const input = arr(i);
    if (machines.has(type)) input.push(machines.get(type));
    edge(id, input, arr(o));
  }
  for (const [kind, source, id, i, requires, o] of read("dynamic", dir))
    if (kind !== "generic-rule")
      edge(
        source + "/" + id,
        [
          ...arr(i),
          ...arr(requires),
          ...(kind === "world" ? [] : ["destroy:vat_controller"]),
        ],
        arr(o),
      );
  for (const [layer, id, i, requires, o] of read("transport", dir))
    if (layer === "all" || profile !== "snapshot")
      edge(id, [...arr(i), ...arr(requires)], arr(o));
  return edges;
};
const profiles = ["snapshot", "released", "candidate"].map(mapData);
const rows = [
  [
    "node",
    "S_in",
    "S_out",
    "R_in",
    "R_out",
    "C_in",
    "C_out",
    "candidate_sources",
    "candidate_consumers",
  ],
];
const registry = [...read("items"), ...read("species", dir)].map(([id]) => id);
const nodes = [
  ...new Set([...registry, ...profiles.flatMap((p) => [...p.keys()])]),
]
  .filter((v) => /^@?destroy(_extras)?:/.test(v))
  .sort();
for (const node of nodes) {
  const info = profiles.map(
    (p) => p.get(node) || { from: new Set(), to: new Set() },
  );
  const examples = (set) => [...set].sort().slice(0, 5).join(",");
  rows.push([
    node,
    ...info.flatMap((o) => [o.from.size, o.to.size]),
    examples(info[2].from),
    examples(info[2].to),
  ]);
}
const result = rows.map((r) => r.join("\t").trimEnd()).join("\n") + "\n";
fs.writeFileSync(path.join(root, "uses.tsv"), result);
console.log(
  "Узлы",
  nodes.length,
  "узлы всех пространств имён по профилям",
  profiles.map((p) => p.size),
);
