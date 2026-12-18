#!/usr/bin/env python3
"""Normalize pinned Unicode Emoji and CLDR sources into the APK asset."""
import hashlib
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET

SOURCES = {
    "emoji-test.txt": "8f3735cda1f92a779d78af67cf86066bb1f07143dc22f2ac29394d9bc57ab21a",
    "annotations-en.xml": "14d0e9bb5003c085250df4ac7bd7ba1e26d92e74174d7a3a2f42dc16e07fb155",
    "annotations-ru.xml": "4567afe74b0b65a1f07ce259867cd9b4b30901d56b8464be5d748873f97e792c",
    "annotationsDerived-en.xml": "a4a6c1a4c341d94179cb116623c5f44c47400a5bc55da483423ef7430ecf622e",
    "annotationsDerived-ru.xml": "509fc079decc3ae19a0fbdd7426d5cdd8dfc3d3038dc473115882f052b23f5f3",
    "LICENSE.txt": "e7a93b009565cfce55919a381437ac4db883e9da2126fa28b91d12732bc53d96",
}
GROUPS = (
    "Smileys & Emotion", "People & Body", "Animals & Nature", "Food & Drink",
    "Travel & Places", "Activities", "Objects", "Symbols", "Flags",
)
TONES = range(0x1F3FB, 0x1F400)


def annotation_key(glyph):
    return glyph.replace("\ufe0f", "")


def load_annotations(source, locale):
    names, keywords = {}, {}
    for folder in ("annotationsDerived", "annotations"):
        tree = ET.parse(source / f"{folder}-{locale}.xml")
        for entry in tree.findall(".//annotation"):
            text = entry.text
            if not text or text == "↑↑↑":
                continue
            key = annotation_key(entry.attrib["cp"])
            target = names if entry.get("type") == "tts" else keywords
            target[key] = " ".join(text.split())
    return names, keywords


def main(source, output):
    for name, digest in SOURCES.items():
        if hashlib.sha256((source / name).read_bytes()).hexdigest() != digest:
            raise SystemExit(f"Unexpected source SHA-256: {name}")
    en_names, en_keywords = load_annotations(source, "en")
    ru_names, ru_keywords = load_annotations(source, "ru")
    rows = {}
    group = None
    for line in (source / "emoji-test.txt").read_text(encoding="utf-8").splitlines():
        if line.startswith("# group: "):
            label = line.removeprefix("# group: ")
            group = GROUPS.index(label) if label in GROUPS else None
        match = re.match(r"^([0-9A-F ]+);\s+fully-qualified\s+# \S+ E[\d.]+ (.+)$", line)
        if group is None or match is None:
            continue
        points = tuple(int(point, 16) for point in match[1].split())
        rows[points] = (group, match[2])
    if len(rows) < 3900:
        raise SystemExit("Unexpected emoji repertoire")
    variants = 0
    base_by_annotation = {annotation_key("".join(map(chr, points))): points for points in rows}
    with (output / "catalog.tsv").open("w", encoding="utf-8", newline="\n") as result:
        for points, (group, short) in rows.items():
            glyph = "".join(map(chr, points))
            key = annotation_key(glyph)
            clean = tuple(p for p in points if p not in TONES)
            clean_key = annotation_key("".join(map(chr, clean)))
            base = base_by_annotation.get(clean_key)
            if base is None and clean != points:
                # The mixed-tone handshake uses directional hands rather than U+1F91D.
                if clean == (0x1FAF1, 0x200D, 0x1FAF2):
                    base = (0x1F91D,)
            if base == points:
                base = None
            variants += base is not None
            gender_base = None
            if clean == points and 0x200D in points:
                if points[-1] in (0x2640, 0x2642, 0xFE0F):
                    without_gender = re.sub("\u200d[\u2640\u2642]\ufe0f?$", "", glyph)
                    if without_gender != glyph:
                        gender_base = base_by_annotation.get(annotation_key(without_gender))
                if gender_base is None and points[0] in (0x1F468, 0x1F469):
                    gender_base = (0x1F9D1, *points[1:])
                    if gender_base not in rows:
                        gender_base = None
            fields = (
                str(group), glyph, "".join(map(chr, base or ())), "".join(map(chr, gender_base or ())),
                en_names.get(key, short), ru_names.get(key, ""), en_keywords.get(key, ""), ru_keywords.get(key, ""),
            )
            result.write("\t".join(fields) + "\n")
    (output / "LICENSE.txt").write_bytes((source / "LICENSE.txt").read_bytes())
    print(f"{len(rows) - variants} base entries, {variants} tone variants, {len(rows)} sequences")


if __name__ == "__main__":
    main(Path(sys.argv[1]), Path(sys.argv[2]))
