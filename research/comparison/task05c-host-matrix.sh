#!/bin/sh
# Independent editor slices continue even if a scenario reports complete=false.
set -eu
serial=${1:?serial}
label=${2:?label}
prefix=${3:?new prefix}
for mode in extraction private-process russian semantics landscape numeric lifecycle subtype; do
    sh research/comparison/task05c-host.sh "$serial" "$label" "$prefix-$label-$mode" "$mode"
    python3 research/comparison/task05c-host-summary.py "research/comparison/$prefix-$label-$mode.json"
done
