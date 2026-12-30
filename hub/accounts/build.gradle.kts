plugins {
    alias(libs.plugins.headroom.kmp.library)
}

kotlin {
    macosArm64()
    sourceSets.commonMain.dependencies {
        api(projects.hub.client)
        api(projects.core.model)
        api(projects.core.storage)
        implementation(libs.kotlinx.coroutines.core)
        api(libs.okio)
    }
}
