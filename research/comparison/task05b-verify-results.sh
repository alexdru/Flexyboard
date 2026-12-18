#!/bin/sh
# Check preserved synthetic runs and write derived analysis under run-* names.
set -eu
node --test research/comparison/validate-run.test.mjs
for api in api36 api37; do
    node research/comparison/assert-reliability.mjs "research/comparison/results/task05b-acceptance-$api-language" language
    node research/comparison/analyze-reliability.mjs "research/comparison/results/task05b-$api-original-trackpad" "research/comparison/results/task05b-acceptance-$api-trackpad" "research/comparison/run-task05b-$api-trackpad-accepted.json"
    node research/comparison/analyze-reliability.mjs "research/comparison/results/task05b-acceptance-$api-original-multi" "research/comparison/results/task05b-acceptance-$api-trackpad" "research/comparison/run-task05b-$api-trackpad-multi.json"
    node research/comparison/analyze-reliability.mjs "research/comparison/results/task05b-acceptance-$api-original-arrows" "research/comparison/results/task05b-acceptance-$api-trackpad" "research/comparison/run-task05b-$api-trackpad-fresh-arrows.json"
    node research/comparison/analyze-reliability.mjs "research/comparison/results/task05b-acceptance-$api-original-selection" "research/comparison/results/task05b-acceptance-$api-trackpad" "research/comparison/run-task05b-$api-trackpad-selection.json"
    node research/comparison/assert-reliability.mjs "research/comparison/results/task05b-$api-ru-word-corrected" dictionary
    node research/comparison/assert-reliability.mjs "research/comparison/results/task05b-$api-dictionary-final" dictionary dictionary-learn-en
    node research/comparison/assert-reliability.mjs "research/comparison/results/task05b-$api-dictionary-final" dictionary dictionary-password
    node research/comparison/assert-reliability.mjs "research/comparison/results/task05b-$api-dictionary-final" dictionary dictionary-noLearning
    node research/comparison/assert-reliability.mjs "research/comparison/results/task05b-$api-dictionary-final" dictionary dictionary-remove-en
done
node research/comparison/assert-reliability.mjs research/comparison/results/task05b-api36-dictionary-restart dictionary
# Comparison summaries deliberately retain differences; analyzer exit0 is not a parity PASS.

