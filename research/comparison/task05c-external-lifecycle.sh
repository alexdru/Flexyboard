#!/bin/sh
set -eu
serial=${1:?serial}
label=${2:?api label}
name=${3:?new evidence name}
case "$name" in *[!a-zA-Z0-9-]*|"") exit 2 ;; esac
adb=$HOME/Library/Android/sdk/platform-tools/adb
test "$("$adb" -s "$serial" shell getprop ro.kernel.qemu | tr -d '\r')" = 1
avd=$("$adb" -s "$serial" shell getprop ro.boot.qemu.avd_name | tr -d '\r')
api=$("$adb" -s "$serial" shell getprop ro.build.version.sdk | tr -d '\r')
case "$serial/$label/$avd/$api" in
 emulator-5554/api36/Medium_Phone_API_36.0/36|emulator-5556/api37/Medium_Phone_API_37.0/37) ;;
 *) exit 2 ;;
esac
test ! -e "research/comparison/$name.json"
"$adb" -s "$serial" install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
"$adb" -s "$serial" install -r diagnostics/EditorCompatibility/app/build/outputs/apk/debug/app-debug.apk
"$adb" -s "$serial" install -r diagnostics/EditorCompatibility/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
"$adb" -s "$serial" shell ime set com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME
"$adb" -s "$serial" shell ime set com.flexyboard.app/.ime.KeyboardService
"$adb" -s "$serial" shell am instrument -w -e suite external-lifecycle -e run "$name" com.flexyboard.app.test/com.flexyboard.app.comparison.ComparisonInstrumentation
"$adb" -s "$serial" pull "/sdcard/Android/data/com.flexyboard.app/files/$name.json" "research/comparison/$name.json"
python3 - "$name" "$serial" "$avd" "$api" <<'PY'
import hashlib, json, sys
from pathlib import Path
name, serial, avd, api = sys.argv[1:]
file = Path("research/comparison") / (name + ".json")
data = json.loads(file.read_text())
assert data["run"] == name
data["environment"] = {"serial": serial, "avd": avd, "api": int(api), "qemu": 1}
data["artifacts"] = {k:hashlib.sha256(Path(v).read_bytes()).hexdigest() for k,v in {
 "ime":"app/build/outputs/apk/debug/app-debug.apk",
 "imeTest":"app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk",
 "host":"diagnostics/EditorCompatibility/app/build/outputs/apk/debug/app-debug.apk",
 "hostTest":"diagnostics/EditorCompatibility/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"}.items()}
file.write_text(json.dumps(data,indent=2)+"\n")
print(json.dumps({"run":name,"complete":data["complete"],"rows":len(data["rows"])}))
PY
