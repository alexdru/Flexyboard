#!/bin/sh
# Admits only the supplied reference artifact on the primary 4 KiB AVD.
set -eu

serial=${1:?expected emulator-5556}
apk=${2:?expected the supplied OmaKey 6.1.0 APK}
mode=${3:-verify}
package=dev.omakey.app
digest=06177f1c0a5bde875357541fe23180de83537b3dff8fed70e86ff0fd036f949b

. research/comparison/avd-guard.sh
check_avd api37
test "$(device shell settings get global airplane_mode_on | tr -d '\r')" = 1
test "$(device shell settings get global wifi_on | tr -d '\r')" = 0
test "$(shasum -a 256 "$apk" | awk '{print $1}')" = "$digest"
test "$(wc -c < "$apk" | tr -d '[:space:]')" = 9594344

build_tools="$sdk/build-tools/36.0.0"
metadata=$("$build_tools/aapt" dump badging "$apk")
printf '%s\n' "$metadata" | grep -q "^package: name='$package' versionCode='64' versionName='6.1.0'"
printf '%s\n' "$metadata" | grep -q "^native-code: 'arm64-v8a'"
signers=$("$build_tools/apksigner" verify --print-certs "$apk")
printf '%s\n' "$signers" | grep -Fq 'certificate SHA-256 digest: c628f984464bcd9b24f8a14ba23a76099e5407210d0ee7a852c4ae9534fd1605'

case "$mode" in
    verify) ;;
    install)
        # Keep any existing reference installation and its data.
        if ! device shell pm path "$package" | grep -q '^package:'; then
            device install "$apk"
        fi
        ;;
    *) exit 2 ;;
esac
check_apk "$package" "$apk"
