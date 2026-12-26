pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "realmdeck-android"
include(":realmdeck-core", ":realmdeck-forever", ":realmdeck-vanilla")
for (client in listOf("realmdeck-forever", "realmdeck-vanilla")) {
    project(":$client").buildFileName = "../app/build.gradle.kts"
}
