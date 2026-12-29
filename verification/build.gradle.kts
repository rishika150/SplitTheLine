plugins {
    java
}

java {
    toolchain { languageVersion = JavaLanguageVersion.of(21) }
}

tasks.withType<JavaCompile>().configureEach {
    options.release = 21
    options.compilerArgs.addAll(listOf("-Xlint:all", "-Werror"))
}

dependencies {
    testImplementation(project(":core"))
    testImplementation(testFixtures(project(":core")))
    testImplementation(project(":sqlite-store"))
    testImplementation(project(":reconciliation"))
    testImplementation(libs.zxing.core)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.sqlite.jdbc)
    testRuntimeOnly(libs.junit.launcher)
}

tasks.test {
    useJUnitPlatform()
    maxParallelForks = (Runtime.getRuntime().availableProcessors() / 3).coerceIn(1, 3)
    testLogging {
        events("passed", "failed", "skipped")
        showStandardStreams = true
    }
}

tasks.register<Test>("workload") {
    description = "Runs 10,000 generated sequences of 50 commands. See WorkloadTest."
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform()
    filter { includeTestsMatching("*WorkloadTest") }
    systemProperty("workload.sequences", providers.gradleProperty("sequences").getOrElse("10000"))
    systemProperty("workload.seed", providers.gradleProperty("seed").getOrElse("0"))
    testLogging { showStandardStreams = true }
    outputs.upToDateWhen { false }
}

tasks.register<Test>("phoneRecords") {
    description = "Reads the databases that emulators/handover.py took from three phones."
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform()
    filter { includeTestsMatching("*PhoneRecordsTest") }
    systemProperty("phones", rootDir.resolve("build/emulators/phones").path)
    testLogging { events("passed", "failed", "skipped"); showStandardStreams = true }
    outputs.upToDateWhen { false }
}
