#!/bin/sh
set -eu
serial=${1:?serial}
label=${2:?label}
prefix=${3:?new prefix}
sh research/comparison/replay.sh "$serial" flexyboard "$prefix-$label-d07" parity-regression task05a.json
PARITY_DRAG_HOLD=true sh research/comparison/replay.sh "$serial" flexyboard "$prefix-$label-slow-left" parity-left-500 task05a.json
sh research/comparison/replay.sh "$serial" flexyboard "$prefix-$label-delete" parity-delete-800 task05a.json
