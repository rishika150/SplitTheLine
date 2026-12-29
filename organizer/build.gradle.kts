plugins {
    java
    alias(libs.plugins.spring.boot)
}

java {
    toolchain { languageVersion = JavaLanguageVersion.of(21) }
}

tasks.withType<JavaCompile>().configureEach {
    options.release = 21
    options.compilerArgs.addAll(listOf("-Xlint:all,-processing", "-Werror"))
}

// Starts a PostgreSQL of its own, for trying the organizer on one computer. It is not in the built jar.
val local: SourceSet by sourceSets.creating {
    compileClasspath += sourceSets.main.get().output
    runtimeClasspath += sourceSets.main.get().output
}
configurations[local.implementationConfigurationName].extendsFrom(configurations.implementation.get())
configurations[local.runtimeOnlyConfigurationName].extendsFrom(configurations.runtimeOnly.get())

dependencies {
    implementation(platform(libs.spring.boot.bom))
    implementation(project(":core"))
    implementation(project(":evidence"))
    implementation(project(":qr"))
    implementation(project(":reconciliation"))
    implementation(libs.spring.boot.webmvc)
    implementation(libs.spring.boot.jdbc)
    implementation(libs.spring.boot.flyway)
    implementation(libs.spring.boot.security)
    runtimeOnly(libs.flyway.postgresql)
    runtimeOnly(libs.postgresql)

    "localImplementation"(platform(libs.embedded.postgres.binaries))
    "localImplementation"(libs.embedded.postgres)
    // The library itself only brings the ones for x64.
    "localRuntimeOnly"(libs.embedded.postgres.mac)
    "localRuntimeOnly"(libs.embedded.postgres.linux.arm)

    testImplementation(platform(libs.junit.bom))
    testImplementation(platform(libs.embedded.postgres.binaries))
    testImplementation(libs.embedded.postgres)
    testRuntimeOnly(libs.embedded.postgres.mac)
    testRuntimeOnly(libs.embedded.postgres.linux.arm)
    testImplementation(testFixtures(project(":core")))
    testImplementation(project(":sqlite-store"))
    testImplementation(libs.spring.boot.test)
    testRuntimeOnly(libs.junit.launcher)
}

tasks.register<JavaExec>("runLocally") {
    description = "Runs the organizer with a PostgreSQL of its own. Everything is kept in build/organizer."
    group = "application"
    mainClass = "splittheline.organizer.local.LocalOrganizer"
    classpath = local.runtimeClasspath
    workingDir = rootDir
    providers.gradleProperty("organizer.local").orNull?.let { systemProperty("organizer.local", it) }
    javaLauncher = javaToolchains.launcherFor(java.toolchain)
}

tasks.test {
    useJUnitPlatform()
    testLogging {
        events("passed", "failed", "skipped")
        showStandardStreams = true
    }
}
