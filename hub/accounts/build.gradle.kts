plugins {
    alias(libs.plugins.headroom.kmp.library)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    macosArm64()
    sourceSets.commonMain.dependencies {
        api(projects.hub.client)
        api(projects.core.model)
        api(projects.core.storage)
        implementation(libs.kotlinx.coroutines.core)
        implementation(libs.kotlinx.io.core)
        api(libs.okio)
    }
}
