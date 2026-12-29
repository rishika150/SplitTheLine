pluginManagement {
    repositories { gradlePluginPortal() }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories { mavenCentral() }
}

rootProject.name = "split-the-line"

include(":core", ":qr", ":sqlite-store", ":simulator", ":server", ":verification", ":organizer-fixture")
