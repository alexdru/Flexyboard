#!/usr/bin/env python3
"""Package pinned local models or generate redistributable FLM1 fixtures."""
import hashlib
import shutil
import struct
import sys
from pathlib import Path


FULL = {
    "en-US": ("en-tatoeba.flm", "843c7b9c0a32662642f40b6afbf0e18f63f19167b7a8e1eb8721a33548e8f78e"),
    "ru-RU": ("ru-tatoeba.flm", "5d51bf4b990c6756fd48dd26c8675e9ee330f68a6380bd50d02607bd3d0bfbd6"),
}


def fixture(source, tag):
    rows = [line.split() for line in (source / f"{tag}.txt").read_text().splitlines() if line.strip()]
    words = sorted({row[0].lower().encode() for row in rows})
    ids = {word.decode(): index for index, word in enumerate(words)}
    counts = sorted((ids[row[0].lower()], int(row[1])) for row in rows)
    transitions = sorted((ids[row[0].lower()], ids[next_word.lower()], 2)
                         for row in rows for next_word in row[2:] if next_word.lower() in ids)
    offsets = [0]
    for word in words:
        offsets.append(offsets[-1] + len(word))
    payload = (bytes([len(tag)]) + tag.encode() + struct.pack(">II", len(words), offsets[-1])
               + struct.pack(f">{len(offsets)}I", *offsets) + b"".join(words)
               + struct.pack(">I", len(counts))
               + b"".join(struct.pack(">II", *row) for row in counts)
               + struct.pack(">I", len(transitions))
               + b"".join(struct.pack(">III", *row) for row in transitions)
               + struct.pack(">I", 0))
    return b"FLM1" + struct.pack(">I", len(payload)) + hashlib.sha256(payload).digest() + payload


def main(source, output, mode):
    output = output / "flm"
    output.mkdir(parents=True, exist_ok=True)
    for tag, (name, expected) in FULL.items():
        target = output / f"{tag}.flm"
        if mode == "full":
            pack = source / name
            with pack.open("rb") as stream:
                digest = hashlib.file_digest(stream, "sha256").hexdigest()
            if digest != expected:
                raise ValueError(f"Unexpected FLM1 SHA-256 for {tag}")
            shutil.copyfile(pack, target)
        else:
            data = fixture(source, tag)
            target.write_bytes(data)
            digest = hashlib.sha256(data).hexdigest()
        (output / f"{tag}.sha256").write_text(digest + "\n")


if __name__ == "__main__":
    main(Path(sys.argv[1]), Path(sys.argv[2]), sys.argv[3])
