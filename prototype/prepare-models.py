#!/usr/bin/env python3
"""Build optional FLM1 language packs in the ignored research directory."""
import argparse
from array import array
from collections import Counter
import gzip
from hashlib import file_digest, sha256
from itertools import groupby
import json
from pathlib import Path
import re
import struct
import subprocess
import sys
import tarfile
import tempfile
import unicodedata
from urllib.request import Request, urlopen
import zipfile
import zlib

BASE = Path(__file__).resolve().parent
LIMIT = 192 * 1024 * 1024
CONTEXT_LIMIT = 24
RETAINED_COUNTS = {"tatoeba": (1, 2, 2), "google": (10, 10, 10)}
PATTERNS = {
    "en": re.compile(r"[a-z\u00c0-\u024f\u1e00-\u1eff]+(?:'[a-z\u00c0-\u024f\u1e00-\u1eff]+)*"),
    "ru": re.compile(r"[а-яё]+(?:'[а-яё]+)*"),
}


def key(text):
    return unicodedata.normalize("NFC", text.strip().lower().replace("’", "'"))


def eligible(language, token):
    return 0 < len(token) <= 64 and PATTERNS[language].fullmatch(token) is not None


def digest(path):
    with path.open("rb") as source:
        return file_digest(source, "sha256").hexdigest()


def locked_inputs(root, offline):
    inputs = json.loads((BASE / "resources-09c.json").read_text())
    root.mkdir(parents=True, exist_ok=True)
    for entry in inputs:
        path = root / entry["file"]
        if not path.exists():
            if offline:
                raise ValueError(f"Missing cached input {path.name}")
            ranged = entry.get("range")
            headers = {"Accept-Encoding": "identity", "User-Agent": "Flexyboard language research"}
            url = entry["url"]
            if ranged is not None:
                first, last = ranged
                headers["Range"] = f"bytes={first}-{last}"
                url += f"?flexyboard-range={last + 1}"
            temp = path.with_suffix(".tmp")
            with urlopen(Request(url, headers=headers), timeout=45) as source, temp.open("wb") as target:
                if ranged is not None:
                    expected = f"bytes {first}-{last}/"
                    if source.status != 206 or not source.headers.get("Content-Range", "").startswith(expected):
                        raise ValueError(f"{path.name}: server did not honor locked range")
                size = 0
                while chunk := source.read(256 * 1024):
                    size += len(chunk)
                    if size > entry["bytes"]:
                        raise ValueError(f"{path.name}: exceeds locked byte size")
                    target.write(chunk)
            verify(temp, entry)
            temp.replace(path)
        verify(path, entry)
    return inputs


def verify(path, entry):
    if path.stat().st_size != entry["bytes"] or digest(path) != entry["sha256"]:
        raise ValueError(f"Input mismatch for {entry['file']}")


def english_forms(raw):
    with tarfile.open(raw / "esdb.tar.bz2", "r:bz2") as source, tempfile.TemporaryDirectory() as work:
        members = {Path(member.name).name: member for member in source if member.isfile()}
        for name in ("en.dat", "en_affix.dat", "en_phonet.dat"):
            (Path(work) / name).write_bytes(source.extractfile(members[name]).read())
        for name in ("en-common.cwl", "en-w_accents-only.cwl", "en_US-w_accents-only.cwl"):
            compressed = source.extractfile(members[name]).read()
            roots = subprocess.run(["prezip", "-d"], input=compressed, capture_output=True, check=True).stdout
            forms = subprocess.run(
                ["aspell", "--lang=en", "--encoding=iso8859-1", f"--local-data-dir={work}", "expand", "1"],
                input=roots, capture_output=True, check=True,
            ).stdout
            yield from forms.decode("iso8859-1").split()


def vocabulary(raw, language):
    if language == "en":
        stream = english_forms(raw)
    else:
        def russian_forms():
            with gzip.open(raw / "goudron.txt.gz", "rt", encoding="utf-8-sig") as source:
                yield from source
        stream = russian_forms()
    return sorted({word for text in stream if eligible(language, word := key(text))})


