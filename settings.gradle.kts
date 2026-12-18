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

// Android is available in the local development tree with its private inputs.
val localAndroid = listOf(
    "app/build.gradle.kts",
    "app/src/main/java/com/flexyboard/app/ime/KeyboardService.kt",
    "app/src/main/assets/spelling/ru.lex",
    "engine/legacy/build.gradle.kts",
    "engine/legacy/src/main/java/com/syntellia/fleksy/api/FleksyAPI.java",
    "engine/legacy/src/main/jniLibs/arm64-v8a/libFleksy.so",
    "engine/legacy/src/main/assets/packs/en-US.jet",
    "engine/legacy/src/main/assets/packs/ru-RU.jet",
    "research/comparison/fixtures/scenarios.json",
).all { file(it).isFile }

if (localAndroid) {
    include(":app", ":engine:legacy")
}
