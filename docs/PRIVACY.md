# Privacy

Typing and spell checking in the local MVP run on the device. The IME has no internet permission. The receiving app controls text after insertion. Android and the editor determine which fields are marked sensitive.

Clipboard history is opt-in. History and snippets use AES-GCM with an Android Keystore key. This protection applies to saved entries inside Flexyboard. Android's system clipboard and text pasted into other apps have their own policies. Avoid storing secrets in snippets.

Password fields disable learning and candidates. No-learning fields can still support composition and correction without learning. The JVM experiment uses synthetic data. Reports and tests must never contain real user input.

Future language downloads must be explicitly requested, use verified sources and remain separate from typing.
