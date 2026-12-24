# Building and testing the Kotlin/JVM engine

Use a POSIX shell, JDK 17+ and Kotlin/JVM 2.4.21 on PATH. An existing Gradle compiler cache with the exact artifacts listed in [run.sh](../prototype/run.sh) also works. From the project root run

```sh
sh prototype/verify.sh
sh prototype/verify.sh bench
```

The first command copies only the standalone inputs into an empty temporary directory, checks for Android and vendor dependencies, and compiles and runs the editor simulator checks, the 33 numbered specification scenarios, additional contract checks and the original 09A evaluation. The optional benchmark measures the original synthetic decoder experiment. The checks use a synthetic model and no Android SDK, JNI, network or production dictionary.

From the same root, `./gradlew --offline --no-daemon check` runs the prototype checks. For an offline run, cache Gradle 9.9.3 first. The wrapper may otherwise download Gradle itself.

A clean clone runs the JVM checks. It includes the Android host, Kotlin adapter, build scripts, tests, comparison tools and synthetic scenarios. The recovered Java bindings, native libraries, vendor packs, Russian spelling index and two implementations under provenance review (EditorComposer and TouchClassifier) stay local. The Android app and resource probe therefore require additional local files. Comparison scripts can also require private reference runs. Keep device reports, traces and extracted materials out of Git.

The root includes `:app` and `:engine:legacy` when the required local inputs are present. On an existing private development checkout, use `./gradlew --offline --no-daemon :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:verifyDebugArtifact`. No Gradle task downloads private inputs.

## Reviewing changes before a commit

Stage the intended files and review `git diff --cached --name-status` and `git diff --cached`. Run `git ls-files -ci --exclude-standard` to check that the index contains no ignored files. Keep only the reviewed branch in the remote. The local object database also contains private research trees referenced by IDE checkpoint refs. Push the intended branch explicitly. A mirror of this repository, or a copy of its .git directory, would include local metadata beyond the branch.
