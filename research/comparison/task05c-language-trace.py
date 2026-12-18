import json
import sys
from pathlib import Path
directory = Path(sys.argv[1])
run = json.loads((directory / "results.json").read_text())
rows = []
for scene in run["results"]:
    trace = scene.get("inputTrace", [])
    ups = [e for e in trace if e["boundary"] == "language.touch" and e["values"][0] == 1]
    switches = [e for e in trace if e["boundary"] == "session.switch.end"]
    last = switches[-1] if switches else None
    subsequent = [e for e in trace if e["boundary"] == "session.event" and last and e["uptimeMs"] >= last["uptimeMs"]]
    first = ups[0]["uptimeMs"] if ups else 0
    rows.append({"id": scene["id"], "upCount": len(ups), "switchCount": len(switches),
                 "switchCountAfterFirstUp": sum(e["uptimeMs"] >= first for e in switches),
                 "finalOwner": last["values"] if last else None,
                 "staleOwnerEventsAfterFinalSwitch": sum(e["values"][0] != last["values"][0] for e in subsequent) if last else None,
                 "subsequentLanguageCodes": sorted(set(e["values"][1] for e in subsequent)),
                 "timeline": [{"ms": e["uptimeMs"]-first, "boundary": e["boundary"], "values": e["values"]}
                              for e in trace if e["boundary"] in ["session.switch.end", "system.subtype", "editor.start"]]})
report = {"source": directory.name, "rows": rows}
prefix = directory.name if directory.name.startswith("run-") else "run-" + directory.name
destination = directory.parent.parent / (prefix + "-language-analysis.json")
destination.write_text(json.dumps(report, indent=2) + "\n")
print(json.dumps({"source": report["source"], "rows": [{k:v for k,v in row.items() if k != "timeline"} for row in rows]}))

