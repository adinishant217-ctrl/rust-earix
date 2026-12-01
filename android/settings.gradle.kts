pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Explicit canonical URL: the unit-test classpath failed to find
        // junit:junit:4.13.2 through mavenCentral() alone on CI.
        maven { url = uri("https://repo1.maven.org/maven2") }
        // PipePipeExtractor and BravePipeExtractor are published here only.
        maven { url = uri("https://jitpack.io") }
        maven(url = "https://raw.githubusercontent.com/bravepipeproject/maven-repo/master/repository")
    }
}

rootProject.name = "Earix"
include(":app")
