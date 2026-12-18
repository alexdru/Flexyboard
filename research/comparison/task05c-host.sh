#!/bin/sh
set -eu
serial=${1:?serial}
label=${2:?api label}
name=${3:?new evidence name}
mode=${4:-portrait}
case "$name" in *[!a-zA-Z0-9-]*|"") exit 2 ;; esac
. research/comparison/avd-guard.sh
check_avd "$label"
test ! -e "research/comparison/$name.json"
ime_apk=${FLEXYBOARD_IME_APK:-app/build/outputs/apk/debug/app-debug.apk}
aapt=$HOME/Library/Android/sdk/build-tools/36.0.0/aapt
"$aapt" dump badging "$ime_apk" | grep -q "^package: name='com[.]flexyboard[.]app' "
fixture_root=diagnostics/EditorCompatibility/app/build/outputs/apk
install_if_needed() {
    # Reinstalling identical bytes changes the package update timestamp used by ProfileInstaller.
    if ! check_apk "$1" "$2"; then device install -r "$2"; fi
}
install_if_needed com.flexyboard.app "$ime_apk"
install_if_needed com.flexyboard.editorfixture "$fixture_root/debug/app-debug.apk"
install_if_needed com.flexyboard.editorfixture.test "$fixture_root/androidTest/debug/app-debug-androidTest.apk"
check_apk com.flexyboard.app "$ime_apk"
ime_sha256=$installed_sha256
check_apk com.flexyboard.editorfixture diagnostics/EditorCompatibility/app/build/outputs/apk/debug/app-debug.apk
check_apk com.flexyboard.editorfixture.test diagnostics/EditorCompatibility/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
case "$mode" in
    # Keep settings startup writes out of the private IME file fingerprint.
    private-process|numeric|ime-identity|secondary) ;;
    *) device shell am start -n com.flexyboard.app/.ui.SetupActivity ;;
esac
"$adb" -s "$serial" shell ime enable com.flexyboard.app/.ime.KeyboardService
select_system_keyboard
if test "$mode" != ime-identity; then device shell ime set "$own_ime"; fi
case "$mode" in
 portrait|landscape|landscape-russian)
  landscape=false
  suite=portrait
  test "$mode" = portrait || landscape=true
  test "$mode" != landscape-russian || suite=russian
  "$adb" -s "$serial" shell am instrument -w -e run "$name" -e landscape "$landscape" -e suite "$suite" com.flexyboard.editorfixture.test/com.flexyboard.editorfixture.EditorInstrumentation
  output=compatibility
  test "$suite" != russian || output=russian
  "$adb" -s "$serial" pull "/sdcard/Android/data/com.flexyboard.editorfixture/files/$output.json" "research/comparison/$name.json"
  if test "$landscape" = true; then
    for suffix in before-enter.png after-enter.png before-enter-geometry.txt after-enter-geometry.txt; do
      "$adb" -s "$serial" pull "/sdcard/Android/data/com.flexyboard.editorfixture/files/$name-$suffix" "research/comparison/$name-$suffix" || true
    done
  fi
  ;;
 subtype|ime-identity|secondary|numeric|lifecycle|russian|semantics|private-process|extraction|enter|enter-fresh|enter-contract|cursor-burst|large-offset|moderate-document)
  "$adb" -s "$serial" shell am instrument -w -e run "$name" -e suite "$mode" com.flexyboard.editorfixture.test/com.flexyboard.editorfixture.EditorInstrumentation
  "$adb" -s "$serial" pull /sdcard/Android/data/com.flexyboard.editorfixture/files/"$mode".json "research/comparison/$name.json"
  ;;
 *) exit 2 ;;
esac
check_apk com.flexyboard.app "$ime_apk"
test "$installed_sha256" = "$ime_sha256"
python3 - "$name" "$serial" "$avd" "$api" "$ime_apk" "$page_size" "$ime_sha256" "$mode" <<'PY'
import hashlib, json, subprocess, sys
from pathlib import Path
name, serial, avd, api, ime_apk, page_size, ime_sha256, mode = sys.argv[1:]
file = Path("research/comparison") / (name + ".json")
result = json.loads(file.read_text())
assert result["run"] == name, "Stale external-host report"
if mode == "subtype":
    rows = result["rows"]
    result["complete"] = ([row["tag"] for row in rows] == ["ru-RU", "en-US"] and
                          all(row["api"] == int(api) and row["status"] == "PASS" for row in rows))
paths = {
    "ime": ime_apk,
    "host": "diagnostics/EditorCompatibility/app/build/outputs/apk/debug/app-debug.apk",
    "hostTest": "diagnostics/EditorCompatibility/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"}
result["artifacts"] = {key: hashlib.sha256(Path(path).read_bytes()).hexdigest() for key,path in paths.items()}
assert result["artifacts"]["ime"] == ime_sha256
result["environment"] = {"serial": serial, "avd": avd, "api": int(api), "qemu": 1,
                         "abi": "arm64-v8a", "pageSize": int(page_size), "installedImeSha256": ime_sha256}
logs = subprocess.run([str(Path.home() / "Library/Android/sdk/platform-tools/adb"), "-s", serial,
                       "logcat", "-d", "-t", "20000"], check=True, capture_output=True).stdout
result["globalRecentLogExcludesSyntheticFixture"] = b"securewordzx" not in logs.lower()
result["globalLogScope"] = "Last 20000 records after suite; no log contents exported; not complete lifetime tracing"
file.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n")
print(json.dumps({"run": name, "complete": result.get("complete"), "rowCount": len(result["rows"])}))
sys.exit(0 if result.get("complete") is True else 1)
PY
