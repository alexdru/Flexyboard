pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "Flexyboard"

val localLegacy = !providers.gradleProperty("kotlinEngineOnly").isPresent && listOf(
    "app/src/baseline/java/com/flexyboard/app/editor/EditorComposer.kt",
    "app/src/baseline/java/com/flexyboard/app/input/TouchClassifier.kt",
    "app/src/baseline/assets/spelling/ru.lex",
    "engine/legacy/build.gradle.kts",
    "engine/legacy/src/main/java/com/syntellia/fleksy/api/FleksyAPI.java",
    "engine/legacy/src/main/jniLibs/arm64-v8a/libFleksy.so",
    "engine/legacy/src/main/assets/packs/en-US.jet",
    "engine/legacy/src/main/assets/packs/ru-RU.jet",
    "research/comparison/fixtures/scenarios.json",
).all { file(it).isFile }

if (localLegacy || providers.gradleProperty("kotlinEngineOnly").isPresent) include(":app")
if (localLegacy) include(":engine:legacy")
