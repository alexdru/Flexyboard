#!/bin/sh
# Run from the workspace root with all three APKs built offline.
set -eu
serial=${1:?serial}
label=${2:?environment label}
prefix=${3:?fresh result prefix}
case "$prefix" in *[!a-zA-Z0-9-]*|"") exit 2 ;; esac
. research/comparison/avd-guard.sh
check_avd "$label"
ime_apk=${FLEXYBOARD_IME_APK:-app/build/outputs/apk/debug/app-debug.apk}
ime_test=app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
device install -r "$ime_apk"
device install -r "$ime_test"
check_apk com.flexyboard.app "$ime_apk"
check_apk com.flexyboard.app.test "$ime_test"
before_ime=$(device shell settings get secure default_input_method | tr -d '\r')
restore_ime() {
    if test -n "$before_ime" && test "$before_ime" != null; then
        device shell ime set "$before_ime" >/dev/null
    fi
}
trap restore_ime EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
failed=0
replay() {
    suite=$1
    filter=$2
    fixtures=$3
    if ! sh research/comparison/replay.sh "$serial" flexyboard "$prefix-$label-$suite" "$filter" "$fixtures"; then
        printf 'Incomplete replay: %s %s\n' "$label" "$suite" >&2
        failed=1
    fi
}
replay regression "" scenarios.json
replay trackpad trackpad task05b.json
replay punctuation parity-punct task05a-api36.json
replay d07 parity-regression task05a.json
replay space-settings settings-space task05b.json
replay rapid language-rapid task05b.json
replay dictionary dictionary task05b.json
if test "$label" = api36 || test "$label" = api37; then
    python3 research/comparison/task06b-regression-summary.py "$prefix" "$label" || failed=1
fi
exit "$failed"
