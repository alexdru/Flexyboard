tasks.register<Exec>("check") {
    group = "verification"
    description = "Compile and test the standalone Kotlin/JVM prototype."
    commandLine("sh", "prototype/verify.sh")
}

tasks.addRule("Explain unavailable Android builds") {
    if (findProject(":app") == null &&
        (startsWith("assemble") || startsWith("install") || startsWith("bundle"))) {
        throw GradleException("Android build requires the local legacy materials. Run ./gradlew check for the JVM prototype. See docs/BUILDING.md.")
    }
}
