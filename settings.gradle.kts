pluginManagement {
    repositories { gradlePluginPortal() }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories { mavenCentral() }
}

rootProject.name = "split-the-line"

include(":core", ":sqlite-store", ":simulator", ":server", ":verification")
