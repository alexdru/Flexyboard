#!/usr/bin/env python3
"""Build a block-indexed UTF-8 word inventory from a pinned, expanded source list."""
import argparse
import gzip
import struct
import unicodedata
from pathlib import Path


BLOCK_WORDS = 32
JOINERS = str.maketrans({"’": "'", "‐": "-"})


def read_words(path):
    opener = gzip.open if path.suffix == ".gz" else open
    words = set()
    with opener(path, "rt", encoding="utf-8") as source:
        for line in source:
            word = unicodedata.normalize("NFC", line.strip().lower().translate(JOINERS))
            if not word or len(word) > 64 or not any(c.isalpha() for c in word):
                continue
            if any(not c.isalpha() and not unicodedata.category(c).startswith("M")
                   and c not in "'-" for c in word):
                continue
            words.add(word.encode("utf-8"))
    return sorted(words)


def write_inventory(words, destination):
    offsets = []
    data = bytearray()
    last = b""
    for index, word in enumerate(words):
        if index % BLOCK_WORDS == 0:
            offsets.append(len(data))
            last = b""
        prefix = 0
        for previous_byte, new_byte in zip(last, word):
            if previous_byte != new_byte:
                break
            prefix += 1
        tail = word[prefix:]
        data += bytes((prefix, len(tail))) + tail
        last = word

    with destination.open("wb") as target:
        with gzip.GzipFile(filename="", mode="wb", fileobj=target, mtime=0) as encoded:
            encoded.write(struct.pack(">4sIII", b"FBL1", len(words), len(offsets), len(data)))
            for offset in offsets:
                encoded.write(struct.pack(">I", offset))
            encoded.write(data)
    print(f"{destination}: {len(words)} forms, {len(data)} payload bytes, {destination.stat().st_size} compressed bytes")


if __name__ == "__main__":
    arguments = argparse.ArgumentParser(description=__doc__)
    arguments.add_argument("source", type=Path)
    arguments.add_argument("destination", type=Path)
    options = arguments.parse_args()
    write_inventory(read_words(options.source), options.destination)
