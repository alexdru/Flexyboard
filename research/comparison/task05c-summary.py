"""Compare complete synthetic checkpoints, preserving privacy-safe summary metadata."""
import json
from pathlib import Path
import sys
root = Path(__file__).resolve().parent
prefix, api = sys.argv[1:3]
def load(name):
    directory = root / "results" / name
    status = json.loads((directory / "status.json").read_text())
    result = json.loads((directory / "results.json").read_text())
    assert status["complete"] and status["scenarioCount"] == len(result["results"]), name
    return result, status
def compare(reference, candidate, ids=None):
    before, _ = load(reference)
    after, status = load(candidate)
    rows = []
    by_id = {x["id"]: x for x in after["results"]}
    for a in before["results"]:
        if ids and not ids(a["id"]):
            continue
        b = by_id.get(a["id"])
        if b is None:
            rows.append({"id": a["id"], "status": "UNVERIFIED", "differences": ["missing-scenario"]})
            continue
        differences = []
        snapshots = {c["name"]: c for c in b["checkpoints"]}
        for initial in a["checkpoints"]:
            final = snapshots.get(initial["name"])
            for field in ["text", "selection", "composing"]:
                if final is None or initial["editor"][field] != final["editor"][field]:
                    differences.append(initial["name"] + "." + field)
        rows.append({"id": a["id"], "status": "MATCH" if not differences else "UNVERIFIED",
                     "differences": differences})
    return {"reference": reference, "candidate": candidate, "recoveries": status.get("recoveries"),
            "matched": sum(r["status"] == "MATCH" for r in rows), "total": len(rows), "rows": rows}
candidate = prefix + "-" + api
host = json.loads((root / (candidate + "-editors.json")).read_text())
report = {
    "apkSha256": host["artifacts"]["ime"],
    "typing": compare("task05b-" + api + "-original-typing", candidate + "-regression"),
    "neighbor": compare("task05b-" + api + "-original-neighbor", candidate + "-regression"),
    "broadPreviousOwn": compare("task05b-" + api + "-regression-final", candidate + "-regression"),
    "trackpadPreviousOwn": compare("task05b-acceptance-" + api + "-trackpad", candidate + "-trackpad"),
}
dictionary, status = load(candidate + "-dictionary")
report["dictionary"] = []
for scenario in dictionary["results"]:
    events = scenario.get("inputTrace", [])
    notifications = [e["values"] for e in events if e["boundary"] == "dictionary.notification"]
    report["dictionary"].append({"id": scenario["id"], "nativeNotifications": notifications,
        "hostEventKinds": [e["values"][0] for e in events if e["boundary"] == "dictionary.hostEvent"]})
destination = root / (candidate + "-summary.json")
destination.write_text(json.dumps(report, indent=2) + "\n")
print(json.dumps({key: {k: v for k, v in value.items() if k in ["matched", "total", "recoveries"]}
                  for key, value in report.items() if isinstance(value, dict)}))
