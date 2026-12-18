# Contributing to Flexyboard

Flexyboard is an MVP. The public development target is a Kotlin/JVM experiment. The Android excerpts document the local keyboard. Submit original project contributions under GPL-3.0-or-later. Contributors retain copyright in their work. Keep independently licensed material under its existing terms and provide its notices and provenance.

- Start with a small reproducible example of a typing, correction or accessibility issue. Use invented text and report expected and actual behavior, language and editor type. Never post real messages, clipboard contents, personal dictionaries or device identifiers.
- Use idiomatic Kotlin targeting JVM 17. Keep changes focused. Add a regression case in the affected suite and run [the standalone checks](docs/BUILDING.md).
- Follow the [independent input specification](docs/INPUT_ENGINE_SPEC.md). Preserve editor ownership, cancellation and composing state. Discard callbacks for stale sessions. Never learn from private fields.
- Submit only work you can license. Exclude proprietary Fleksy binaries, bindings, models, traces and translations of decompiled code. Keep attribution and all applicable third-party notices.
- For language data provide upstream URL, version, SHA-256, license for source and derived data, complete notices, generation steps and a redistribution assessment. Keep unverified inputs out of the tree.

See the [privacy requirements](docs/PRIVACY.md).
