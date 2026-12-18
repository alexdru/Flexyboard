"""Five learning evidence levels kept separate. Fixed fixture indices, never word contents."""
import json
from pathlib import Path
root = Path(__file__).resolve().parent
prefix = "task05c-8f8b3d76"
report = {"nativeNotificationsAreNotHostEvents":True,"ranking":"UNVERIFIED","rows":[]}
for api in [36,37]:
    for suffix in ["dictionary","learn-before-process","process-restored"]:
        directory = root/"results"/f"{prefix}-api{api}-{suffix}"
        status = json.loads((directory/"status.json").read_text())
        assert status["complete"]
        for scene in json.loads((directory/"results.json").read_text())["results"]:
            probes = []
            for cp in scene["checkpoints"]:
                probes.append({"checkpoint":cp["name"],"probes":[
                    {"fixtureIndex":p["values"][0],"hostStored":p["values"][1] == 1,
                     "nativeLowerKnown":p["values"][2] == 1,"nativeLowerWordType":p["values"][3],
                     "nativeTitleKnown":p["values"][4] == 1} for p in cp.get("dictionaryProbes",[])]})
            trace = scene.get("inputTrace",[])
            report["rows"].append({"api":api,"scenario":scene["id"],"source":str(directory.relative_to(root)/"results.json"),
                "hostEventKinds":[e["values"][0] for e in trace if e["boundary"] == "dictionary.hostEvent"],
                "nativeNotificationKinds":[e["values"][0] for e in trace if e["boundary"] == "dictionary.notification"],
                "checkpoints":probes,"suggestionRanking":"UNVERIFIED"})
(root/"run-learning-summary.json").write_text(json.dumps(report,indent=2)+"\n")
print(json.dumps({"rows":len(report["rows"]),"nativeNotificationCount":sum(len(r["nativeNotificationKinds"]) for r in report["rows"])}))

