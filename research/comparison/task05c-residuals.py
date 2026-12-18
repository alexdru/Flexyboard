"""Bounded re-analysis of existing numeric traces, without dumping synthetic editor text."""
import json
import statistics
from pathlib import Path
root = Path(__file__).resolve().parent
def load(name):
    directory = root / "results" / name
    status = json.loads((directory / "status.json").read_text())
    assert status["complete"], name
    return json.loads((directory / "results.json").read_text())
def stats(values):
    return {"n": len(values), "min": min(values), "p50": statistics.median(values), "max": max(values)} if values else None
def edge(name):
    run = load(name)
    scene = next(row for row in run["results"] if row["id"] == "trackpad-left-edge")
    events = scene["events"]
    down = next(e for e in events if e["action"] == 0)
    move = next(e for e in events if e["downTime"] == down["downTime"] and e["action"] == 2)
    up = next(e for e in events if e["downTime"] == down["downTime"] and e["action"] == 1)
    arrows = [o["uptimeMs"] for o in scene["operations"] if o["operation"] == "sendKeyEvent"
              and o["arguments"][:2] == [0, 21] and down["eventTime"] <= o["uptimeMs"] <= up["injectionEnd"] + 200]
    fires = [e["uptimeMs"] for e in scene.get("inputTrace", []) if e["boundary"] == "trackpad.timer.fire"
             and down["eventTime"] <= e["uptimeMs"] <= up["injectionEnd"] + 200]
    released = next(c["editor"] for c in scene["checkpoints"] if c["name"] == "released")
    return {"run": name, "actualMoveMs": move["eventTime"] - down["eventTime"],
            "actualUpMs": up["eventTime"] - down["eventTime"],
            "moveInjectionMs": move["injectionEnd"] - move["injectionBegin"],
            "upInjectionMs": up["injectionEnd"] - up["injectionBegin"],
            "dpadCount": len(arrows), "moveToFirstDpadMs": arrows[0] - move["eventTime"] if arrows else None,
            "dpadIntervalsMs": stats([b-a for a,b in zip(arrows, arrows[1:])]),
            "afterUpDpadCount": sum(t > up["eventTime"] for t in arrows),
            "ownTimerFireCount": len(fires), "ownTimerIntervalsMs": stats([b-a for a,b in zip(fires, fires[1:])]),
            "releasedSelection": released["selection"], "releasedComposing": released["composing"]}
previous = json.loads((root / "task05b-final-evidence.json").read_text())
report = {"edge": {}, "holdDelete": {}, "verdict": "UNVERIFIED",
          "limits": ["Original Handler/native timestamps are unavailable.",
                     "DPAD/editor timestamps include main-thread and IPC work.",
                     "A scheduling-period, cooldown or deletion-count change is not justified by these traces."]}
for api in ["api36", "api37"]:
    report["edge"][api] = {
        "original": edge("task05b-acceptance-" + api + "-original-arrows"),
        "previousOwn": edge("task05b-acceptance-" + api + "-trackpad")}
    report["holdDelete"][api] = {
        key: {field: value[field] for field in ["actualMs", "firstMs", "intervalMs"]}
        for key, value in previous["holdDelete"][api].items() if isinstance(value, dict) and "firstMs" in value}
(root / "run-residuals.json").write_text(json.dumps(report, indent=2) + "\n")
print(json.dumps(report))

