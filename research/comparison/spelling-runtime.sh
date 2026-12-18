#!/bin/sh
set -eu

serial=${1:?expected emulator-5556}
ime_apk=${2:?expected the installed IME APK path}
run=${3:?expected run name}
case "$run" in run-08b-*) ;; *) exit 2 ;; esac
case "$run" in *[!a-zA-Z0-9_-]*) exit 2 ;; esac

. research/comparison/avd-guard.sh
check_avd api37
test "$(device shell settings get global airplane_mode_on | tr -d '\r')" = 1
test "$(device shell settings get global wifi_on | tr -d '\r')" = 0

ime=$(device shell settings get secure default_input_method | tr -d '\r')
case "$ime" in
    "$own_ime") check_apk com.flexyboard.app "$ime_apk" ;;
    dev.omakey.app/.keyboard.OmakeyInputMethodService)
        test "$(shasum -a 256 "$ime_apk" | awk '{print $1}')" = 06177f1c0a5bde875357541fe23180de83537b3dff8fed70e86ff0fd036f949b
        check_apk dev.omakey.app "$ime_apk"
        ;;
    *) exit 2 ;;
esac

fixture_root=diagnostics/EditorCompatibility/app/build/outputs/apk
fixture=com.flexyboard.editorfixture
fixture_apk="$fixture_root/debug/app-debug.apk"
fixture_test_apk="$fixture_root/androidTest/debug/app-debug-androidTest.apk"
check_apk "$fixture" "$fixture_apk"
check_apk "$fixture.test" "$fixture_test_apk"

out="research/comparison/results/$run"
mkdir "$out"
device shell am instrument -w -e suite spelling -e run "$run" "$fixture.test/$fixture.EditorInstrumentation" > "$out/instrumentation.txt"
grep -q 'status=COMPLETE' "$out/instrumentation.txt"
device exec-out run-as "$fixture" cat "files/$run.json" > "$out/editor.json"
device exec-out run-as "$fixture" cat "files/$run.png" > "$out/editor.png"
shasum -a 256 "$ime_apk" "$fixture_apk" "$fixture_test_apk" > "$out/artifacts.sha256"
printf '%s\n' "$out"
