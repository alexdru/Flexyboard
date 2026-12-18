#!/bin/sh
# Run only after building both APK pairs. Explicit identity admission before every install/switch.
set -eu
serial=${1:?serial}
label=${2:?api36 or api37}
prefix=${3:?new run prefix}
case "$prefix" in *[!a-zA-Z0-9-]*|"") exit 2 ;; esac
adb=$HOME/Library/Android/sdk/platform-tools/adb
test "$("$adb" -s "$serial" shell getprop ro.kernel.qemu | tr -d '\r')" = 1
avd=$("$adb" -s "$serial" shell getprop ro.boot.qemu.avd_name | tr -d '\r')
api=$("$adb" -s "$serial" shell getprop ro.build.version.sdk | tr -d '\r')
case "$serial/$label/$avd/$api" in
  emulator-5554/api36/Medium_Phone_API_36.0/36|emulator-5556/api37/Medium_Phone_API_37.0/37) ;;
  *) exit 2 ;;
esac
"$adb" -s "$serial" install -r app/build/outputs/apk/debug/app-debug.apk
"$adb" -s "$serial" install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
sh research/comparison/task05c-host.sh "$serial" "$label" "$prefix-$label-editors" portrait
sh research/comparison/replay.sh "$serial" flexyboard "$prefix-$label-rapid" language-rapid task05b.json
node research/comparison/assert-reliability.mjs "research/comparison/results/$prefix-$label-rapid" language
sh research/comparison/replay.sh "$serial" flexyboard "$prefix-$label-regression" "" scenarios.json
sh research/comparison/replay.sh "$serial" flexyboard "$prefix-$label-trackpad" trackpad task05b.json
sh research/comparison/replay.sh "$serial" flexyboard "$prefix-$label-dictionary" dictionary task05b.json
sh research/comparison/replay.sh "$serial" flexyboard "$prefix-$label-punctuation" parity-punct task05a-api36.json
node research/comparison/assert-reliability.mjs "research/comparison/results/$prefix-$label-dictionary" dictionary
sh research/comparison/replay.sh "$serial" flexyboard "$prefix-$label-space-settings" settings-space task05b.json
sh research/comparison/replay.sh "$serial" flexyboard "$prefix-$label-learn-before-process" dictionary-learn-en task05b.json
sh research/comparison/replay.sh "$serial" flexyboard "$prefix-$label-process-restored" dictionary-process-restored task05b.json
node research/comparison/assert-reliability.mjs "research/comparison/results/$prefix-$label-process-restored" dictionary
python3 research/comparison/task05c-summary.py "$prefix" "$label"
