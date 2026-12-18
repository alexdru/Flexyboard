"""Compare preserved Task 06A and original checkpoints to a hash-verified Task 06B run."""
import json
import sys
from pathlib import Path

root = Path(__file__).resolve().parent
prefix, label = sys.argv[1:3]
assert label in ("api36", "api37")
baseline = json.loads((root / "task06a-regression-evidence.json").read_text())["api"][label[3:]]


def run(name, current=False):
    directory = root / "results" / name
    status = json.loads((directory / "status.json").read_text())
    result = json.loads((directory / "results.json").read_text())
    assert status["complete"] is True and status["scenarioCount"] == len(result["results"]), name
    assert not status.get("recoveries"), name
    if current:
        device = json.loads((directory / "device.json").read_text())
        assert device["api"] == int(label[3:]) and device["pageSize"] == 4096, name
        assert device["installedApkSha256"] == artifacts, name
    return {row["id"]: row for row in result["results"]}


def compare(reference, current, expected_ids=None):
    expected = run(reference)
    if expected_ids is not None:
        expected = {scenario_id: expected[scenario_id] for scenario_id in expected_ids}
    actual = run(current, current=True)
    rows = []
    for scenario_id, fixture in expected.items():
        actual_row = actual.get(scenario_id, {})
        checkpoints = {c["name"]: c["editor"] for c in actual_row.get("checkpoints", [])}
        differences = []
        for checkpoint in fixture["checkpoints"]:
            name = checkpoint["name"]
            for field in ("text", "selection", "composing"):
                if checkpoint["editor"][field] != checkpoints.get(name, {}).get(field):
                    differences.append(f"{name}.{field}")
        rows.append({"id": scenario_id, "status": "FAIL" if differences else "PASS", "differences": differences})
    return {"reference": reference, "current": current,
            "matched": sum(row["status"] == "PASS" for row in rows), "total": len(rows), "rows": rows}


candidate = f"{prefix}-{label}"
device = json.loads((root / "results" / f"{candidate}-regression" / "device.json").read_text())
artifacts = device["installedApkSha256"]
references = {
    "typing": [(row["reference"], "regression") for row in baseline["originalTyping"]],
    "extended": [(baseline["expandedVsTask05c"]["current"], "regression")],
    "trackpad": [(baseline["trackpadVsTask05c"]["current"], "trackpad")],
    "punctuation": [(baseline["punctuationVsTask05c"]["current"], "punctuation")],
    "spaceSettings": [(baseline["spaceSettingsVsTask05c"]["current"], "space-settings")],
}
result = {"environment": device, "comparisons": {}}
for group, jobs in references.items():
    result["comparisons"][group] = []
    for reference, suite in jobs:
        current = f"{candidate}-{suite}"
        if not (root / "results" / current / "device.json").is_file():
            continue
        result["comparisons"][group].append(compare(reference, current))
d07 = baseline["d07VersusOriginal"]
d07_candidate = f"{candidate}-d07"
if (root / "results" / d07_candidate / "device.json").is_file():
    result["comparisons"]["d07"] = [compare(d07["reference"], d07_candidate, run(d07["current"]))]
with (root / f"{candidate}-summary.json").open("x") as evidence:
    json.dump(result, evidence, indent=2)
print(json.dumps({group: [(row["matched"], row["total"]) for row in rows]
                  for group, rows in result["comparisons"].items()}))
