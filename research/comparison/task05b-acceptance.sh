#!/bin/sh
# Final trackpad/editor-path and affected-path acceptance, sequential guarded emulators only.
set -eu
prefix=${1:-task05b-acceptance}
case "$prefix" in *[!a-zA-Z0-9-]*|"") exit 2 ;; esac
root=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
case "${2:-both}" in
    both) environments="emulator-5554 api36;emulator-5556 api37" ;;
    api36) environments="emulator-5554 api36" ;;
    api37) environments="emulator-5556 api37" ;;
    *) exit 2 ;;
esac
oldIFS=$IFS
IFS=';'
for environment in $environments; do
    IFS=$oldIFS
    set -- $environment
    serial=$1
    label=$2
    sh "$root/research/comparison/replay.sh" "$serial" original "$prefix-$label-original-multi" trackpad-multitouch task05b.json
    sh "$root/research/comparison/replay.sh" "$serial" original "$prefix-$label-original-arrows" trackpad-left task05b.json
    sh "$root/research/comparison/replay.sh" "$serial" original "$prefix-$label-original-selection" trackpad-select-all task05b.json
    sh "$root/research/comparison/replay.sh" "$serial" flexyboard "$prefix-$label-trackpad" trackpad task05b.json
    sh "$root/research/comparison/replay.sh" "$serial" flexyboard "$prefix-$label-language" language-rapid task05b.json
    sh "$root/research/comparison/replay.sh" "$serial" flexyboard "$prefix-$label-punctuation" parity-regression task05a.json
    sh "$root/research/comparison/replay.sh" "$serial" flexyboard "$prefix-$label-punctuation-matrix" parity-punct task05a-api36.json
    PARITY_DRAG_HOLD=true sh "$root/research/comparison/replay.sh" "$serial" flexyboard "$prefix-$label-slow-left" parity-left-500 task05a.json
    sh "$root/research/comparison/replay.sh" "$serial" flexyboard "$prefix-$label-delete" parity-delete-800 task05a.json
done
