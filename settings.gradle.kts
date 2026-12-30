pluginManagement {
    includeBuild("build-logic")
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
