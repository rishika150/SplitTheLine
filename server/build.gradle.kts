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

dependencies {
    // Spring's list also names an older SQLite driver. As a platform it cannot replace the newer one.
    implementation(platform(libs.spring.boot.bom))
    implementation(project(":simulator"))
    implementation(libs.spring.boot.webmvc)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.spring.boot.test)
    testRuntimeOnly(libs.junit.launcher)
}

tasks.bootRun {
    systemProperty("spring.profiles.active", "demo")
}

tasks.test {
    useJUnitPlatform()
    testLogging { events("passed", "failed", "skipped") }
}
