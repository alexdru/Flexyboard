#!/bin/sh
# Run from the workspace root after building both APK pairs.
set -eu
serial=${1:?serial}
label=${2:?environment label}
prefix=${3:?fresh result prefix}
case "$prefix" in *[!a-zA-Z0-9-]*|"") exit 2 ;; esac
. research/comparison/avd-guard.sh
check_avd "$label"
before_ime=$(device shell settings get secure default_input_method | tr -d '\r')
restore() {
    if test "$before_ime" != null; then device shell ime set "$before_ime" >/dev/null; fi
}
trap restore EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
failed=0
host() {
    suite=$1
    sh research/comparison/task05c-host.sh "$serial" "$label" "$prefix-$label-$suite" "$suite" || failed=1
}
for suite in portrait private-process extraction numeric russian enter-contract landscape landscape-russian; do
    host "$suite"
done
host ime-identity
sh research/comparison/task06a-runtime.sh "$serial" "$label" "$prefix" || failed=1
external() {
    name="$prefix-$label-external"
    evidence="research/comparison/$name.json"
    test ! -e "$evidence" || return 1
    ime_apk=${FLEXYBOARD_IME_APK:-app/build/outputs/apk/debug/app-debug.apk}
    check_apk com.flexyboard.app "$ime_apk" || return 1
    ime_sha=$installed_sha256
    check_apk com.flexyboard.app.test app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk || return 1
    test_sha=$installed_sha256
    device shell am instrument -w -e suite external-lifecycle -e run "$name" \
        com.flexyboard.app.test/com.flexyboard.app.comparison.ComparisonInstrumentation || return 1
    device pull "/sdcard/Android/data/com.flexyboard.app/files/$name.json" "$evidence" || return 1
    python3 - "$evidence" "$name" "$serial" "$avd" "$api" "$page_size" "$ime_sha" "$test_sha" <<'PY'
import json, sys
from pathlib import Path
output, run, serial, avd, api, pages, ime, test = sys.argv[1:]
path = Path(output)
data = json.loads(path.read_text())
assert data["run"] == run
data["environment"] = {"serial": serial, "avd": avd, "api": int(api), "abi": "arm64-v8a",
                       "qemu": 1, "pageSize": int(pages), "installedApkSha256": {"ime": ime, "imeTest": test}}
path.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n")
sys.exit(0 if data["complete"] and len(data["rows"]) == 6 else 1)
PY
}
external || failed=1
for fixture in dictionary-learn-en dictionary-process-restored; do
    sh research/comparison/replay.sh "$serial" flexyboard "$prefix-$label-$fixture" "$fixture" task05b.json || failed=1
done
node research/comparison/assert-reliability.mjs \
    "research/comparison/results/$prefix-$label-dictionary-process-restored" dictionary || failed=1
exit "$failed"