def tatoeba_counts(raw, language, ids, output):
    counts = [Counter() for _ in range(3)]
    seen = set()
    rows = 0
    kept = 0
    with zipfile.ZipFile(raw / "tatoeba.zip") as archive, archive.open(f"Tatoeba.en-ru.{language}") as text, \
         (output / f"{language}-corpus-holdout.tsv").open("w", encoding="utf-8", newline="\n") as held:
        for line in text:
            for segment in re.split(r"[.?!…;:\r\n]+", key(line.decode())):
                tokens = PATTERNS[language].findall(segment)
                if len(tokens) < 2:
                    continue
                nums = [ids.get(token, -1) for token in tokens]
                stamp = sha256(" ".join(tokens).encode()).digest()[:16]
                if stamp in seen:
                    continue
                seen.add(stamp)
                rows += 1
                if stamp[0] < 13:
                    index = 1 + int.from_bytes(stamp[1:3], "big") % (len(tokens) - 1)
                    if nums[index] >= 0 and kept < 1600:
                        held.write(" ".join(tokens[max(0, index - 2):index]) + "\t" + tokens[index] + "\n")
                        kept += 1
                    continue
                counts[0].update((value,) for value in nums if value >= 0)
                for order in (2, 3):
                    counts[order - 1].update(
                        gram for gram in zip(*(nums[index:] for index in range(order))) if min(gram) >= 0
                    )
    return counts, {"unique_segments": rows, "holdout_rows": kept}


def google_lines(path):
    # The cache contains a verified compressed prefix. Only complete records enter the model.
    decoder = zlib.decompressobj(wbits=31)
    tail = b""
    with path.open("rb") as source:
        while chunk := source.read(64 * 1024):
            rows = (tail + decoder.decompress(chunk)).split(b"\n")
            yield from rows[:-1]
            tail = rows[-1]


def google_counts(raw, language, ids):
    source = {"en": "eng", "ru": "rus"}[language]
    tables = []
    for order in (1, 2, 3):
        counts = Counter()
        suffix = "-natural" if language == "en" and order == 2 else ""
        for row in google_lines(raw / f"google-{source}-{order}{suffix}.slice"):
            token, _, years = row.partition(b"\t")
            words = key(token.decode()).split()
            if len(words) != order or not all(word in ids for word in words):
                continue
            total = 0
            for record in years.split(b"\t"):
                year, matches, _ = record.split(b",", 2)
                if b"1990" <= year <= b"2019":
                    total += int(matches)
            if total:
                counts[tuple(ids[word] for word in words)] += total
        tables.append(counts)
    return tables


def wordfreq_counts(raw, language, ids):
    import msgpack
    with zipfile.ZipFile(raw / "wordfreq.whl") as archive, archive.open(f"wordfreq/data/large_{language}.msgpack.gz") as source:
        with gzip.GzipFile(fileobj=source) as stream:
            header, *buckets = msgpack.unpack(stream, raw=False)
    if header != {"format": "cB", "version": 1}:
        raise ValueError("Unexpected wordfreq cB format")
    counts = Counter()
    for centibels, bucket in enumerate(buckets):
        weight = max(1, round(10 ** (9 - centibels / 100)))
        for text in bucket:
            index = ids.get(key(text))
            if index is not None:
                counts[(index,)] = max(counts[(index,)], weight)
    return counts


def select_rows(counts, minimum, order):
    sorted_rows = sorted((gram, min(count, 2**31 - 1)) for gram, count in counts.items() if count >= minimum)
    if order == 1:
        return sorted_rows
    return [
        row
        for _, group in groupby(sorted_rows, key=lambda row: row[0][:-1])
        for row in sorted(sorted(group, key=lambda row: (-row[1], row[0]))[:CONTEXT_LIMIT])
    ]


def put_section(payload, rows):
    payload.extend(struct.pack(">I", len(rows)))
    values = array("I", (value for ids, count in rows for value in (*ids, count)))
    if values.itemsize != 4:
        raise ValueError("Expected 32-bit unsigned integers")
    if sys.byteorder == "little":
        values.byteswap()
    payload.extend(values.tobytes())


