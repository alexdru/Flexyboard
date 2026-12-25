#!/bin/sh
# Offline build. Use a standalone Kotlin installation or an existing Maven-layout Gradle cache.
set -eu
cd "$(dirname "$0")"
if [ -z "${JAVA_HOME:-}" ] && [ -d '/Applications/Android Studio.app/Contents/jbr/Contents/Home' ]; then
    JAVA_HOME='/Applications/Android Studio.app/Contents/jbr/Contents/Home'
fi
if [ -n "${JAVA_HOME:-}" ]; then PATH="$JAVA_HOME/bin:$PATH"; fi
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
if command -v kotlinc >/dev/null; then
    kotlinc src/*.kt test/*.kt -jvm-target 17 -include-runtime -d "$out/check.jar"
    runtime="$out/check.jar"
else
    cache="${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1"
    artifact() {
        set -- "$cache/$1/$2/$3"/*/"$2-$3.jar"
        test -f "$1" || { echo "Missing $1. Install kotlinc or populate the compiler cache." >&2; exit 1; }
        printf '%s' "$1"
    }
    version=2.4.21
    std=$(artifact org.jetbrains.kotlin kotlin-stdlib "$version")
    compiler="$std:$(artifact org.jetbrains.kotlin kotlin-reflect 1.6.10):$(artifact org.jetbrains annotations 13.0)"
    compiler="$compiler:$(artifact org.jetbrains.kotlinx kotlinx-coroutines-core-jvm 1.8.0)"
    for module in kotlin-compiler-embeddable kotlin-build-tools-api kotlin-script-runtime kotlin-daemon-embeddable; do
        compiler="$compiler:$(artifact org.jetbrains.kotlin "$module" "$version")"
    done
    java -cp "$compiler" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect \
        -classpath "$std" -jvm-target 17 src/*.kt test/*.kt -d "$out/check.jar"
    runtime="$out/check.jar:$std"
fi
case "${1:-}" in
calibrate|evaluate|calibrate-09d|evaluate-09d|diagnose-09d|calibrate-09d1|evaluate-09d1)
    java -Xms64m -Xmx768m -cp "$runtime" flexyboard.engine.ModelExperimentKt "$@"
    exit
    ;;
esac
java -Xms64m -Xmx256m -cp "$runtime" flexyboard.engine.EditorContractChecksKt
java -Xms64m -Xmx256m -cp "$runtime" flexyboard.engine.FoundationChecksKt
java -Xms64m -Xmx256m -cp "$runtime" flexyboard.engine.LanguageModelChecksKt
java -Xms64m -Xmx256m -cp "$runtime" flexyboard.engine.PersonalLearningChecksKt
java -Xms64m -Xmx256m -cp "$runtime" lab.ChecksKt
if [ "${1:-}" = bench ]; then
    java -Xms64m -Xmx256m -cp "$runtime" lab.BenchmarkKt
fi
