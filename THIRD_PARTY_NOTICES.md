# Third-party notices

These components retain their own licenses and copyright notices. Flexyboard original materials use GPL-3.0-or-later. The private legacy Android build requires a separate redistribution review.

## Material included in the repository

| Material | Origin, changes and terms |
| --- | --- |
| Gradle wrapper JAR and launchers | The original authors of [Gradle](https://github.com/gradle/gradle). The JAR matches the wrapper embedded in the local 9.6.0 distribution (SHA-256 `497c8c2a7e5031f6aa847f88104aa80a93532ec32ee17bdb8d1d2f67a194a9c7`). The configuration selects Gradle 9.9.3. See [LICENSE](licenses/gradle/LICENSE) and [NOTICE](licenses/gradle/NOTICE). The distribution itself is external. |
| Emoji catalog | Copyright © 1991–2026 Unicode, Inc. [Unicode License v3](app/src/main/assets/emoji/LICENSE.txt). Fully qualified sequences from [Emoji 18.0](https://www.unicode.org/Public/18.0.0/emoji/emoji-test.txt) with EN/RU names and keywords from [CLDR 49](https://github.com/unicode-org/cldr/tree/release-49/common). The [generator](scripts/generate-emoji-catalog.py) checks input digests, groups variants and writes the modified TSV. Catalog SHA-256 `78e9248d98d6d396844468892783407f9569c6e44ed390a08d0e9ad152964065`. No emoji font is distributed. |
| English spelling index | Copyright 2000–2026 by Kevin Atkinson. Modified word list from [ESDB rel-2026.02.25](https://github.com/en-wl/wordlist/releases/tag/rel-2026.02.25), SCOWLv2 and Ispell affix terms including Geoff Kuenning. Retain the [complete copyright, permission and disclaimer notices](app/src/main/assets/spelling/LICENSE-en.txt). Source archive `aspell6-en-2026.02.25-0.tar.bz2`, SHA-256 `77a5cb437c45d1115f3b593802c20651d8c93803ed1073278dc1a1240016f10d`. Forms from en-common, en-w_accents-only and en_US-w_accents-only were expanded with Aspell 0.60.8.1 and [normalized, sorted and prefix-compressed](scripts/build-spelling-lexicon.py). Modified en.lex SHA-256 `debf1183544388784010f1ca9c326f46dde4ae66ff80df9e206e9c4dfe31a379`. |

The prototype's two small word lists and example weights were written for the experiment. They contain no third-party language models. Screenshots show the Flexyboard test UI with system-rendered type and emoji. No standalone fonts or vector icon collections are offered with the snapshot.

## External dependencies

The [version catalog](gradle/libs.versions.toml) describes direct dependencies. The [module inventory](licenses/dependencies.tsv) records versions and license names from local Maven POMs, including parent POMs, for the Gradle plugin classpath, Android compile and runtime graphs, unit and instrumentation tests and the prototype compiler fallback. Usage labels can overlap. These are declarations for external modules, including platforms, not a list of binaries shipped here.

- [Kotlin](https://github.com/JetBrains/kotlin/blob/master/license/LICENSE.txt) 2.4.21, kotlinx.coroutines 1.11.0 and kotlinx.serialization 1.13.0 declare Apache-2.0. The portable check uses a local compiler or an existing compiler cache.
- [AndroidX](https://android.googlesource.com/platform/frameworks/support/+/androidx-main/LICENSE.txt), including Compose UI and Foundation 1.13.0, Material 3 1.5.0, Navigation 3 1.2.2 and graphics-path 1.1.0, declares Apache-2.0. The last component includes native code in the Android build. Keep the [Apache license](https://www.apache.org/licenses/LICENSE-2.0) and applicable upstream notices with any future binary distribution.
- Test and build tools have separate terms, including JUnit 4.13.2 (EPL-1.0), Hamcrest 1.3 (BSD), ASM (BSD-3-Clause), JNA (LGPL 2.1 / Apache 2.0) and juniversalchardet (MPL 1.1). No compiler, test runner, Gradle cache, Android SDK or dependency bundle is redistributed. A future APK requires its own inspection of resolved files, embedded notices and native libraries.

## Local Android build only

- Russian spelling uses [Goudron 1.0.9](https://github.com/Goudron/ru-spelling-dictionary/releases/tag/v1.0.9), copyright © 2026 Valery Ledovskoy. [MPL 2.0 and notice](app/src/main/assets/spelling/LICENSE-ru.txt). [Source word list](https://github.com/Goudron/ru-spelling-dictionary/releases/download/v1.0.9/ru_RU.txt.gz), SHA-256 `8ac7fbc26204d437d3e8be8609ba6a6e2a0afae17548cdfa0ff01c13de55e3fa`. The local index uses the normalization and compression above. The repository omits this index pending verification of the corresponding modified source and its delivery under [MPL sections 3.1–3.4](https://www.mozilla.org/en-US/MPL/2.0/). The notice is retained for reference.
- The proprietary Fleksy runtime, recovered bindings, language packs and original application are excluded. Their respective owners retain all rights. No rights in the Fleksy brand are granted. Design references do not imply endorsement or inclusion of third-party code.

## Rebuilding the data

Use a separate scratch directory. Obtain the upstream files linked above and check their SHA-256 values before processing. Preserve the accompanying license texts with any outputs.

- For emoji, place emoji-test.txt and the Unicode LICENSE.txt next to the CLDR files from common/annotations and common/annotationsDerived. Name the four XML files annotations-en.xml, annotations-ru.xml, annotationsDerived-en.xml and annotationsDerived-ru.xml. Run `python3 scripts/generate-emoji-catalog.py INPUT OUTPUT`. The generator pins all six source hashes.
- For English, decompress the three named .cwl lists using Aspell's preunzip, then expand the affixes using the matching English affix data and Aspell 0.60.8.1. Combine one form per line in UTF-8. Run `python3 scripts/build-spelling-lexicon.py forms.txt en.lex`. Compare with the recorded digest. Exact expansion settings and a clean regeneration still need independent verification.
- For Russian, the same generator accepts the pinned ru_RU.txt.gz directly. Before distributing an index, retain the covered source, modifications, generation instructions and MPL notice in a versioned source bundle accessible to recipients. Do not apply Flexyboard restrictions to the covered source.

The drawable icons and launcher artwork are original Flexyboard designs covered by GPL-3.0-or-later. No separate Material Icons package is bundled.
