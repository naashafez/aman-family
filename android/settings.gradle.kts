// Google's mirror of Maven Central first: CI runners often get "429 Too Many Requests" from Central.
val centralMirror = "https://maven-central.storage-download.googleapis.com/maven2/"
pluginManagement {
    repositories { google(); maven("https://maven-central.storage-download.googleapis.com/maven2/"); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); maven(centralMirror); mavenCentral() }
}
rootProject.name = "AmanFamily"
include(":app")
