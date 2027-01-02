"""Offline reconciliation of #1245. No stand calls. A successful audit includes recorded failures."""
import re
from pathlib import Path

from window import COLD, INDUSTRY, read, require, sha

HERE = Path(__file__).parent
FILES = INDUSTRY.parent / "forge-1230-preflight"
PLANS = {
    "window": ("win", "60cf23fca373a5226d022a4bc7963679952ca2a976d4f5578b23762a23961a3d"),
    "guide": ("guide", "f15eaf0bfb64fc9d6d8b733b0c3b6df0964ef5f6e46681f4a345af333a611b81"),
    "look": ("look", "dd6ea6de7823a449ff9539803ad7e1112ee18f38f0a8aeb0142f6ef363de89f5"),
    "cfd": ("fix", "369d24bb5b3d90798593eafad9c0af0844e2e2cf8a45821879307191e3b3791e"),
    "b72": ("fix", "d8910d0a0dba875cc19adb72c2317551c2c2018d5ee1b410233c0cd945181032"),
    "cold02": ("fix", "52a087b309d67cc3ebb68d620e1efae423ccf22d6a0982fb0943feb529b09529"),
    "fall03": ("fall", "90d7afa471d957babc9e76051057a28f92ad1023d144f41c8e3a3cbca8394fc9"),
}
CANCELLED = {"FR18-DANGER-14679cbd-01-danger", "FR18-COLD-14679cbd-01-thaw",
             "FR18-DANGER-cfd148fb-02-danger"}
FAILED = {"win-rescue", "win-book", "guide-client", "win-cold", "fix-rescue"}


def jobs(plan):
    for key, chain in plan.items():
        if "descriptor" not in chain:
            yield key, chain["input"], chain["expect"]
        else:
            for step, job in zip(chain["descriptor"]["steps"], chain["jobs"], strict=True):
                yield step["name"], job["input"], job["expect"]


def verify(label, query, expected, base):
    def file(suffix):
        return FILES / (label + "." + suffix)

    proof = read(file("proof.json"))
    job = proof["job"]
    require(re.fullmatch(r"\d{8}-\d{6}-[a-f0-9]{4}", job), label)
    checked = {file(s).name: sha(file(s)) for s in ("request.json", "receipt.txt", "metadata.txt", "markers.txt")}
    require(checked == proof["checked"], label + " file digests")
    require(query["resultMode"] == "metadata", label + " result mode")
    require(query == read(file("request.json")) and query["requestKey"] == proof["requestKey"], label + " request")
    require(file("receipt.txt").read_text().startswith("Задание " + job + " "), label + " ID")
    meta = file("metadata.txt").read_text()
    raw = file("markers.txt").read_text()
    require(meta.startswith("Задание " + job + " ") and "Задание " + job + "," in raw, label + " logs")
    parent = query.get("after")
    require(parent == proof["parent"] == query.get("worldJob"), label + " parent")
    require([parent] * bool(parent) == re.findall(r"^мир: копия (\S+)", meta, re.M), label + " world")
    guide = base["guide"]
    require(proof["snapshot"] == query["snapshot"] == guide["snapshot"] and proof["snapshot"] in meta, label)
    require(proof["manifest"] == guide["manifestSha256"] and proof["manifest"] in meta, label + " snapshot")
    pair = read(HERE / (proof["head"][:8] + ".json"))
    require(pair["commit"] == proof["head"] and proof["head"][:8] in query["requestKey"], label + " revision")
    require(all(base[k] == pair[k] for k in ("dependencies", "main", "guide")), label + " profile")
    mods = {path: sha(Path(path)) for path in query["mods"]}
    # The window proof lists the Frontier pair. Industry replacements appear in
    # the exact request and the server metadata, checked independently below.
    recorded = {p: v for p, v in mods.items() if not Path(p).is_relative_to(INDUSTRY)}
    require(proof["mods"] in (recorded, mods), label + " mods")
    for path, digest in mods.items():
        require(Path(path).name + " " + digest in meta, label + " metadata " + path)
    overlay = Path(query["overlay"])
    book = label.startswith(("guide-", "look-"))
    assets = {str(f.relative_to(overlay)): sha(f) for f in overlay.rglob("*") if f.is_file()}
    wanted = guide["overlay"] if book else {"mods/" + k: v for k, v in base["dependencies"].items()}
    require(assets == wanted, label + " overlay")
    required = base["main"] | pair["devtest"] | (base["dependencies"] if book else {})
    if label.endswith(("-cold", "-thaw")):
        required.update({Path(path).name: digest for path, digest in COLD.values()})
    require({Path(p).name: v for p, v in mods.items()} == required, label + " JAR")
    markers = "\n".join(line for line in raw.splitlines() if line.startswith("["))
    ok = label not in FAILED
    require(proof["verdict"] == ("passed" if ok else "failed") and proof["scenario"] is ok, label + " verdict")
    if ok:
        require("Приёмка: ПРОЙДЕНА." in meta and all(m in markers for m in expected), label + " expected")
        require("ASSERTFAIL" not in markers and "SCENE END FAIL" not in markers, label + " error")
        if query.get("saveWorld"):
            require("мир сохранён:" in meta, label + " save")
    else:
        require("ASSERTFAIL" in markers or "SCENE END FAIL" in markers, label + " missing rejection")
    return job, sha(file("proof.json"))


def audit():
    base = read(HERE / "14679cbd.json")
    seen = set()
    observed = set()
    skipped = set()
    for name, (prefix, digest) in PLANS.items():
        plan = FILES / ("FR18-" + name + ".json")
        require(sha(plan) == digest, name + " plan")
        saved = {}
        for step, query, expected in jobs(read(plan)["plan"]):
            label = prefix + "-" + step
            if query["requestKey"] in CANCELLED:
                require(not any(read(p)["requestKey"] == query["requestKey"]
                                for p in FILES.glob("*-" + step + ".request.json")), "cancelled " + label)
                skipped.add(query["requestKey"])
                continue
            require(label not in observed, "duplicate step " + label)
            observed.add(label)
            if "after" in query:
                query["after"] = query["worldJob"] = saved[query["after"].removeprefix("PENDING_NEW_")]
            job, proof = verify(label, query, expected, base)
            require(job not in seen, "duplicate ID " + job)
            seen.add(job)
            if label not in FAILED and query.get("saveWorld"):
                saved[step] = job
            print(label, job, query.get("after", "-"), "FAIL" if label in FAILED else "PASS", proof)
    require(skipped == CANCELLED and FAILED <= observed, "incomplete window")


if __name__ == "__main__":
    audit()
