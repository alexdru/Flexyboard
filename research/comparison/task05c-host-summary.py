import json
import sys
from pathlib import Path
file = Path(sys.argv[1])
run = json.loads(file.read_text())
fields = ["id", "tag", "status", "fixtureMatches", "trackpadSelectionStart", "trackpadMoved",
          "utf16BoundaryReached", "contextActionsStatus", "previousEditorUnchanged",
          "privateWordAbsentBefore", "privateWordAbsentAfter", "persistenceFilesUnchanged",
          "activeMatches", "newImeProcess", "activeAfterProcessRestart", "suggestionLocaleMatches",
          "nativePolicyMatches", "nativePrivateWordAbsent", "nativeNegativeAfterRestart",
          "partialZeroReachedRealEnd", "privateHideShowTextUnchanged", "privateRestartTextUnchanged",
          "semanticStatus", "systemSubtypeMatches", "privateWordAbsentAfterProcessRestart", "observedEditorAction",
          "privateWordAbsentFromSuggestions", "privateAfterEnterFilesUnchanged", "privateWordAbsentAfterEnter",
          "privateRightClampedAtEnd", "recentImeLogExcludesFixture", "recentHostLogExcludesFixture", "reason"]
print(json.dumps({"file": file.name, "complete": run.get("complete"),
                  "rows": [{k: row[k] for k in fields if k in row} for row in run["rows"]]}, ensure_ascii=False))
