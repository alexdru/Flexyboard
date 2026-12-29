# Building and testing the Kotlin/JVM engine

Use a POSIX shell, JDK 17+ and Kotlin/JVM 2.4.21 on PATH. An existing Gradle compiler cache with the exact artifacts listed in [run.sh](../prototype/run.sh) also works. From the project root run

```sh
sh prototype/verify.sh
sh prototype/verify.sh bench
```

The first command copies only the standalone inputs into an empty temporary directory. It runs the original 09A evaluation, the editor simulator, the 33 numbered scenarios and additional 09B checks, the 09C language model checks and the 09D personal learning checks. The latter include recovering a dictionary in a fresh JVM process. The optional benchmark measures the original synthetic decoder. These checks require a local Kotlin/JVM toolchain and the repository's synthetic fixtures.

From the same root, `./gradlew --offline --no-daemon check` runs the JVM checks. Cache the Gradle distribution pinned in the wrapper before running offline.

A clean clone runs the JVM checks and can build the experimental Android IME with synthetic FLM1 fixtures. The recovered Java bindings, native libraries, vendor packs, baseline Russian spelling index and the two implementations under provenance review (EditorComposer and TouchClassifier) stay local. Keep device reports, traces and extracted materials out of Git.

The root includes `:app` and `:engine:legacy` when the required local inputs are present. On an existing private development checkout, use `./gradlew --offline --no-daemon :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:verifyDebugArtifact`. No Gradle task downloads private inputs.

## Experimental Android IME

Use the pinned Android SDK and Gradle toolchain and Python 3.11+. Select the `kotlinDebug` build variant in Android Studio. It installs as `com.flexyboard.app.kotlin` alongside the baseline `com.flexyboard.app`.

```sh
./gradlew --offline --no-daemon -PkotlinEngineOnly :app:verifyKotlinDebugArtifact :app:testKotlinDebugUnitTest :app:lintKotlinDebug
```

`-PkotlinEngineOnly` excludes the legacy project even in a checkout with private materials. The default models are generated from the tracked EN/RU fixtures. For local A/B testing, add `-PlocalFullModels` to package the pinned Tatoeba/ESDB/Goudron FLM1 files prepared in the section below. The resulting APK contains locally licensed research data and stays local. Both modes produce `app/build/outputs/apk/kotlinDebug/app-kotlinDebug.apk`. Build the full and fixture versions in separate working directories to retain both APKs.

The verification task checks FLM1 digests, DEX class descriptors and packaged libraries. The AndroidX graphics library supplies the sole native shared object in this variant. The Kotlin engine and editor adapter use Kotlin/JVM APIs.

## Full-size language model experiment

Preparation uses Python 3.13, `msgpack` 1.1.2, and Aspell and prezip 0.60.8.1. The input lock lists the exact URLs, byte ranges, versions, licenses and SHA-256 digests. A fresh run fetches about 156 MB of source data and writes about 200 MB of language packs to the ignored `research/language-09c/` directory. [Input lock](../prototype/resources-09c.json)

```sh
python3 -m venv research/language-09c/tools
research/language-09c/tools/bin/python -m pip install msgpack==1.1.2
research/language-09c/tools/bin/python prototype/prepare-models.py
packs="$(pwd)/research/language-09c/packs"
sh prototype/run.sh calibrate "$packs"
sh prototype/run.sh evaluate "$packs"
```

Add `--offline` to the preparation command once the input cache is populated. The generator verifies each cached file and writes a local manifest with processing parameters, the generator digest and the resulting package digests. Calibration selects a policy using the fixed calibration fixture. Evaluation checks the chosen policy and the corresponding pack digests before loading the separate evaluation fixture. Both JVM commands run offline.

Run the 09D comparison against the same generated FLM1 packs.

```sh
sh prototype/verify.sh calibrate-09d "$packs"
sh prototype/verify.sh evaluate-09d "$packs"
```

The comparison preserves the 09C calibration and results. The 09D calibration selects a profile per language and records the inputs in `calibrated-09d.txt`. Evaluation verifies the calibration fixture and pack digests and reports the 09C baseline, 09D with the selected profile, 09D with learned usage, a separate biased-touch experiment and host timings. Personal dictionary fixtures use synthetic input and temporary files.

Run the 09D.1 experiment on the same FLM1 packs with the new synthetic splits.

```sh
sh prototype/verify.sh diagnose-09d "$packs"
sh prototype/verify.sh calibrate-09d1 "$packs"
sh prototype/verify.sh evaluate-09d1 "$packs"
```

Diagnosis replays the historical 09D errors. Calibration only reads [the training split](../prototype/data/correction-09d1-calibration.tsv). It records the selected profiles and exact pack digests in `calibrated-09d1.txt`. Evaluation checks the digests and uses the separately hashed [evaluation split](../prototype/data/correction-09d1-evaluation.tsv). The four comparisons share the same trials and deadlines. The 09A row uses the early spatial scoring on the common FLM1 lexicon, as in the 09C comparison. The runner reports wrong repairs, false replacement of correct forms, abstention, original-form recovery, search limits, and host latency and allocations. Models are measured after loading the pack.

The experimental packs use full ESDB and Goudron lexicons within the engine's token rules. Each pack gets frequency and context data from a separately identified source. The main context experiment uses OPUS Tatoeba EN/RU v2026-07-08. The Google Books 20200217 comparison uses 4 MiB from one compressed shard per language and n-gram order. Those slices have narrow lexical coverage. The wordfreq comparison changes the unigram prior while retaining the Tatoeba context tables. [Google Books data and terms](https://storage.googleapis.com/books/ngrams/books/datasetsv3.html) · [OPUS Tatoeba](https://opus.nlpl.eu/datasets/Tatoeba) · [wordfreq data license](https://pypi.org/project/wordfreq/3.1.1/#license)

Research packs and corpus fixtures generated from these sources stay local. Redistribution of derived files requires review of the applicable source notices, attribution and ShareAlike or source availability obligations for the exact contents.

## Reviewing changes before a commit

Stage the intended files and review `git diff --cached --name-status` and `git diff --cached`. Run `git ls-files -ci --exclude-standard` to check that the index contains no ignored files. Keep only the reviewed branch in the remote. The local object database also contains private research trees referenced by IDE checkpoint refs. Push the intended branch explicitly. A mirror of this repository, or a copy of its .git directory, would include local metadata beyond the branch.
