#!/bin/sh
# Run from the workspace root. Only the regular API 37 AVD is admitted.
set -eu
serial=${1:?serial}
prefix=${2:?run prefix}
case "$prefix" in run-*) ;; *) exit 2 ;; esac
case "$prefix" in *[!a-zA-Z0-9-]*) exit 2 ;; esac
. research/comparison/avd-guard.sh
check_avd api37
ime_apk=app/build/outputs/apk/debug/app-debug.apk
test_apk=app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
device install -r "$ime_apk"
device install -r "$test_apk"
check_apk com.flexyboard.app "$ime_apk"
ime_sha=$installed_sha256
check_apk com.flexyboard.app.test "$test_apk"
test_sha=$installed_sha256
before=$(device shell settings get secure default_input_method | tr -d '\r')
backup="files/$prefix-settings-backup.json"
saved=none
restore_settings() {
    test "$saved" != none || return 0
    select_system_keyboard >/dev/null
    device shell am force-stop com.flexyboard.app
    if test "$saved" = file; then
        device shell run-as com.flexyboard.app mv "$backup" files/keyboard-settings.json
    else
        device shell run-as com.flexyboard.app rm -f files/keyboard-settings.json
    fi
    saved=none
}
restore() {
    restore_settings
    if test "$before" != null; then device shell ime set "$before" >/dev/null; fi
}
trap restore EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

failed=0
export PARITY_FORCE_ENGLISH=false
export PARITY_GESTURE_LENGTH=stored
run_cases() {
    name=$1
    filter=$2
    fixture=$3
    if sh research/comparison/replay.sh "$serial" flexyboard "$name" "$filter" "$fixture"; then
        if test "$fixture" != input-settings-seed; then
            node research/comparison/assert-input-settings.mjs "research/comparison/results/$name" \
                > "research/comparison/$name-checks.json" || failed=1
        fi
    else
        failed=1
    fi
}

run_cases "$prefix-portrait" "" input-settings
PARITY_ORIENTATION=landscape run_cases "$prefix-landscape" "" input-settings

# The seed is intentionally retained across a force-stop by replay.sh. Back up and
# restore the app's settings only, with its process stopped for the restore.
device shell run-as com.flexyboard.app mkdir -p files
if device shell run-as com.flexyboard.app test -f files/keyboard-settings.json; then
    device shell run-as com.flexyboard.app test ! -e "$backup"
    device shell run-as com.flexyboard.app cp files/keyboard-settings.json "$backup"
    saved=file
else
    saved=absent
fi
run_cases "$prefix-seed" "" input-settings-seed
run_cases "$prefix-restart" "" input-settings-probe
restore_settings

name="$prefix-lifecycle"
evidence="research/comparison/$name.json"
test ! -e "$evidence"
check_avd api37
check_apk com.flexyboard.app "$ime_apk"
test "$installed_sha256" = "$ime_sha"
check_apk com.flexyboard.app.test "$test_apk"
test "$installed_sha256" = "$test_sha"
device shell am instrument -w -e suite input-lifecycle -e run "$name" \
    com.flexyboard.app.test/com.flexyboard.app.comparison.ComparisonInstrumentation
device pull "/sdcard/Android/data/com.flexyboard.app/files/$name.json" "$evidence"
python3 - "$evidence" "$name" "$serial" "$avd" "$api" "$page_size" "$ime_sha" "$test_sha" <<'PY' || failed=1
import json
import sys
from pathlib import Path

output, run, serial, avd, api, pages, ime, test = sys.argv[1:]
path = Path(output)
data = json.loads(path.read_text())
assert data["run"] == run
data["environment"] = {
    "serial": serial, "avd": avd, "api": int(api), "abi": "arm64-v8a",
    "qemu": 1, "pageSize": int(pages), "installedApkSha256": {"ime": ime, "imeTest": test},
}
path.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n")
print(json.dumps({"complete": data["complete"], "rows": len(data["rows"])}))
sys.exit(0 if data["complete"] else 1)
PY
exit "$failed"
