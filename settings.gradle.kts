import java.util.Properties

pluginManagement {
    repositories {
        gradlePluginPortal()
        google()
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google {
            content {
                includeGroupAndSubgroups("androidx")
                includeGroupAndSubgroups("com.android")
                includeGroup("com.google.testing.platform")
            }
        }
        mavenCentral()
    }
}

rootProject.name = "split-the-line"

include(
    ":core", ":qr", ":sqlite-store", ":simulator", ":server", ":verification", ":organizer-fixture",
    ":evidence", ":reconciliation", ":organizer",
)

// Only the scanner app needs an Android SDK. Without one, everything else still builds.
val localProperties = Properties().apply {
    val file = file("local.properties")
    if (file.exists()) file.inputStream().use(::load)
}
val androidSdk = localProperties.getProperty("sdk.dir")
    ?: providers.environmentVariable("ANDROID_HOME").orNull
if (!androidSdk.isNullOrBlank() && file(androidSdk).isDirectory) {
    include(":scanner")
}
