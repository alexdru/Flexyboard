#!/bin/sh
set -eu
serial=${1:?serial}
label=${2:?api36 or api37}
prefix=${3:?new run prefix}
case "$prefix" in *[!a-zA-Z0-9-]*|"") exit 2 ;; esac
. research/comparison/avd-guard.sh
check_avd "$label"
run="$prefix-$label"
for suite in cursor-burst large-offset moderate-document; do
    sh research/comparison/task05c-host.sh "$serial" "$label" "$run-$suite" "$suite"
done
test_apk=app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
"$sdk/build-tools/36.0.0/aapt" dump badging "$test_apk" | grep -q "^package: name='com[.]flexyboard[.]app[.]test' "
"$adb" -s "$serial" install -r "$test_apk"
check_apk com.flexyboard.app.test "$test_apk"
check_apk com.flexyboard.app "${FLEXYBOARD_IME_APK:-app/build/outputs/apk/debug/app-debug.apk}"
ime_sha256=$installed_sha256
output="research/comparison/$run-snapshot-stress.json"
test ! -e "$output"
"$adb" -s "$serial" shell am instrument -w -e suite snapshot-stress \
    -e run "$run" com.flexyboard.app.test/com.flexyboard.app.comparison.ComparisonInstrumentation
"$adb" -s "$serial" pull /sdcard/Android/data/com.flexyboard.app/files/snapshot-stress.json "$output"
python3 - "$output" "$run" "$serial" "$avd" "$api" "$page_size" "$ime_sha256" <<'PY'
import hashlib
import json
import os
from pathlib import Path
import sys
output, run, serial, avd, api, page_size, ime_sha256 = sys.argv[1:]
file = Path(output)
data = json.loads(file.read_text())
assert data["run"] == run and data["api"] == int(api), "Stale snapshot stress evidence"
data["environment"] = {"serial": serial, "avd": avd, "qemu": 1, "abi": "arm64-v8a",
                       "pageSize": int(page_size), "installedImeSha256": ime_sha256}
data["artifacts"] = {name: hashlib.sha256(Path(path).read_bytes()).hexdigest() for name, path in {
    "ime": os.environ.get("FLEXYBOARD_IME_APK", "app/build/outputs/apk/debug/app-debug.apk"),
    "imeTest": "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk",
}.items()}
assert data["artifacts"]["ime"] == ime_sha256
file.write_text(json.dumps(data, indent=2) + "\n")
print(json.dumps({"run": run, "complete": data["complete"], "rows": len(data["rows"])}))
complete = data["complete"]
for suite in ("cursor-burst", "large-offset", "moderate-document"):
    host = json.loads(file.with_name(f"{run}-{suite}.json").read_text())
    assert host["artifacts"]["ime"] == data["artifacts"]["ime"], suite
    complete = complete and host["complete"]
sys.exit(0 if complete else 1)
PY
