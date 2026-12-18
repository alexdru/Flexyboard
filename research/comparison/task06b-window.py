"""Measure the real SetupActivity and IME with no fixture-only trace enabled."""
import hashlib
import json
import os
import re
from pathlib import Path
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

folder = Path(__file__).resolve().parent
root = folder.parents[1]
serial, label, run = sys.argv[1:]
assert re.fullmatch(r"[a-zA-Z0-9-]+", run)
output = folder / (run + ".json")
assert not output.exists()
apk = root / "app/build/outputs/apk/debug/app-debug.apk"
ime = "com.flexyboard.app/.ime.KeyboardService"
sdk = Path(os.environ.get("ANDROID_HOME", Path.home() / "Library/Android/sdk"))
adb = sdk / "platform-tools/adb"
subprocess.run(["sh", "-ec", '. "$1"; serial="$2"; check_avd "$3"; check_apk com.flexyboard.app "$4"',
                "check-avd", folder / "avd-guard.sh", serial, label, apk], check=True)


def device(*args):
    return subprocess.check_output([adb, "-s", serial, *args], text=True).strip()


def shell(*args):
    return device("shell", *args)


def wait(probe, seconds=8):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        result = probe()
        if result:
            return result
        time.sleep(0.2)
    raise AssertionError("Timed out waiting for window state")


def active_navigation():
    overlays = shell("cmd", "overlay", "list", "android")
    return next(line[4:] for line in overlays.splitlines()
                if line.startswith("[x] com.android.internal.systemui.navbar."))


def override(kind):
    match = re.search(r"Override [^:]*: (\S+)", shell("wm", kind))
    return match.group(1) if match else "reset"


def setup_editor_bounds():
    path = "/sdcard/flexyboard-task06b-window.xml"
    shell("uiautomator", "dump", path)
    tree = ET.fromstring(shell("cat", path))
    return next((node.get("bounds") for node in tree.iter("node")
                 if node.get("package") == "com.flexyboard.app" and node.get("class") == "android.widget.EditText"), None)


def stable_geometry():
    dump = shell("dumpsys", "activity", "service", ime)
    if "mInputViewStarted=true" not in dump:
        return None
    native = re.search(r"Flexyboard geometry: native=([\d.]+) x ([\d.]+)", dump)
    panel = re.search(r"^\s*KeyboardPanel @(\d+),(\d+) (\d+)x(\d+) padding=0,0,0,0", dump, flags=re.M)
    surface = re.search(r"Surface window=(\d+)x(\d+) density=([\d.]+)", dump)
    space = re.search(r"FLKey .*type=5 center=([\d.]+),([\d.]+) size=([\d.]+),([\d.]+)", dump)
    if not (native and panel and surface and space):
        return None
    x, y, w, h = map(int, panel.groups())
    if (w, h) != tuple(map(float, native.groups())) or w <= 0 or h <= 0:
        return None
    window_width, window_height = map(int, surface.groups()[:2])
    if x + w > window_width or y + h > window_height:
        return None
    insets = [line.strip() for line in dump.splitlines() if line.strip().startswith(("nav=", "tappable="))]
    for inset in insets:
        values = re.search(r"left=(\d+), top=(\d+), right=(\d+), bottom=(\d+)", inset)
        if values:
            left, _, right, bottom = map(int, values.groups())
            if x < left or x + w > window_width - right or y + h > window_height - bottom:
                return None
    _, space_y, _, space_height = map(float, space.groups())
    if space_y + space_height / 2 > h + 1:
        return None
    return {"windowPx": [window_width, window_height], "panelPx": [x, y, w, h],
            "nativePx": [w, h], "density": float(surface[3]),
            "insets": insets,
            "recordingInactive": "FlexyboardCompatibilityTrace=" not in dump and "FlexyboardParityTrace=" not in dump}


keyboard = shell("settings", "get", "secure", "default_input_method")
navigation = active_navigation()
size, density = override("size"), override("density")
scale = shell("settings", "get", "system", "font_scale")
rows = []


def check_window(scenario, change):
    try:
        change()
        shell("am", "start", "-W", "-n", "com.flexyboard.app/.ui.SetupActivity")
        shell("ime", "set", ime)
        coords = list(map(int, re.findall(r"\d+", wait(setup_editor_bounds))))
        shell("input", "tap", str((coords[0] + coords[2]) // 2), str((coords[1] + coords[3]) // 2))
        previous = None

        def settled_geometry():
            nonlocal previous
            current = stable_geometry()
            unchanged = current == previous
            previous = current
            return current if unchanged else None

        geometry = wait(settled_geometry)
        assert geometry["recordingInactive"]
        rows.append({"id": scenario, "status": "PASS", "expected": "Native dimensions match visible panel",
                     "actual": geometry, "display": shell("wm", "size"), "navigation": active_navigation()})
    except (AssertionError, subprocess.CalledProcessError) as error:
        dump = shell("dumpsys", "activity", "service", ime)
        observed = [line.strip() for line in dump.splitlines()
                    if line.strip().startswith(("mInputStarted", "Flexyboard geometry:", "Surface window=",
                                                "KeyboardPanel @", "nav=", "tappable="))]
        rows.append({"id": scenario, "status": "FAIL", "failure": str(error),
                     "observed": observed, "selectedIme": shell("settings", "get", "secure", "default_input_method")})


try:
    shell("ime", "enable", ime)
    shell("ime", "set", ime)
    check_window("setup-default-window", lambda: None)
    check_window("setup-three-button", lambda: shell("cmd", "overlay", "enable-exclusive", "--category",
                                                      "com.android.internal.systemui.navbar.threebutton"))
    shell("cmd", "overlay", "enable-exclusive", "--category", navigation)
    check_window("setup-display-size", lambda: shell("wm", "size", "900x2000"))
    shell("wm", "size", size)
    check_window("setup-density", lambda: shell("wm", "density", "360"))
    shell("wm", "density", density)
    check_window("setup-font-scale", lambda: shell("settings", "put", "system", "font_scale", "1.3"))
finally:
    shell("wm", "size", size)
    shell("wm", "density", density)
    if scale == "null":
        shell("settings", "delete", "system", "font_scale")
    else:
        shell("settings", "put", "system", "font_scale", scale)
    shell("cmd", "overlay", "enable-exclusive", "--category", navigation)
    if keyboard != "null":
        shell("ime", "set", keyboard)
    shell("rm", "-f", "/sdcard/flexyboard-task06b-window.xml")

with output.open("x") as evidence:
    json.dump({"run": run, "serial": serial, "avd": shell("getprop", "ro.boot.qemu.avd_name"),
               "api": int(shell("getprop", "ro.build.version.sdk")), "qemu": 1, "abi": "arm64-v8a",
               "pageSize": int(shell("getconf", "PAGE_SIZE")),
               "imeSha256": hashlib.sha256(apk.read_bytes()).hexdigest(), "rows": rows}, evidence, indent=2)
sys.exit(0 if all(row["status"] == "PASS" for row in rows) else 1)
