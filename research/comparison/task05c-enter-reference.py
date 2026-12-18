"""Compare retained original Enter checkpoints; export only numeric/boolean observations."""
import json
from pathlib import Path
root = Path(__file__).resolve().parent
prefix = "task05c-8f8b3d76"
rows = []
for api,reference in [(36,"task05a-api36-original-retry"),(37,"task05a-api37-core-original")]:
    def load(name):
        folder = root/"results"/name
        assert json.loads((folder/"status.json").read_text())["complete"]
        return next(s for s in json.loads((folder/"results.json").read_text())["results"] if s["id"] == "enter")
    original = load(reference)
    own = load(f"{prefix}-api{api}-regression")
    actual = {c["name"]:c["editor"] for c in own["checkpoints"]}
    comparisons = []
    for checkpoint in original["checkpoints"]:
        editor = checkpoint["editor"]
        observed = actual.get(checkpoint["name"],{})
        comparisons.append({"name":checkpoint["name"],"textLength":len(editor["text"]),
            "newlineCount":editor["text"].count("\n"),"spaceBeforeNewline": " \n" in editor["text"],
            "selection":editor["selection"],"composing":editor["composing"],
            "ownTextMatches":observed.get("text") == editor["text"],
            "ownSelectionMatches":observed.get("selection") == editor["selection"],
            "ownComposingMatches":observed.get("composing") == editor["composing"]})
    rows.append({"api":api,"scenario":"enter","reference":reference,
                 "candidate":f"{prefix}-api{api}-regression","checkpoints":comparisons,
                 "scope":"Retained original multiline EditText; not original Compose/WebView proof"})
report = {"rows":rows,"editorContract":"One Enter newline; native word-boundary space is present in retained original checkpoints."}
(root/"run-enter-reference.json").write_text(json.dumps(report,indent=2)+"\n")
print(json.dumps(report))

