# Flexyboard editor compatibility fixture

Separate test APK, never included in the IME. Uses the root Gradle wrapper (9.9.3). This independent build pins AGP 9.4.1, Kotlin Compose plugin 2.2.10, Compose Foundation 1.8.3 and Activity Compose 1.10.1. No network or dangerous runtime permissions. AndroidX adds an app-owned signature permission for non-exported receivers. Local WebView HTML blocks network/file/content loads. Activity is non-exported.

Build from this directory:
```sh
JAVA_HOME='/Applications/Android Studio.app/Contents/jbr/Contents/Home' ANDROID_HOME="$HOME/Library/Android/sdk" ../../gradlew -p . --offline --no-daemon :app:assembleDebug :app:assembleDebugAndroidTest
```

Install only on identity-verified, user-authorized API36/37 AVDs. Run:
```sh
adb -s VERIFIED_SERIAL shell am instrument -w com.flexyboard.editorfixture.test/com.flexyboard.editorfixture.EditorInstrumentation
```

The runner requires Flexyboard selected, measures the accessibility keyboard panel and injects synthetic touchscreen taps. Reports only matching booleans, lengths and offsets to external-files compatibility.json. Complete=false or an exception excludes the run from acceptance. 

Coverage is bounded framework compatibility, not universal editor equivalence. Both APIs ran portrait19, RU13, extraction7, private-process5, numeric4, app-switch8, subtype2, Enter-contract7, external process/view/geometry6 and landscape EN19/RU13. Value-based Compose burst cursor behaviour differs from state-based. See [current evidence](../../docs/COMPATIBILITY.md#редакторы-и-доступность). Plain/partial/null extraction/password/no-learning/no-suggestions/email/URL/Compose and HTML input/textarea/contenteditable are available. Separate numeric suite types six synthetic digits through measured primary native numeric labels and checks real Done actions. Additional russian, semantics, lifecycle and subtype suites cover RU input, correction/undo continuation, actual application switches and real system picker/process restart. task05c-host-matrix.sh runs these slices and landscape sequentially; inspect each JSON result rather than treating instrumentation exit as acceptance.

The persistence fingerprint enumerates all regular files in the own app-private directory with direct find/sha256sum commands and records only equality/counts. It does not inspect hidden native memory or identify encoded secrets. It does not establish absence of transient writes. No original Fleksy storage is read. ExternalLifecycleSuite in the IME test APK controls LifecycleBootSuite through the existing instrumentation entry points; the host Activity remains non-exported. The boot fixture never acquires UiAutomation. Initial IME binding occurs after the external runner starts, then no IME selection changes occur inside measured transitions.
