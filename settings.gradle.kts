pluginManagement {
    includeBuild("build-logic")
    repositories {
        google()
        // Google's copy of Maven Central comes first: Central refuses busy CI machines with a 429,
        // and Gradle then fails instead of trying the next repository. Central has what is missing.
        maven("https://maven-central.storage-download.googleapis.com/maven2/") {
            name = "MavenCentralMirror"
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // The mirror comes first, as above.
        maven("https://maven-central.storage-download.googleapis.com/maven2/") {
            name = "MavenCentralMirror"
        }
        mavenCentral()
        exclusiveContent {
            forRepository { maven("https://c5inco.github.io/torph-compose/maven") }
            filter { includeGroup("des.c5inco.torph") }
        }
    }
}

rootProject.name = "headroom"

include(
    ":app",
    ":core:model",
    ":core:quota",
    ":core:auth",
    ":core:data",
    ":core:storage",
    ":shared",
    ":core:designsystem",
    ":widget",
    ":third-party:compose-charts",
    ":third-party:material3-wavy",
    ":desktop:daemon",
    ":hub:accounts",
    ":hub:client",
    ":hub:launcher",
    ":hub:protocol",
    ":hub:server",
)
enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")
