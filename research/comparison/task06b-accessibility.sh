#!/bin/sh
# Run from the workspace root. TalkBack uses the installed official service.
# talkback-ui waits for a touch and double tap through the emulator window.
set -eu
serial=${1:?serial}
label=${2:?environment label}
run=${3:?fresh run name}
mode=${4:-tree}
case "$run" in *[!a-zA-Z0-9-]*|"") exit 2 ;; esac
case "$mode" in tree|talkback|talkback-keys|talkback-ui) ;; *) exit 2 ;; esac
. research/comparison/avd-guard.sh
check_avd "$label"
output="research/comparison/$run.json"
test ! -e "$output"
ime_apk=app/build/outputs/apk/debug/app-debug.apk
ime_test=app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
check_apk com.flexyboard.app "$ime_apk"
ime_sha=$installed_sha256
check_apk com.flexyboard.app.test "$ime_test"
test_sha=$installed_sha256
saved_keyboard=$(device shell settings get secure default_input_method | tr -d '\r')
saved_services=$(device shell settings get secure enabled_accessibility_services | tr -d '\r')
saved_enabled=$(device shell settings get secure accessibility_enabled | tr -d '\r')
saved_exploration=$(device shell settings get secure touch_exploration_enabled | tr -d '\r')
talkback_package=com.google.android.marvin.talkback
notification_permission=android.permission.POST_NOTIFICATIONS
notification_state() {
    device shell dumpsys package "$talkback_package" |
        grep -F "$notification_permission: granted=" | head -n 1
}
saved_notifications=
if test "$mode" != tree; then saved_notifications=$(notification_state); fi
restore_notifications() {
    case "$saved_notifications" in
        *granted=false*) ;;
        *) return 0 ;;
    esac
    case "$(notification_state)" in
        *granted=true*) device shell pm revoke "$talkback_package" "$notification_permission" ;;
    esac
    for flag in user-set user-fixed; do
        flag_name=$(printf '%s' "$flag" | tr 'a-z-' 'A-Z_')
        case "$saved_notifications" in
            *"$flag_name"*) ;;
            *) device shell pm clear-permission-flags "$talkback_package" "$notification_permission" "$flag" ;;
        esac
    done
}
restore_value() {
    if test "$2" = null; then device shell settings delete secure "$1"
    else device shell settings put secure "$1" "$2"
    fi
}
restore() {
    if test "$mode" != tree; then
        restore_value enabled_accessibility_services "$saved_services"
        restore_value touch_exploration_enabled "$saved_exploration"
        restore_value accessibility_enabled "$saved_enabled"
        restore_notifications
    fi
    if test "$saved_keyboard" != null; then device shell ime set "$saved_keyboard" >/dev/null; fi
}
trap restore EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
talkback=false
extended=false
if test "$mode" = talkback-keys; then extended=true; fi
if test "$mode" != tree; then
    component="$talkback_package/.TalkBackService"
    device shell cmd package query-services --brief -a android.accessibilityservice.AccessibilityService |
        tr -d '\r' | grep -Fxq "    $component"
    test "$saved_services" = null || test -z "$saved_services"
    device shell settings put secure enabled_accessibility_services "$component"
    device shell settings put secure accessibility_enabled 1
    talkback=true
fi
device shell ime enable "$own_ime"
instrument() {
    device shell am instrument -w -e suite accessibility -e run "$run" -e talkback "$talkback" -e extended "$extended" \
        com.flexyboard.app.test/com.flexyboard.app.comparison.ComparisonInstrumentation
}
console_event() {
    response=$(device emu event send "$@" | tr -d '\r')
    if ! printf '%s\n' "$response" | grep -Fxq OK; then
        printf '%s\n' "$response" >&2
        return 1
    fi
}
touch_console() {
    # The admitted emulator reports 15-bit touchscreen axes for a 1080x2400 display.
    test "$1" -lt 1080 && test "$2" -lt 2400 || return 1
    raw_x=$(($1 * 32768 / 1080))
    raw_y=$(($2 * 32768 / 2400))
    console_event EV_ABS:ABS_MT_SLOT:0 EV_ABS:ABS_MT_TRACKING_ID:1 \
        "EV_ABS:ABS_MT_POSITION_X:$raw_x" "EV_ABS:ABS_MT_POSITION_Y:$raw_y" \
        EV_ABS:ABS_MT_PRESSURE:512 EV_KEY:BTN_TOUCH:1 EV_SYN:0:0 || return 1
    sleep "$3"
    console_event EV_ABS:ABS_MT_SLOT:0 EV_ABS:ABS_MT_TRACKING_ID:-1 \
        EV_ABS:ABS_MT_PRESSURE:0 EV_KEY:BTN_TOUCH:0 EV_SYN:0:0
}
wait_for_touch_request() {
    attempt=0
    while test "$attempt" -lt 70; do
        if position=$(device shell cat "/sdcard/Android/data/com.flexyboard.app/files/accessibility-$run-$1" 2>/dev/null); then
            set -- $position
            test "$#" = 2 || return 1
            case "$1$2" in *[!0-9]*|"") return 1 ;; esac
            if test "${stage%%-*}" = explore; then
                touch_console "$1" "$2" 0.22 || return 1
            else
                touch_console "$1" "$2" 0.05 || return 1
                touch_console "$1" "$2" 0.05 || return 1
            fi
            return
        fi
        kill -0 "$instrument_pid" 2>/dev/null || return 1
        attempt=$((attempt + 1))
        sleep 0.25
    done
    return 1
}
case "$mode" in
    talkback) stages="explore activate" ;;
    talkback-keys)
        stages=""
        for key in letter space delete shift symbols digit language russian enter; do
            stages="$stages explore-$key activate-$key"
        done
        ;;
    *) stages="" ;;
esac
if test -n "$stages"; then
    test "$(device shell wm size | tr -d '\r')" = "Physical size: 1080x2400"
    axes=$(device shell dumpsys input | grep -A 3 'Raw Touch Axes')
    printf '%s\n' "$axes" | grep -q 'Y: min=0, max=32767'
    printf '%s\n' "$axes" | grep -q 'X: min=0, max=32767'
    for stage in $stages; do
        device shell test ! -e "/sdcard/Android/data/com.flexyboard.app/files/accessibility-$run-$stage"
    done
    instrument &
    instrument_pid=$!
    for stage in $stages; do
        if ! wait_for_touch_request "$stage"; then break; fi
    done
    wait "$instrument_pid"
else
    instrument
fi
device pull "/sdcard/Android/data/com.flexyboard.app/files/accessibility-$run.json" "$output"
check_apk com.flexyboard.app "$ime_apk"
test "$installed_sha256" = "$ime_sha"
check_apk com.flexyboard.app.test "$ime_test"
test "$installed_sha256" = "$test_sha"
python3 - "$output" "$run" "$serial" "$avd" "$api" "$page_size" "$ime_sha" "$test_sha" <<'PY'
import json, sys
from pathlib import Path
output, run, serial, avd, api, pages, ime, test = sys.argv[1:]
path = Path(output)
data = json.loads(path.read_text())
assert data["run"] == run and data["api"] == int(api)
data["environment"] = {"serial": serial, "avd": avd, "api": int(api), "abi": "arm64-v8a", "qemu": 1,
                       "pageSize": int(pages), "installedApkSha256": {"ime": ime, "imeTest": test}}
path.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n")
sys.exit(0 if data["complete"] else 1)
PY
