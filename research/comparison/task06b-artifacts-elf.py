"""Supplement the APK verification with numeric ELF/ZIP and release boundary evidence."""
import hashlib
import json
import os
from pathlib import Path
import struct
import subprocess
import sys
import zipfile

root = Path(__file__).resolve().parents[2]
out = Path(sys.argv[1])
sdk = Path(os.environ.get("ANDROID_HOME", Path.home() / "Library/Android/sdk")) / "build-tools/36.0.0"
debug = root / "app/build/outputs/apk/debug/app-debug.apk"
release = root / "app/build/outputs/apk/release/app-release-unsigned.apk"
library = "lib/arm64-v8a/libFleksy.so"
compose_graphics = "lib/arm64-v8a/libandroidx.graphics.path.so"
receiver_permission = "com.flexyboard.app.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"


def sha(data):
    return hashlib.sha256(data).hexdigest()


def aapt(*args):
    return subprocess.check_output([sdk / "aapt", "dump", *args], text=True)


def inspect_apk(apk, is_debug):
    manifest = aapt("xmltree", apk, "AndroidManifest.xml")
    permissions = aapt("permissions", apk)
    requested = [line.split("'")[1] for line in permissions.splitlines()
                 if line.startswith("uses-permission:")]
    assert "android.permission.BIND_INPUT_METHOD" in manifest
    assert "android.permission.BIND_ACCESSIBILITY_SERVICE" not in manifest
    assert "android:dataExtractionRules" in manifest
    assert ("com.flexyboard.app.comparison.ComparisonActivity" in manifest) == is_debug
    assert ("com.flexyboard.app:ime" in manifest or '":ime"' in manifest) == is_debug
    assert "android:extractNativeLibs" in manifest
    assert any("android:extractNativeLibs" in line and line.endswith("0x0")
               for line in manifest.splitlines())
    with zipfile.ZipFile(apk) as archive, apk.open("rb") as file:
        native_entries = {name for name in archive.namelist() if name.startswith("lib/")}
        assert native_entries in ({library}, {library, compose_graphics})
        expected = {receiver_permission} if compose_graphics in native_entries else set()
        if "--expect-vibrate" in sys.argv[2:]:
            expected.add("android.permission.VIBRATE")
        assert set(requested) == expected
        if requested:
            assert any("android:protectionLevel" in line and line.endswith("0x2")
                       for line in manifest.splitlines())
        offsets = {}
        for name in sorted(native_entries):
            lib = archive.getinfo(name)
            assert lib.compress_type == zipfile.ZIP_STORED
            file.seek(lib.header_offset + 26)
            name_length, extra_length = struct.unpack("<HH", file.read(4))
            payload = lib.header_offset + 30 + name_length + extra_length
            assert payload % 16384 == 0
            offsets[name] = payload
        dex = b"".join(archive.read(name) for name in archive.namelist() if name.endswith(".dex"))
        assert (b"parity-controls.json" in dex) == is_debug
        assert (b"Lcom/flexyboard/app/comparison/ComparisonActivity;" in dex) == is_debug
        return archive.read(library), {
            "sha256": sha(apk.read_bytes()),
            "storedAlignedNativeOffset": offsets[library],
            "nativeOffsets": offsets,
            "debugRecorder": is_debug,
            "requestedPermissions": requested,
            "extractNativeLibs": False
        }


elf, debug_metadata = inspect_apk(debug, True)
release_elf, release_metadata = inspect_apk(release, False)
assert elf == release_elf
assert sha(elf) == "52c0afe8bbbb4060cf140d318628f026f9f2cb27514a2af5b237d74863cd9997"

assert elf[:6] == b"\x7fELF\x02\x01"
assert struct.unpack_from("<H", elf, 18)[0] == 183, "Expected AArch64"
phoff = struct.unpack_from("<Q", elf, 32)[0]
phsize, phcount = struct.unpack_from("<HH", elf, 54)
loads = []
dynamic = None
for i in range(phcount):
    kind, flags, offset, vaddr, _, filesz, memsz, align = struct.unpack_from("<II6Q", elf, phoff + i * phsize)
    if kind == 2:
        dynamic = (offset, filesz)
    if kind == 1:
        assert align >= 16384 and (offset - vaddr) % align == 0
        loads.append({"offset": offset, "vaddr": vaddr, "filesz": filesz, "memsz": memsz, "alignment": align})

assert dynamic and loads
offset, size = dynamic
entries = list(struct.iter_unpack("<qQ", elf[offset:offset + size]))
strtab = next(value for tag, value in entries if tag == 5)
segment = next(load for load in loads if load["vaddr"] <= strtab < load["vaddr"] + load["filesz"])
strings = segment["offset"] + strtab - segment["vaddr"]
needed = [elf[strings + value:elf.index(0, strings + value)].decode()
          for tag, value in entries if tag == 1]
assert set(needed) == {"liblog.so", "libz.so", "libc.so", "libm.so", "libdl.so"}
with out.open("x") as report:
    json.dump({"architecture": "AArch64", "nativeSha256": sha(elf), "ptLoad": loads, "dtNeeded": needed,
               "debugApk": debug_metadata, "unsignedReleaseApk": release_metadata}, report, indent=2)
