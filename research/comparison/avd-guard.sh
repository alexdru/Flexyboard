# Shared admission for the explicitly authorized Flexyboard comparison AVDs.
sdk=${ANDROID_HOME:-$HOME/Library/Android/sdk}
adb="$sdk/platform-tools/adb"
own_ime=com.flexyboard.app/.ime.KeyboardService

device() { "$adb" -s "$serial" "$@"; }

check_avd() {
    case "$serial" in emulator-5554|emulator-5556|emulator-5558|emulator-5560) ;; *) return 2 ;; esac
    avd=$(device shell getprop ro.boot.qemu.avd_name | tr -d '\r')
    api=$(device shell getprop ro.build.version.sdk | tr -d '\r')
    page_size=$(device shell getconf PAGE_SIZE | tr -d '\r')
    case "$serial/$avd/$api/$page_size" in
        emulator-5554/Medium_Phone_API_36.0/36/4096) environment_label=api36 ;;
        emulator-5556/Medium_Phone_API_37.0/37/4096) environment_label=api37 ;;
        emulator-5558/Flexyboard_API_31_ARM64/31/4096) environment_label=api31 ;;
        emulator-5560/Flexyboard_ARM64_16K/36/16384) environment_label=api36-16k ;;
        emulator-5560/Flexyboard_ARM64_16K/37/16384)
            test "$(device shell getprop ro.build.version.sdk_full | tr -d '\r')" = 37.2 || return 2
            environment_label=api37-2-16k ;;
        *) printf 'Unexpected AVD identity: %s/%s/%s/%s\n' "$serial" "$avd" "$api" "$page_size" >&2; return 2 ;;
    esac
    test "${1:-$environment_label}" = "$environment_label" &&
        test "$(device emu avd name | head -n 1 | tr -d '\r')" = "$avd" &&
        test "$(device shell getprop ro.kernel.qemu | tr -d '\r')" = 1 &&
        test "$(device shell getprop ro.hardware | tr -d '\r')" = ranchu &&
        test "$(device shell getprop ro.product.cpu.abi | tr -d '\r')" = arm64-v8a
}

check_apk() {
    apk_package=$1
    expected=$(shasum -a 256 "$2" | awk '{print $1}') || return 1
    apk_path=$(device shell pm path "$apk_package" | tr -d '\r')
    case "$apk_path" in
        *'
'*) printf 'Expected a single APK for %s\n' "$apk_package" >&2; return 1 ;;
        package:/data/app/*/base.apk) ;;
        *) printf 'No data APK for %s\n' "$apk_package" >&2; return 1 ;;
    esac
    installed_sha256=$(device shell sha256sum "${apk_path#package:}" | awk '{print $1}')
    if test -z "$expected" || test "$installed_sha256" != "$expected"; then
        printf 'Installed APK mismatch for %s (%s): local %s, installed %s\n' \
            "$apk_package" "$serial" "$expected" "$installed_sha256" >&2
        return 1
    fi
}

select_system_keyboard() {
    installed=$(device shell ime list -a -s | tr -d '\r')
    for fallback_ime in com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME \
            com.android.inputmethod.latin/.LatinIME; do
        if printf '%s\n' "$installed" | grep -Fxq "$fallback_ime"; then
            device shell ime set "$fallback_ime"
            return
        fi
    done
    printf 'No supported system keyboard on %s\n' "$serial" >&2
    return 1
}
