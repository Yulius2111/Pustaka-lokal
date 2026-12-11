pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositories {
        google()
        // Cermin Maven Central milik Google: tidak kena batas 429 seperti repo.maven.apache.org
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        mavenCentral()
    }
}
rootProject.name = "StremioV3"
include(":app")
