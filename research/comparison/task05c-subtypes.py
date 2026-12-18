"""Enable/restore only Flexyboard's declared subtypes on an admitted AVD for picker testing."""
from pathlib import Path
import os
import json
import re
import shlex
import subprocess
import sys
serial, label, action = sys.argv[1:4]
prefix = sys.argv[4] if len(sys.argv) > 4 else "task05c"
assert re.fullmatch(r"[a-zA-Z0-9-]+", prefix)
adb = str(Path.home() / "Library/Android/sdk/platform-tools/adb")
def run(*args):
    return subprocess.run([adb, "-s", serial, *args], check=True, capture_output=True, text=True).stdout.strip()
folder = Path(__file__).resolve().parent
apk = os.environ.get("FLEXYBOARD_IME_APK", str(folder.parents[1] / "app/build/outputs/apk/debug/app-debug.apk"))
subprocess.run(["sh", "-ec", '. "$1"; serial="$2"; check_avd "$3"; check_apk com.flexyboard.app "$4"',
                "check-avd", folder / "avd-guard.sh", serial, label, apk], check=True)
identity = (serial, label, run("shell", "getprop", "ro.boot.qemu.avd_name"),
            run("shell", "getprop", "ro.build.version.sdk"), run("shell", "getconf", "PAGE_SIZE"))
own = "com.flexyboard.app/.ime.KeyboardService"
file = Path(__file__).with_name(f"{prefix}-{label}-system-subtypes.json")
current = run("shell", "settings", "get", "secure", "enabled_input_methods").split(":")
own_before = next((part for part in current if part.split(";")[0] == own), None)
assert own_before is not None
if action == "enable":
    with file.open("x") as evidence:
        json.dump({"identity": identity, "ownBefore": own_before, "ownDuring": own + ";1001;1002"},
                  evidence, indent=2)
    replacement = own + ";1001;1002"
elif action == "restore":
    saved = json.loads(file.read_text())
    assert tuple(saved["identity"]) == identity, "AVD changed since subtype configuration was saved"
    replacement = saved["ownBefore"]
else:
    raise ValueError("enable or restore")
changed = [replacement if part.split(";")[0] == own else part for part in current]
run("shell", "settings put secure enabled_input_methods " + shlex.quote(":".join(changed)))
actual = run("shell", "settings", "get", "secure", "enabled_input_methods").split(":")
assert next(part for part in actual if part.split(";")[0] == own) == replacement
print(json.dumps({"identity": identity, "action": action, "own": replacement,
                  "otherImeEntriesPreserved": [p for p in current if p.split(";")[0] != own] == [p for p in actual if p.split(";")[0] != own]}))
