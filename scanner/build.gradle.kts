plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

android {
    namespace = "splittheline.scanner"
    compileSdk { version = release(37) }
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "splittheline.scanner"
        minSdk = 29
        targetSdk = 37
        versionCode = 1
        versionName = "0.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        // As it would be released, and signed with this computer's own debug key, so that a phone takes it for a
        // trial. A real release needs a key that nobody can find here.
        create("trial") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += "release"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true }

    lint {
        warningsAsErrors = true
        checkDependencies = true
        // Versions are changed deliberately, not because a newer one has appeared.
        disable += listOf("GradleDependency", "NewerVersionAvailable", "AndroidGradlePluginVersion")
    }

    packaging { resources.excludes += "META-INF/{AL2.0,LGPL2.1}" }

    sourceSets {
        // The same signed records that the JVM tests read.
        getByName("androidTest").resources.directories +=
            listOf("../core/src/test/resources", "../evidence/src/test/resources")
    }
}

kotlin {
    compilerOptions { allWarningsAsErrors = true }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.generateKotlin", "true")
}

dependencies {
    implementation(project(":core"))
    implementation(project(":evidence"))
    implementation(project(":qr"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.room.runtime)
    constraints {
        implementation(libs.guava) { because("CameraX asks for one with a known vulnerability") }
    }
    ksp(libs.androidx.room.compiler)

    testImplementation(testFixtures(project(":core")))
    testImplementation(libs.junit4)

    androidTestImplementation(testFixtures(project(":core")))
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.test.junit4)
    // Compose brings an older one, which does not work on Android 17.
    androidTestImplementation(libs.androidx.test.espresso)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.runner)
    debugImplementation(libs.androidx.compose.test.manifest)
}