def pack(path, language, words, counts, minima):
    offsets = array("I", [0])
    pool = bytearray()
    for word in words:
        encoded = word.encode()
        if len(encoded) > 256:
            raise ValueError("Word outside the byte budget")
        pool.extend(encoded)
        offsets.append(len(pool))
    if sys.byteorder == "little":
        offsets.byteswap()
    tag = {"en": b"en-US", "ru": b"ru-RU"}[language]
    body = bytearray(struct.pack(">B", len(tag)) + tag)
    body.extend(struct.pack(">II", len(words), len(pool)))
    body.extend(offsets.tobytes())
    body.extend(pool)
    del pool
    sizes = []
    for order, (table, minimum) in enumerate(zip(counts, minima), 1):
        rows = select_rows(table, minimum, order)
        sizes.append(len(rows))
        put_section(body, rows)
    if len(body) + 40 > LIMIT:
        raise ValueError("Generated pack exceeds reader limits")
    pending = path.with_suffix(".tmp")
    with pending.open("wb") as target:
        target.write(b"FLM1" + struct.pack(">I", len(body)) + sha256(body).digest())
        target.write(body)
    pending.replace(path)
    return {"file": path.name, "words": len(words), "counts": sizes,
            "bytes": path.stat().st_size, "sha256": digest(path)}


def morphology(raw, language, ids):
    code = {"en": "eng", "ru": "rus"}[language]
    forms = set()
    matched = set()
    features = Counter()
    parsed = 0
    with (raw / f"unimorph-{code}.tsv").open(encoding="utf-8") as source:
        for line in source:
            fields = line.rstrip("\n").split("\t")
            if len(fields) < 3 or not eligible(language, form := key(fields[1])):
                continue
            parsed += 1
            forms.add(form)
            if form in ids:
                matched.add(form)
                features[fields[2].split(";", 1)[0]] += 1
    result = {"unimorph_rows": parsed, "forms": len(forms), "lexicon_overlap": len(matched),
              "top_feature_groups_for_overlap": features.most_common(5)}
    if language == "ru":
        with zipfile.ZipFile(raw / "opencorpora.whl") as archive:
            root = "pymorphy3_dicts_ru/data/"
            meta = dict(json.loads(archive.read(root + "meta.json")))
            tags = json.loads(archive.read(root + "gramtab-opencorpora-int.json"))
            result["opencorpora"] = {
                "metadata": meta, "tag_count": len(tags),
                "case_tag_counts": {tag: sum(tag in entry for entry in tags)
                                    for tag in ("nomn", "gent", "datv", "accs", "ablt", "loct")},
            }
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=BASE.parent / "research/language-09c")
    parser.add_argument("--offline", action="store_true")
    args = parser.parse_args()
    raw = args.root / "raw"
    inputs = locked_inputs(raw, args.offline)
    output = args.root / "packs"
    output.mkdir(parents=True, exist_ok=True)
    version = subprocess.run(["aspell", "--version"], capture_output=True, text=True, check=True).stdout.strip()
    if "Aspell 0.60.8.1" not in version:
        raise ValueError("The fixed reference build uses Aspell 0.60.8.1")
    info = {"format": "FLM1", "generator_sha256": digest(Path(__file__)), "unicode": unicodedata.unidata_version,
            "python": sys.version.split()[0], "aspell": version, "context_limit": CONTEXT_LIMIT,
            "min_counts": RETAINED_COUNTS, "google_years": [1990, 2019], "holdout_sha256_first_byte_lt": 13,
            "inputs": inputs, "outputs": {}, "corpus": {}, "morphology": {}}
    for language in ("en", "ru"):
        words = vocabulary(raw, language)
        ids = {word: index for index, word in enumerate(words)}
        print(f"{language}: {len(words)} normalized spelling forms", flush=True)
        conversational, info["corpus"][language] = tatoeba_counts(raw, language, ids, output)
        info["morphology"][language] = morphology(raw, language, ids)
        corpus_min = RETAINED_COUNTS["tatoeba"]
        variants = [
            ("tatoeba", conversational, corpus_min),
            ("wordfreq", [wordfreq_counts(raw, language, ids), *conversational[1:]], corpus_min),
            ("google", google_counts(raw, language, ids), RETAINED_COUNTS["google"]),
        ]
        for name, counts, minima in variants:
            path = output / f"{language}-{name}.flm"
            info["outputs"][path.name] = pack(path, language, words, counts, minima)
            print(json.dumps(info["outputs"][path.name]), flush=True)
        # Release large dictionaries before the next language.
        del words, ids, conversational, variants, counts
    (output / "manifest.json").write_text(json.dumps(info, ensure_ascii=False, sort_keys=True, indent=2) + "\n")


if __name__ == "__main__":
    main()
