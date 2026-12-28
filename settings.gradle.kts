pluginManagement {
    // Maven Central turns GitHub's shared runners away at times (HTTP 429), and Gradle reports that as "plugin was not
    // found": Google's mirror of it is asked first.
    repositories { google(); maven("https://maven-central.storage-download.googleapis.com/maven2/"); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); maven("https://maven-central.storage-download.googleapis.com/maven2/"); mavenCentral() }
}
rootProject.name = "Blutheist"
include(":app")
