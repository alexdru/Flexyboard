"""Artifact metadata only; never reads editor text, preferences or proprietary bytes into reports."""
import hashlib
import json
from pathlib import Path
import subprocess
import sys
import xml.etree.ElementTree as ET
import zipfile

root = Path(__file__).resolve().parents[2]
sdk = Path.home() / "Library/Android/sdk/build-tools/36.0.0"
apk = root / "app/build/outputs/apk/debug/app-debug.apk"
expected = {
    "lib/arm64-v8a/libFleksy.so": "52c0afe8bbbb4060cf140d318628f026f9f2cb27514a2af5b237d74863cd9997",
    "assets/packs/en-US.jet": "53f2681f184d55ede0e1c90e8818cb6c86e5186ab0976d55a66b656eaada1699",
    "assets/packs/ru-RU.jet": "b259a140f34f986f3c45825d31f81b2a566d311f91bc03506f0fba01fc166083",
}
def command(args):
    return subprocess.run([str(x) for x in args], check=True, capture_output=True, text=True).stdout
report = {"apkSha256": hashlib.sha256(apk.read_bytes()).hexdigest(), "pinned": {}}
with zipfile.ZipFile(apk) as archive:
    libraries = [n for n in archive.namelist() if n.startswith("lib/") and not n.endswith("/")]
    assert libraries == ["lib/arm64-v8a/libFleksy.so"], libraries
    for name, digest in expected.items():
        actual = hashlib.sha256(archive.read(name)).hexdigest()
        assert actual == digest, name
        report["pinned"][name] = actual
report["arm64Only"] = True
report["signature"] = command([sdk / "apksigner", "verify", "--verbose", apk])
report["signatureV2"] = "Verified using v2 scheme (APK Signature Scheme v2): true" in report["signature"]
assert report["signatureV2"]
report["zip16KiB"] = command([sdk / "zipalign", "-c", "-P", "16", "4", apk])
report["zip16KiBPassed"] = True
report["permissions"] = command([sdk / "aapt", "dump", "permissions", apk])
assert "uses-permission:" not in report["permissions"], report["permissions"]
report["requestedPermissionsNone"] = True
report["badging"] = command([sdk / "aapt", "dump", "badging", apk]).splitlines()[:5]
counts = {"tests": 0, "failures": 0, "errors": 0, "skipped": 0}
for file in (root / "app/build/test-results/testDebugUnitTest").glob("TEST-*.xml"):
    suite = ET.parse(file).getroot()
    for field in counts:
        counts[field] += int(suite.get(field, "0"))
report["unit"] = counts
lint = ET.parse(root / "app/build/reports/lint-results-debug.xml").getroot()
report["lint"] = {severity: sum(i.get("severity") == severity for i in lint.findall("issue")) for severity in ["Error", "Warning"]}
assert counts["tests"] >= 74 and not (counts["failures"] or counts["errors"])
assert report["lint"]["Error"] == 0
output = Path(sys.argv[1]) if len(sys.argv) > 1 else root / "research/comparison/run-artifacts.json"
output.write_text(json.dumps(report, indent=2) + "\n")
print(json.dumps({"unit": counts, "lint": report["lint"], "apkSha256": report["apkSha256"]}))

