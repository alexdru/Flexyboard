#!/bin/sh
# Copy only independent inputs. Build in an empty directory outside this tree.
set -eu
cd "$(dirname "$0")"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
mkdir "$work/src" "$work/test" "$work/data"
cp src/*.kt "$work/src/"
cp test/*.kt "$work/test/"
cp data/en-US.txt data/ru-RU.txt "$work/data/"
cp data/model-calibration.tsv data/model-evaluation.tsv data/correction-09d1-*.tsv "$work/data/"
cp run.sh "$work/"
cd "$work"
if grep -Eri 'syntellia|fleksy|\.jet([^[:alnum:]]|$)|System[.]load|external[[:space:]]+fun|import android[.]|engine:legacy' src test data run.sh; then
    echo "Unexpected dependency" >&2
    exit 1
fi
sh run.sh "$@"
