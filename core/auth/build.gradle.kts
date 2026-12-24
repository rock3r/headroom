plugins {
    alias(libs.plugins.headroom.kmp.library)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    // For the macOS app and the headroomd pilot.
    macosArm64()
    sourceSets {
        commonMain.dependencies {
            api(projects.core.model)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.atomicfu)
            api(libs.kotlinx.io.core)
            implementation(libs.ktor.client.core)
            implementation(libs.okio)
        }
        jvmMain.dependencies { implementation(libs.ktor.client.okhttp) }
        appleMain.dependencies { implementation(libs.ktor.client.darwin) }
        jvmTest.dependencies {
            implementation(libs.okhttp)
            implementation(libs.okhttp.mockwebserver)
        }
    }
}
