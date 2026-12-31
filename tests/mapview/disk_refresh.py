"""Derive an unloaded map refresh from the Axon renderer suite, then check its production evidence."""
import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
REFRESH = "via_romana map refresh"


def read(file):
    return json.loads(file.read_text(encoding="utf-8-sig"))


def prepare(suite, output):
    defaults = suite["defaults"]
    steps = defaults["steps"]
    refresh = next(i for i, step in enumerate(steps) if step.get("cmd") == REFRESH)
    defaults["steps"] = steps[:refresh] + [
        dict(op="command", cmd="fill 4 -61 6 10 -61 14 minecraft:gold_block"),
        dict(op="tp", x=1024.5, y=-60, z=1024.5),
        dict(op="wait_ticks", ticks=180),
        dict(op="command", cmd="execute unless loaded 4 -61 6 run say DiskTestUnloaded"),
        dict(op="wait_for", chatMatch="DiskTestUnloaded", timeoutTicks=80),
        dict(op="command", cmd=REFRESH),
        dict(op="wait_for", chatMatch="Regenerated Via Romana maps", timeoutTicks=400),
        dict(op="command", cmd="execute unless loaded 4 -61 6 run say DiskTestStillUnloaded"),
        dict(op="wait_for", chatMatch="DiskTestStillUnloaded", timeoutTicks=80),
    ]
    # End away from the road so live chunk capture cannot repair a failed disk read.
    required = {f.parent.name for f in (ROOT / "versions").glob("*/gradle.properties") if not f.parent.name.startswith("1.")}
    suite["cases"] = [case for case in suite["cases"] if case["targets"][0] in required]
    if sorted(case["targets"][0] for case in suite["cases"]) != sorted(required):
        raise ValueError("Expected one renderer case per modern target")
    for case in suite["cases"]:
        case.pop("steps", None)
    if not suite["cases"] or defaults["launchMode"] != "production":
        raise ValueError("Expected a production renderer suite with 26.x targets")
    output.parent.mkdir(exist_ok=True, parents=True)
    output.write_text(json.dumps(suite, indent=2), encoding="utf-8")


def verify(suite, folder, dry_run):
    report = read(folder / "report.json")
    dry = read(dry_run / "report.json")
    cases = {case["id"]: case for case in report["cases"]}
    planned = {case["id"]: case for case in dry["cases"]}
    if report["dryRun"] or not dry["dryRun"] or not dry["ok"] or not suite["cases"]:
        raise ValueError("Missing live cases")
    with tempfile.TemporaryDirectory() as temp:
        for case in suite["cases"]:
            target, = case["targets"]
            row = cases[case["id"]]
            log = folder / row["logs"]
            text = (log / (target + ".log")).read_text(errors="replace")
            if row.get("error") or row["logFailures"] or not all(check["ok"] for check in row["expectLogs"]):
                raise ValueError(f"{target} incomplete run or missing log evidence")
            if re.search(r"Skipping corrupt map chunk|Map (?:refresh|preparation) failed", text):
                raise ValueError(f"{target} skipped or failed terrain")
            result = row["results"][target]
            steps = result["steps"]
            if not result["ok"] or len(steps) != len(suite["defaults"]["steps"]) or not all(step["ok"] for step in steps):
                raise ValueError(f"{target} did not complete the unloaded refresh")
            prod = row["production"][target]
            expected = planned[case["id"]]
            profile = expected["production"][target]
            renderer, = [jar for jar in expected["resolved"]["targets"][target]["jars"] if jar["name"].startswith("sodium-")]
            release, = [mod for mod in prod["mods"] if mod["kind"] == "release"]
            sodium, = [mod for mod in prod["mods"] if mod["name"].startswith("sodium-")]
            if (prod["loaderVersion"] != prod["projectLoaderVersion"] or sodium["sha512"] != renderer["sha512"]
                    or any(prod[k] != profile[k] for k in ("minecraft", "loader", "loaderVersion"))):
                raise ValueError(f"{target} wrong loader or Sodium build: {sodium['name']}")
            planned_jar, = [mod for mod in profile["mods"] if mod["kind"] == "release"]
            digest = hashlib.sha512(Path(case["artifacts"][target]).read_bytes()).hexdigest()
            if digest != release["sha512"] or digest != planned_jar["sha512"]:
                raise ValueError(f"{target} release changed")
            source, = [log / name for name in row["archivedFiles"]
                       if not {"the_end", "the_nether", "DIM1", "DIM-1"}.intersection(Path(name).parts)]
            destination = Path(temp, target)
            destination.mkdir()
            shutil.copyfile(source, destination / "source-v8.mv")
        subprocess.run([str(ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")),
                        ":1.21.1-fabric:chunkGenerationStatus", "--init-script",
                        "tests/mapview/chunk-generation-status.init.gradle.kts", f"-PdiskRefreshDir={temp}"],
                       cwd=ROOT, check=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=("prepare", "verify"))
    parser.add_argument("suite", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--dry-run", type=Path)
    args = parser.parse_args()
    if args.action == "prepare":
        prepare(read(args.suite), args.output)
    elif args.dry_run:
        verify(read(args.suite), args.output, args.dry_run)
    else:
        parser.error("verify needs --dry-run <dry run report directory>")
