import java.security.MessageDigest
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
}
val hasBaseline = findProject(":engine:legacy") != null
val fullModels = providers.gradleProperty("localFullModels").isPresent
val kotlinAssets = layout.buildDirectory.dir("generated/kotlinEngine/assets")
val prepareKotlinModels = tasks.register<Exec>("prepareKotlinModels") {
    val generator = rootProject.file("prototype/android-models.py")
    val source = rootProject.file(if (fullModels) "research/language-09c/packs" else "prototype/data")
    inputs.file(generator)
    inputs.dir(source)
    inputs.property("fullModels", fullModels)
    outputs.dir(kotlinAssets)
    commandLine("python3", generator, source, kotlinAssets.get().asFile, if (fullModels) "full" else "fixtures")
}
android {
    namespace = "com.flexyboard.app"
    compileSdk { version = release(37) { minorApiLevel = 2 } }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    defaultConfig {
        applicationId = "com.flexyboard.app"
        minSdk = 31
        targetSdk = 37
        versionCode = 1
        versionName = "0.2.0-baseline"
        testInstrumentationRunner = "com.flexyboard.app.comparison.ComparisonInstrumentation"
        manifestPlaceholders["flexyboardAppLabel"] = "@string/app_name"
        buildConfigField("boolean", "KOTLIN_ENGINE", "false")
        ndk { abiFilters += "arm64-v8a" }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildTypes {
        debug { isMinifyEnabled = false }
        release { isMinifyEnabled = false }
        create("kotlinDebug") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".kotlin"
            versionNameSuffix = "-kotlin"
            matchingFallbacks += "debug"
            manifestPlaceholders["flexyboardAppLabel"] = "@string/kotlin_app_name"
            buildConfigField("boolean", "KOTLIN_ENGINE", "true")
        }
    }
    testBuildType = if (providers.gradleProperty("testKotlinEngine").isPresent || !hasBaseline) "kotlinDebug" else "debug"
    sourceSets.getByName("androidTest").assets.directories.add("../research/comparison/fixtures")
    //noinspection WrongGradleMethod
    listOf("debug", "release").forEach { name ->
        sourceSets.getByName(name).apply {
            kotlin.directories.add("src/baseline/java")
            assets.directories.add("src/baseline/assets")
        }
    }
    sourceSets.getByName("kotlinDebug").apply {
        manifest.srcFile("src/debug/AndroidManifest.xml")
        kotlin.directories.addAll(listOf("../prototype/src", "src/debug/java"))
        res.directories.add("src/debug/res")
        assets.directories.add(kotlinAssets.get().asFile.absolutePath)
    }
    packaging.jniLibs.keepDebugSymbols += "**/libFleksy.so"
    testOptions { unitTests.isReturnDefaultValues = true }
}
androidComponents.beforeVariants { variant ->
    if (!hasBaseline && variant.buildType != "kotlinDebug") variant.enable = false
}
tasks.matching { it.name == "preKotlinDebugBuild" }.configureEach { dependsOn(prepareKotlinModels) }
dependencies {
    if (hasBaseline) {
        "debugImplementation"(project(":engine:legacy"))
        "releaseImplementation"(project(":engine:legacy"))
    }
    implementation(platform(libs.compose.bom))
    implementation(libs.activity.compose)
    implementation(libs.core)
    implementation(libs.splashscreen)
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.preview)
    implementation(libs.adaptive.navigation)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.navigation.runtime)
    implementation(libs.navigation.ui)
    implementation(libs.serialization)
    implementation(libs.coroutines)
    debugImplementation(libs.compose.tooling)
    debugImplementation(libs.compose.test.manifest)
    "kotlinDebugImplementation"(libs.compose.tooling)
    "kotlinDebugImplementation"(libs.compose.test.manifest)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.compose.test)
    testImplementation(libs.junit)
}

composeCompiler {
    if (providers.gradleProperty("composeReports").isPresent) {
        reportsDestination = layout.buildDirectory.dir("reports/compose")
        metricsDestination = layout.buildDirectory.dir("reports/compose")
    }
}

