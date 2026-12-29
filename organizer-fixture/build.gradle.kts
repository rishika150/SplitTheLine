plugins {
    application
}

java {
    toolchain { languageVersion = JavaLanguageVersion.of(21) }
}

application {
    mainClass = "splittheline.organizer.OrganizerFixture"
}

tasks.named<JavaExec>("run") {
    // Paths are given from where the command is typed.
    workingDir = rootDir
}

tasks.withType<JavaCompile>().configureEach {
    options.release = 21
    options.compilerArgs.addAll(listOf("-Xlint:all", "-Werror"))
}

dependencies {
    implementation(project(":core"))
    implementation(project(":evidence"))
    implementation(project(":qr"))
    implementation(project(":sqlite-store"))
    testImplementation(testFixtures(project(":core")))
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.launcher)
}

tasks.test {
    useJUnitPlatform()
    testLogging { events("passed", "failed", "skipped") }
}
