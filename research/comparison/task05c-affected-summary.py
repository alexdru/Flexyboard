"""Checkpoint comparisons and explicitly labelled editor-operation timing."""
import json
import statistics
import sys
from pathlib import Path
root = Path(__file__).resolve().parent
prefix = sys.argv[1] if len(sys.argv) > 1 else "task05c-8f8b3d76"
def load(name):
    folder = root / "results" / name
    status = json.loads((folder / "status.json").read_text())
    data = json.loads((folder / "results.json").read_text())
    assert status["complete"] and status["scenarioCount"] == len(data["results"]), name
    return data, status
def compare(reference, candidate):
    before, _ = load(reference)
    after, status = load(candidate)
    old = {r["id"]:r for r in before["results"]}
    rows = []
    for row in after["results"]:
        reference_row = old.get(row["id"])
        differences = []
        if reference_row is None:
            differences.append("missing-reference")
        else:
            checkpoints = {c["name"]:c["editor"] for c in reference_row["checkpoints"]}
            if len(checkpoints) != len(row["checkpoints"]):
                differences.append("checkpoint-count")
            for cp in row["checkpoints"]:
                expected = checkpoints.get(cp["name"])
                for field in ["text", "selection", "composing"]:
                    if expected is None or cp["editor"][field] != expected[field]:
                        differences.append(cp["name"] + "." + field)
        rows.append({"id": row["id"], "status": "MATCH" if not differences else "UNVERIFIED",
                     "differences": differences})
    return {"reference":reference, "candidate":candidate, "matched":sum(r["status"] == "MATCH" for r in rows),
            "total":len(rows), "recoveries":status.get("recoveries"), "rows":rows}
def stats(values):
    return {"n":len(values), "min":min(values), "p50":statistics.median(values), "max":max(values)} if values else None
def timing(name):
    data, _ = load(name)
    rows, firsts, intervals = [], [], []
    for scene in data["results"]:
        downs = [e for e in scene["events"] if e["action"] == 0]
        down = downs[-1]
        up = next(e for e in scene["events"] if e["action"] == 1 and e["downTime"] == down["downTime"])
        operations = [o for o in scene["operations"] if o["operation"] in ["setComposingText", "deleteSurroundingText"]
                      and down["eventTime"] <= o["uptimeMs"] < up["eventTime"]]
        times = [o["uptimeMs"] for o in operations]
        deltas = [b-a for a,b in zip(times,times[1:])]
        first = times[0]-down["eventTime"] if times else None
        if first is not None: firsts.append(first)
        intervals.extend(deltas)
        rows.append({"id":scene["id"], "actualMs":up["eventTime"]-down["eventTime"],
                     "firstMs":first, "preUpOperationCount":len(times), "preUpIntervalsMs":deltas,
                     "operationNames":sorted(set(o["operation"] for o in operations))})
    return {"source":name, "rows":rows, "firstMs":stats(firsts), "preUpIntervalMs":stats(intervals),
            "scope":"Editor setComposingText/deleteSurroundingText operations; not Handler/native entry timing"}
report = {"fullEquivalence":False, "api":{}}
for api in [36,37]:
    current = f"{prefix}-api{api}"
    previous = f"task05b-acceptance-api{api}"
    original = "task05a-api36-original-retry" if api == 36 else "task05a-api37-original-regression"
    report["api"][str(api)] = {
        "d07Original":compare(original, current+"-d07"),
        "d07PreviousOwn":compare(previous+"-punctuation",current+"-d07"),
        "punctuationPreviousOwn":compare(previous+"-punctuation-matrix",current+"-punctuation"),
        "slowLeftPreviousOwn":compare(previous+"-slow-left",current+"-slow-left"),
        "deletePreviousOwn":compare(previous+("-delete-retry" if api == 36 else "-delete"),current+"-delete"),
        "deleteTiming":timing(current+"-delete")}
output_prefix = prefix if prefix.startswith("run-") else f"run-{prefix}"
(root / f"{output_prefix}-affected-summary.json").write_text(json.dumps(report,indent=2)+"\n")
print(json.dumps({api:{key:{"matched":v.get("matched"),"total":v.get("total")} if "matched" in v
                           else {"firstMs":v["firstMs"],"preUpIntervalMs":v["preUpIntervalMs"]}
                       for key,v in data.items()} for api,data in report["api"].items()}))

