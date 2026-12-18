#!/bin/sh
# Run from any directory. Uses existing APKs, never downloads, clears data, or touches physical devices.
set -eu
serial=${1:?usage: sh replay.sh emulator-5554 original-or-flexyboard run-name optional-filter}
keyboard=${2:?choose original or flexyboard}
run=${3:?choose a new result directory name}
filter=${4:-}
fixture=${5:-scenarios.json}
case "$fixture" in scenarios.json|task05a.json|task05a-api36.json|task05b.json|task08b-learning.json|task08c1-learning.json|input-settings|input-settings-seed|input-settings-probe) ;; *) exit 2 ;; esac
case "${PARITY_ORIENTATION:-portrait}" in portrait|landscape) ;; *) exit 2 ;; esac
case "${PARITY_FORCE_ENGLISH:-true}" in true|false) ;; *) exit 2 ;; esac
case "${PARITY_HEIGHT:-0}" in 0|535|630) ;; *) exit 2 ;; esac
case "${PARITY_PUNCTUATION:--1}" in -1|0|1|2) ;; *) exit 2 ;; esac
case "${PARITY_TRIPLE_SPACE:-true}" in true|false) ;; *) exit 2 ;; esac
case "${PARITY_LEGACY_LAYOUT:-false}" in true|false) ;; *) exit 2 ;; esac
case "${PARITY_DRAG_HOLD:-false}" in true|false) ;; *) exit 2 ;; esac
case "${PARITY_REFERENCE_BACKSPACE_UNDO:-true}" in true|false) ;; *) exit 2 ;; esac
case "${PARITY_GESTURE_LENGTH:-1}" in 0.5|1|1.5|stored) ;; *) exit 2 ;; esac
case "$filter" in *[!a-zA-Z0-9-]*) exit 2 ;; esac
case "$serial" in emulator-[0-9]*) ;; *) exit 2 ;; esac
case "$run" in *[!a-zA-Z0-9-]*|"") exit 2 ;; esac
root=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
. "$root/research/comparison/avd-guard.sh"
test ! -e "$root/research/comparison/results/$run"
check_avd
case "$fixture" in
    task08b-learning.json|task08c1-learning.json)
        test "$environment_label" = api37
        test "$keyboard" = flexyboard
        test -n "${PARITY_ISOLATED_WORDS:-}"
        ;;
    input-settings|input-settings-seed|input-settings-probe)
        test "$environment_label" = api37
        test "$keyboard" = flexyboard
        ;;
esac
test "$("$adb" -s "$serial" shell wm size | tr -d '\r')" = "Physical size: 1080x2400"
test "$("$adb" -s "$serial" shell wm density | tr -d '\r')" = "Physical density: 420"
case "$keyboard" in
    original)
        case "$environment_label" in api36|api37) ;; *) exit 2 ;; esac
        ime=com.syntellia.fleksy.keyboard/.Fleksy
        ;;
    flexyboard) ime=com.flexyboard.app/.ime.KeyboardService ;;
    *) exit 2 ;;
esac
ime_apk=${FLEXYBOARD_IME_APK:-$root/app/build/outputs/apk/debug/app-debug.apk}
test_apk="$root/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
check_apk com.flexyboard.app.test "$test_apk"
test_sha256=$installed_sha256
if test "$keyboard" = flexyboard; then
    check_apk com.flexyboard.app "$ime_apk"
    ime_sha256=$installed_sha256
fi
"$adb" -s "$serial" shell ime enable "$ime"
if test "$keyboard" = flexyboard; then
    # Constructor-only native controls require a fresh own IME process, not a reused session.
    select_system_keyboard
    "$adb" -s "$serial" shell am force-stop com.flexyboard.app
fi
set -- -w -e ime "$ime" -e run "$run" -e fixture "$fixture" \
    -e forceEnglish "${PARITY_FORCE_ENGLISH:-true}" -e height "${PARITY_HEIGHT:-0}" -e punctuationMode "${PARITY_PUNCTUATION:--1}" \
    -e dragHold "${PARITY_DRAG_HOLD:-false}" -e orientation "${PARITY_ORIENTATION:-portrait}"
if test "${PARITY_GESTURE_LENGTH:-1}" != stored; then set -- "$@" -e gestureLength "${PARITY_GESTURE_LENGTH:-1}"; fi
if test -n "${PARITY_TRIPLE_SPACE:-}"; then set -- "$@" -e tripleSpace "$PARITY_TRIPLE_SPACE"; fi
if test -n "${PARITY_LEGACY_LAYOUT:-}"; then set -- "$@" -e legacyLayout "$PARITY_LEGACY_LAYOUT"; fi
if test -n "$filter"; then set -- "$@" -e filter "$filter"; fi
case "$keyboard/$fixture" in
    flexyboard/scenarios.json|flexyboard/task05a.json|flexyboard/task05a-api36.json|flexyboard/task05b.json)
        set -- "$@" -e referenceBackspaceUndo "${PARITY_REFERENCE_BACKSPACE_UNDO:-true}" ;;
esac
case "${PARITY_ISOLATED_WORDS:-}" in
    '') ;;
    *[!a-z0-9-]*) exit 2 ;;
    *) set -- "$@" -e isolatedWords "$PARITY_ISOLATED_WORDS" ;;
esac
"$adb" -s "$serial" shell am instrument "$@" \
    com.flexyboard.app.test/com.flexyboard.app.comparison.ComparisonInstrumentation
"$adb" -s "$serial" pull "/sdcard/Android/data/com.flexyboard.app/files/comparison/$run" "$root/research/comparison/results/$run"
test -s "$root/research/comparison/results/$run/results.json"
node "$root/research/comparison/validate-run.mjs" "$root/research/comparison/results/$run"
if test "$keyboard" = flexyboard; then
    check_apk com.flexyboard.app "$ime_apk"
    test "$installed_sha256" = "$ime_sha256"
    check_apk com.flexyboard.app.test "$test_apk"
    test "$installed_sha256" = "$test_sha256"
    python3 - "$root/research/comparison/results/$run/device.json" "$serial" "$avd" "$api" "$page_size" "$ime_sha256" "$test_sha256" <<'PY'
import json, sys
from pathlib import Path
path, serial, avd, api, page_size, ime, ime_test = sys.argv[1:]
with Path(path).open("x") as evidence:
    json.dump({"serial": serial, "avd": avd, "api": int(api), "qemu": 1, "abi": "arm64-v8a",
               "pageSize": int(page_size), "installedApkSha256": {"ime": ime, "imeTest": ime_test}},
              evidence, indent=2)
PY
fi
# Inspect INSTRUMENTATION_CODE, environment.json, injected flags and complete scenario count.
# Instrumentation return code alone is not a semantic PASS.
