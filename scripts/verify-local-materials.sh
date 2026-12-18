#!/bin/sh
# Read-only verification; proprietary inputs must already exist locally.
set -eu
project_root=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
probe="$project_root/diagnostics/FleksyResourceCheck"
legacy="$project_root/engine/legacy/src/main"
original_apk=${1:-"$HOME/Developer/Fleksy/Fleksy 11.0.0.apk"}
expected_apk=c49cfefeaf6f4778511ae368da4e1bc77dd66154f8044ac72cc615e93996b9e2
actual_apk=$(shasum -a 256 "$original_apk")
[ "${actual_apk%% *}" = "$expected_apk" ] || { printf '%s\n' 'Original APK hash mismatch'; exit 1; }
(cd "$probe" && shasum -a 256 -c inputs.sha256)
unzip -p "$original_apk" lib/arm64-v8a/libFleksy.so | cmp -s - "$probe/app/src/main/jniLibs/arm64-v8a/libFleksy.so"
unzip -p "$original_apk" assets/encrypted/resourceArchive-en-US.jet | cmp -s - "$probe/app/src/main/assets/packs/beta-en-US.jet"
cmp "$legacy/jniLibs/arm64-v8a/libFleksy.so" "$probe/app/src/main/jniLibs/arm64-v8a/libFleksy.so"
cmp "$legacy/assets/packs/en-US.jet" "$probe/app/src/main/assets/packs/beta-en-US.jet"
cmp "$legacy/assets/packs/ru-RU.jet" "$probe/app/src/main/assets/packs/preview-ru-RU.jet"
printf '%s\n' 'Original APK, diagnostic materials and production engine/packs: verified'
