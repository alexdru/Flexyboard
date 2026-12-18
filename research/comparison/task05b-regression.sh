#!/bin/sh
# Sequential runtime regression on the two explicitly authorized, identity-guarded AVDs.
set -eu
prefix=${1:-task05b}
case "$prefix" in *[!a-zA-Z0-9-]*|"") exit 2 ;; esac
root=$(CDPATH= cd -- "$(dirname -- "$0")/../.." && pwd)
for environment in "emulator-5554 api36" "emulator-5556 api37"; do
    set -- $environment
    serial=$1
    label=$2
    sh "$root/research/comparison/replay.sh" "$serial" original "$prefix-$label-original-typing" type- scenarios.json
    sh "$root/research/comparison/replay.sh" "$serial" original "$prefix-$label-original-neighbor" extra-neighbor- scenarios.json
    sh "$root/research/comparison/replay.sh" "$serial" flexyboard "$prefix-$label-regression" "" scenarios.json
    sh "$root/research/comparison/replay.sh" "$serial" flexyboard "$prefix-$label-punctuation" parity-regression task05a.json
    sh "$root/research/comparison/replay.sh" "$serial" flexyboard "$prefix-$label-punctuation-matrix" parity-punct task05a-api36.json
    PARITY_DRAG_HOLD=true sh "$root/research/comparison/replay.sh" "$serial" flexyboard "$prefix-$label-slow-left" parity-left-500 task05a.json
    sh "$root/research/comparison/replay.sh" "$serial" flexyboard "$prefix-$label-delete" parity-delete-800 task05a.json
done
