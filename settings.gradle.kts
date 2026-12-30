pluginManagement {
    repositories {
        google()
        // Google'ın resmî Maven Central aynası: Central, GitHub sunucularını zaman zaman 429 ile reddediyor.
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // Google'ın resmî Maven Central aynası: Central, GitHub sunucularını zaman zaman 429 ile reddediyor.
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
    }
}
rootProject.name = "KlinikKanit"
include(":app")