fun registerArtifactVerification(variant: String, apkName: String) {
    val taskSuffix = variant.replaceFirstChar { it.uppercaseChar() }
    val apk = layout.buildDirectory.file("outputs/apk/$variant/$apkName")
    val legacySources = rootProject.layout.projectDirectory.dir("engine/legacy/src/main")
    tasks.register("verify${taskSuffix}Artifact") {
        dependsOn("assemble$taskSuffix")
        doLast {
            fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256")
                .digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
            val expected = mapOf(
                "lib/arm64-v8a/libFleksy.so" to "52c0afe8bbbb4060cf140d318628f026f9f2cb27514a2af5b237d74863cd9997",
                "assets/packs/en-US.jet" to "53f2681f184d55ede0e1c90e8818cb6c86e5186ab0976d55a66b656eaada1699",
                "assets/packs/ru-RU.jet" to "b259a140f34f986f3c45825d31f81b2a566d311f91bc03506f0fba01fc166083"
            )
            val spelling = mapOf(
                "assets/spelling/en.lex" to "debf1183544388784010f1ca9c326f46dde4ae66ff80df9e206e9c4dfe31a379",
                "assets/spelling/ru.lex" to "b01885adec3124d8ca59e5b4b91493304a648806dbaac41ecb8b21652cc48ecc",
                "assets/spelling/LICENSE-en.txt" to "586063cc4345559d5347c6cdb73fbb4d1261118bb009a03530754df004419193",
                "assets/spelling/LICENSE-ru.txt" to "968c8d1e8cb68f2799a3c183b20aeeb22a04b815a2f52da457b80400294ec1bb"
            )
            ZipFile(apk.get().asFile).use { zip ->
                val names = zip.entries().asSequence().map { it.name }.toList()
                val nativeLibraries = names.filter { it.startsWith("lib/") && !it.endsWith("/") }.toSet()
                check(nativeLibraries == setOf(
                    "lib/arm64-v8a/libFleksy.so",
                    "lib/arm64-v8a/libandroidx.graphics.path.so"
                )) { "Unexpected native libraries: $nativeLibraries" }
                check(names.filter { it.startsWith("assets/packs/") && !it.endsWith("/") }.toSet() == expected.keys.filter { it.startsWith("assets/") }.toSet())
                (expected + spelling).forEach { (name, hash) ->
                    val entry = checkNotNull(zip.getEntry(name))
                    val actual = zip.getInputStream(entry).use { digest(it.readBytes()) }
                    check(actual == hash) { "Packaged input hash mismatch: $name" }
                    logger.lifecycle("Verified {}", name)
                }
            }
            expected.forEach { (entry, hash) ->
                val path = if (entry.startsWith("lib/")) "jniLibs/" + entry.removePrefix("lib/") else entry
                check(digest(legacySources.file(path).asFile.readBytes()) == hash) { "Source input hash mismatch: $path" }
            }
            spelling.forEach { (entry, hash) ->
                val source = if (entry == "assets/spelling/ru.lex") "baseline" else "main"
                check(digest(layout.projectDirectory.file("src/$source/$entry").asFile.readBytes()) == hash) {
                    "Spelling source hash mismatch: $entry"
                }
            }
            logger.lifecycle("Verified ARM64 engine, AndroidX graphics JNI, native packs, spelling data and notices")
        }
    }
}

if (hasBaseline) {
    registerArtifactVerification("debug", "app-debug.apk")
    registerArtifactVerification("release", "app-release-unsigned.apk")
}

tasks.register("verifyKotlinDebugArtifact") {
    group = "verification"
    dependsOn("assembleKotlinDebug")
    doLast {
        val apk = layout.buildDirectory.file("outputs/apk/kotlinDebug/app-kotlinDebug.apk").get().asFile
        ZipFile(apk).use { zip ->
            val entries = zip.entries().asSequence().filterNot { it.isDirectory }.toList()
            check(entries.none { it.name.endsWith(".jet") || it.name.startsWith("assets/packs/") ||
                it.name == "assets/spelling/ru.lex" })
            check(entries.filter { it.name.startsWith("lib/") }.map { it.name } ==
                listOf("lib/arm64-v8a/libandroidx.graphics.path.so"))
            entries.filter { it.name.endsWith(".dex") }.forEach { entry ->
                val dex = zip.getInputStream(entry).use { it.readBytes().toString(Charsets.ISO_8859_1) }
                check(listOf("Lcom/syntellia/", "Lco/thingthing/fleksy/", "Lcom/flexyboard/app/engine/legacy/",
                    "Lcom/flexyboard/app/editor/EditorComposer;", "Lcom/flexyboard/app/input/TouchClassifier;")
                    .none { it in dex })
            }
            for (tag in listOf("en-US", "ru-RU")) {
                val path = "flm/" + tag
                val data = checkNotNull(zip.getEntry("assets/" + path + ".flm"))
                val sha = checkNotNull(zip.getEntry("assets/" + path + ".sha256"))
                val digest = MessageDigest.getInstance("SHA-256")
                zip.getInputStream(data).use { stream ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = stream.read(buffer)
                        if (read < 0) break
                        digest.update(buffer, 0, read)
                    }
                }
                val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
                check(zip.getInputStream(sha).bufferedReader().use { it.readLine() } == actual)
                check(kotlinAssets.get().file(path + ".sha256").asFile.readText().trim() == actual)
            }
            logger.lifecycle("Verified both FLM1 assets and the absence of proprietary engine classes and resources")
        }
    }
}
