"""Check observed native-first Space routes for the declared fixture settings."""
import json
import sys
from pathlib import Path
root = Path(__file__).resolve().parent
prefix = sys.argv[1] if len(sys.argv) > 1 else "task05c-8f8b3d76"
rows = []
for api in [36,37]:
    folder = root / "results" / f"{prefix}-api{api}-space-settings"
    status = json.loads((folder / "status.json").read_text())
    run = json.loads((folder / "results.json").read_text())
    assert status["complete"] and status["scenarioCount"] == len(run["results"]) == 8
    for scene in run["results"]:
        settings = next(a for a in scene["definition"]["actions"] if a["type"] == "settings")
        checkpoint = next(c for c in scene["checkpoints"] if c["name"] == "gesture")
        trace = [e for e in scene["inputTrace"] if e["uptimeMs"] <= checkpoint["uptimeMs"]]
        results = [(i,e) for i,e in enumerate(trace) if e["boundary"] == "native.onSwipe.result"]
        errors = []
        if len(results) != 1:
            errors.append("native-swipe-result-count")
            observed = {"nativeResultCount":len(results)}
        else:
            index, event = results[0]
            handled = event["values"][0] == 1
            tail = trace[index+1:]
            fallback = [e for e in tail if e["boundary"] == "router.fallback"]
            switches = [e for e in tail if e["boundary"] == "session.switch.end"]
            spaces = [e for e in tail if e["boundary"] == "native.swipeRight"]
            language = len(settings["enabled"]) > 1 and settings["languageGesture"]
            typing = not language and settings["typingGesture"]
            if len(fallback) != (0 if handled else 1): errors.append("fallback-ownership")
            if not handled:
                if len(switches) != int(language): errors.append("language-pool-route")
                if switches and switches[-1]["values"][1] != 1: errors.append("native-language")
                if len(spaces) != int(typing): errors.append("typing-route")
            elif spaces: errors.append("handled-native-also-host-space")
            observed = {"nativeHandled":handled,"fallbackCount":len(fallback),
                        "switchCount":len(switches),"nativeSpaceFallbackCount":len(spaces)}
        rows.append({"id":scene["id"],"api":api,"settings":settings,"actual":observed,
                     "differences":errors,"status":"PASS" if not errors else "PENDING",
                     "editor":{"selection":checkpoint["editor"]["selection"],"composing":checkpoint["editor"]["composing"]},
                     "evidence":str(folder.relative_to(root) / "results.json")})
report = {"rows":rows,"passed":sum(r["status"] == "PASS" for r in rows),"total":len(rows)}
output_prefix = prefix if prefix.startswith("run-") else f"run-{prefix}"
(root / f"{output_prefix}-settings-summary.json").write_text(json.dumps(report,indent=2)+"\n")
print(json.dumps({"passed":report["passed"],"total":report["total"],
                  "unverified":[{"id":r["id"],"api":r["api"],"differences":r["differences"]} for r in rows if r["status"] != "PASS"]}))

